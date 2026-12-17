package com.xiaolin.infrastructure.adapter.port;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import com.xiaolin.domain.shell.adapter.port.ISshSessionPort;
import com.xiaolin.domain.shell.model.valobj.SshAuthVO;
import com.xiaolin.domain.shell.model.valobj.SshConnectionProbeVO;
import com.xiaolin.infrastructure.security.SshPrivateKeyResolver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;

/**
 * SSH 会话管理器
 * 管理所有活跃的 SSH 连接
 *
 * @author xiaolin
 */
@Slf4j
@Component
public class SshSessionPort implements ISshSessionPort {

    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();

    /** 默认握手超时：15 秒 */
    private static final int DEFAULT_CONNECT_TIMEOUT_MS = 15_000;

    /** 存活探测（exec echo）的超时：3 秒，够局域网/公网正常往返，又不至于卡住打开终端 */
    private static final int ALIVE_PROBE_TIMEOUT_MS = 3_000;

    /**
     * 建立 SSH 连接。
     *
     * <p>JSch 实例按连接独立创建：原实现共用一个 JSch，靠 {@code addIdentity(connectionId, ...)}
     * 把私钥塞进全局 identity 仓库，多连接时会互相可见（A 连接可能用 B 的私钥去认证），
     * 而且旧密钥永远留在仓库里无法清理。
     */
    @Override
    public boolean connect(String connectionId, String host, int port, String username,
                           SshAuthVO auth, int timeoutMs, boolean strictHostKeyCheck) {
        // 如果已连接，先断开
        disconnect(connectionId);

        // 私钥路径先解析成内容：解析失败属于「配置错误」，直接抛给上层展示给用户
        String privateKey = resolvePrivateKey(auth == null ? null : auth.getPrivateKey());
        String password = auth == null ? null : auth.getPassword();
        String passphrase = auth == null ? null : auth.getPassphrase();

        if ((privateKey == null || privateKey.isEmpty()) && (password == null || password.isEmpty())) {
            throw new IllegalArgumentException("未配置认证信息：请填写密码或私钥");
        }

        Session session = null;
        try {
            JSch jsch = new JSch();
            session = jsch.getSession(username, host, port);
            session.setConfig("StrictHostKeyChecking", strictHostKeyCheck ? "yes" : "no");
            session.setConfig("ServerAliveInterval", "30");   // 每30秒发送keep-alive
            session.setConfig("ServerAliveCountMax", "3");     // 3次无响应才断开
            session.setTimeout(0); // 不设置socket超时，避免reader线程被误杀

            applyAuth(jsch, session, privateKey, password, passphrase);

            session.connect(timeoutMs > 0 ? timeoutMs : DEFAULT_CONNECT_TIMEOUT_MS);
            sessions.put(connectionId, session);
            log.info("SSH连接成功 connectionId={} host={}:{} user={} auth={}",
                    connectionId, host, port, username, privateKey != null ? "privateKey" : "password");
            return true;
        } catch (JSchException e) {
            disconnectQuietly(session);
            /*
             * 认证失败时把 JSch 的英文原因翻成能看懂的一句话；
             * 其它异常（密钥格式不支持等）也走同一套翻译，避免把堆栈丢给用户。
             */
            throw new IllegalStateException(toFriendlyMessage(e, privateKey != null, passphrase), e);
        }
    }

    /**
     * 连通性探测：用独立 JSch 实例建临时会话，认证成功后立刻断开。
     *
     * <p>不写 {@link #sessions}、不改连接状态，所以表单里点「测试」不会把列表刷成已连接。
     */
    @Override
    public SshConnectionProbeVO testConnection(String host, int port, String username,
                                               SshAuthVO auth, int timeoutMs, boolean strictHostKeyCheck) {
        long started = System.currentTimeMillis();
        String privateKey;
        try {
            privateKey = resolvePrivateKey(auth == null ? null : auth.getPrivateKey());
        } catch (IllegalArgumentException e) {
            // 私钥路径有问题：这是「填错了」，不是「连不上」，直接返回具体原因
            return SshConnectionProbeVO.builder()
                    .success(false)
                    .latencyMs(System.currentTimeMillis() - started)
                    .message(e.getMessage())
                    .build();
        }
        String password = auth == null ? null : auth.getPassword();
        String passphrase = auth == null ? null : auth.getPassphrase();

        if ((privateKey == null || privateKey.isEmpty()) && (password == null || password.isEmpty())) {
            return SshConnectionProbeVO.builder()
                    .success(false)
                    .latencyMs(System.currentTimeMillis() - started)
                    .message("缺少认证信息：请填写密码或私钥")
                    .build();
        }

        Session session = null;
        try {
            JSch probeJsch = new JSch();
            session = probeJsch.getSession(username, host, port);
            session.setConfig("StrictHostKeyChecking", strictHostKeyCheck ? "yes" : "no");
            applyAuth(probeJsch, session, privateKey, password, passphrase);
            session.connect(timeoutMs > 0 ? timeoutMs : DEFAULT_CONNECT_TIMEOUT_MS);
            return SshConnectionProbeVO.builder()
                    .success(true)
                    .latencyMs(System.currentTimeMillis() - started)
                    .message("连接成功")
                    .build();
        } catch (JSchException e) {
            String reason = e.getMessage() == null ? e.toString() : e.getMessage();
            log.warn("SSH 探活失败 host={}:{} auth={} error={}", host, port,
                    privateKey != null ? "privateKey" : "password", reason);
            return SshConnectionProbeVO.builder()
                    .success(false)
                    .latencyMs(System.currentTimeMillis() - started)
                    .message(toFriendlyMessage(e, privateKey != null, passphrase))
                    .build();
        } finally {
            disconnectQuietly(session);
        }
    }

    @Override
    public String resolvePrivateKey(String keyOrPath) {
        return SshPrivateKeyResolver.resolve(keyOrPath);
    }

    @Override
    public boolean isPrivateKeyContent(String value) {
        return SshPrivateKeyResolver.looksLikeKeyContent(value);
    }

    /**
     * 应用认证信息。
     *
     * <p>私钥走 {@code addIdentity(name, prvkey, null, passphrase)}：
     * 公钥由 JSch 从私钥推导，不需要用户额外提供；口令为空时传 null。
     */
    private void applyAuth(JSch jsch, Session session, String privateKey,
                           String password, String passphrase) throws JSchException {
        if (privateKey != null && !privateKey.isEmpty()) {
            byte[] passphraseBytes = (passphrase == null || passphrase.isBlank())
                    ? null
                    : passphrase.getBytes(StandardCharsets.UTF_8);
            jsch.addIdentity(session.getUserName() + "@" + session.getHost() + ":" + session.getPort(),
                    privateKey.getBytes(StandardCharsets.UTF_8), null, passphraseBytes);
        } else {
            session.setPassword(password);
        }
    }

    /**
     * 断开 SSH 连接
     *
     * @param connectionId 连接ID
     */
    @Override
    public void disconnect(String connectionId) {
        Session session = sessions.remove(connectionId);
        if (session != null && session.isConnected()) {
            session.disconnect();
            log.info("SSH连接已断开 connectionId={}", connectionId);
        }
    }

    /**
     * 检查连接是否活跃
     *
     * @param connectionId 连接ID
     * @return 是否已连接
     */
    @Override
    public boolean isConnected(String connectionId) {
        Session session = sessions.get(connectionId);
        return session != null && session.isConnected();
    }

    /**
     * 真实往返探测：在会话上开一个 exec 通道跑 {@code echo}，拿到回显才算活着。
     *
     * <p>为什么不能只信 {@code isConnected()}：TCP 半开（NAT/防火墙静默丢包、
     * 机器休眠唤醒）时 JSch 依然认为连接正常，直到下一次真正收发才报错。
     * 在那之前打开 shell 通道，会「打开成功、几秒后 EOF」，
     * 用户看到的就是「重连了但马上又断」。
     *
     * <p>探测失败会顺手把僵尸会话清掉，让上层能干净地重建连接。
     */
    @Override
    public boolean isAlive(String connectionId) {
        Session session = sessions.get(connectionId);
        if (session == null || !session.isConnected()) {
            return false;
        }
        ChannelExec probe = null;
        try {
            probe = (ChannelExec) session.openChannel("exec");
            probe.setCommand("echo __alive__");
            probe.setInputStream(null);
            java.io.InputStream in = probe.getInputStream();
            probe.connect(ALIVE_PROBE_TIMEOUT_MS);
            byte[] buf = new byte[64];
            int read = in.read(buf);
            String echo = read > 0 ? new String(buf, 0, read, StandardCharsets.UTF_8).trim() : "";
            if (echo.contains("__alive__")) {
                return true;
            }
            log.warn("SSH 存活探测无回显，按僵尸连接处理 connectionId={} echo={}", connectionId, echo);
        } catch (Exception e) {
            log.warn("SSH 存活探测失败，清理僵尸连接 connectionId={} error={}", connectionId, e.getMessage());
        } finally {
            if (probe != null) {
                probe.disconnect();
            }
        }
        // 探测失败：会话已不可用，主动清掉，避免上层继续在死连接上开通道
        disconnect(connectionId);
        return false;
    }

    /**
     * 获取会话
     *
     * @param connectionId 连接ID
     * @return JSch Session
     */
    public Session getSession(String connectionId) {
        return sessions.get(connectionId);
    }

    private void disconnectQuietly(Session session) {
        if (session != null && session.isConnected()) {
            session.disconnect();
        }
    }

    /**
     * 把 JSch 的英文异常翻成用户能看懂的一句话。
     *
     * @param withKey        本次是否用私钥认证
     * @param passphrase     私钥口令（有口令时认证失败首先要怀疑口令）
     */
    private String toFriendlyMessage(JSchException e, boolean withKey, String passphrase) {
        String reason = e.getMessage() == null ? e.toString() : e.getMessage();
        String lower = reason.toLowerCase();
        if (lower.contains("auth fail") || lower.contains("auth cancel")) {
            if (!withKey) {
                return "认证失败：用户名或密码不正确";
            }
            if (passphrase != null && !passphrase.isBlank()) {
                return "认证失败：私钥口令可能不正确，或该公钥未在服务器 authorized_keys 中授权";
            }
            return "认证失败：该公钥未被服务器授权（把公钥追加到 ~/.ssh/authorized_keys 后重试）";
        }
        if (lower.contains("invalid privatekey") || lower.contains("unsupported private key")
                || lower.contains("failed to parse")) {
            return "私钥格式无法解析：请确认是 OpenSSH/PEM 私钥原文，且复制时没有丢失内容";
        }
        if (lower.contains("invalidkeyexception") || lower.contains("passphrase")
                || lower.contains("integrity check")) {
            return "私钥口令不正确，或私钥已损坏";
        }
        if (lower.contains("timeout") || lower.contains("timed out")) {
            return "连接超时：主机不可达或防火墙拦截";
        }
        if (lower.contains("connection refused")) {
            return "连接被拒绝：端口未开放或 SSH 服务未启动";
        }
        if (lower.contains("unknownhost") || lower.contains("unknown host")) {
            return "主机地址解析失败";
        }
        return "连接失败: " + reason;
    }
}

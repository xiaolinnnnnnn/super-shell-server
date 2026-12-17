package com.xiaolin.domain.shell.adapter.port;

import com.xiaolin.domain.shell.model.valobj.SshAuthVO;
import com.xiaolin.domain.shell.model.valobj.SshConnectionProbeVO;

/**
 * SSH 会话服务接口
 * 用于建立/断开 SSH 连接
 */
public interface ISshSessionPort {

    /**
     * 建立 SSH 连接。
     *
     * @param connectionId       连接ID
     * @param host               主机地址
     * @param port               端口
     * @param username           用户名
     * @param auth               认证信息（密码或私钥，私钥可为文件路径）
     * @param timeoutMs          TCP 握手超时（毫秒），<=0 表示使用默认值
     * @param strictHostKeyCheck true 时开启 StrictHostKeyChecking（未知主机拒绝连接）
     * @return 是否连接成功
     * @throws IllegalArgumentException 认证信息本身不可用（如私钥路径不存在），消息可直接展示
     */
    boolean connect(String connectionId, String host, int port, String username,
                    SshAuthVO auth, int timeoutMs, boolean strictHostKeyCheck);

    /**
     * 连通性探测：建立临时会话 → 认证 → 立即断开，不落任何运行期状态。
     *
     * @return 探测结果（含耗时与失败原因），认证类问题不会抛异常
     */
    SshConnectionProbeVO testConnection(String host, int port, String username,
                                        SshAuthVO auth, int timeoutMs, boolean strictHostKeyCheck);

    /**
     * 把「私钥文本 / 私钥文件路径」解析成私钥文本。
     *
     * <p>落库前调用一次，保证库里存的是内容而不是路径：
     * 之后换机器、删掉本地文件都不影响连接。
     *
     * @param keyOrPath 私钥文本或文件路径，空表示未提供
     * @return 私钥文本；入参为空返回 null
     * @throws IllegalArgumentException 路径不存在 / 不可读 / 内容不是私钥
     */
    String resolvePrivateKey(String keyOrPath);

    /**
     * 入参本身是不是私钥文本（而不是文件路径）。
     *
     * <p>落库时要区分两者：存内容，但只把「路径」写进回显字段，
     * 否则前端会把整段私钥当路径显示出来。
     *
     * @param value 私钥文本或路径
     * @return true 表示看起来就是私钥内容
     */
    boolean isPrivateKeyContent(String value);

    /**
     * 断开 SSH 连接
     *
     * @param connectionId 连接ID
     */
    void disconnect(String connectionId);

    /**
     * 检查是否已连接
     *
     * @param connectionId 连接ID
     * @return 是否已连接
     */
    boolean isConnected(String connectionId);

    /**
     * 连接是否**真的**还活着（不只是 JSch 的 isConnected 标记）。
     *
     * <p>长时间没有报文时，NAT / 防火墙会悄悄丢掉 TCP 连接，而 JSch 的
     * {@code isConnected()} 仍然是 true（半开连接）。在它上面开 shell 通道会
     * 「看起来成功、几秒后 EOF」——也就是用户看到的「重连后很快又断」。
     *
     * <p>实现方应当做一次轻量往返探测（如 exec {@code echo}），失败则顺手清掉僵尸会话。
     *
     * @param connectionId 连接ID
     * @return true 表示可用
     */
    default boolean isAlive(String connectionId) {
        return isConnected(connectionId);
    }
}

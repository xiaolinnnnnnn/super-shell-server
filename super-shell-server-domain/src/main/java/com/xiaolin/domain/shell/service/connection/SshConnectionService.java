package com.xiaolin.domain.shell.service.connection;

import com.xiaolin.domain.shell.adapter.port.ISshSessionPort;
import com.xiaolin.domain.shell.adapter.repository.ISshConnectionRepository;
import com.xiaolin.domain.shell.model.entity.SshConnectionConfigEntity;
import com.xiaolin.domain.shell.model.entity.SshConnectionEntity;
import com.xiaolin.domain.shell.model.valobj.AuthTypeEnum;
import com.xiaolin.domain.shell.model.valobj.ConnectionStatusEnum;
import com.xiaolin.domain.shell.model.valobj.SshAuthVO;
import com.xiaolin.domain.shell.model.valobj.SshConnectionProbeVO;
import com.xiaolin.domain.shell.service.ISshConnectionService;
import com.xiaolin.domain.shell.service.ISshTerminalService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/**
 * SSH连接领域服务实现
 *
 * @author xiaolin
 */
@Slf4j
@Service
public class SshConnectionService implements ISshConnectionService {

    private final ISshConnectionRepository repository;
    private final ISshSessionPort sshSessionService;
    private final ISshTerminalService terminalService;

    public SshConnectionService(ISshConnectionRepository repository,
                                ISshSessionPort sshSessionService,
                                ISshTerminalService terminalService) {
        this.repository = repository;
        this.sshSessionService = sshSessionService;
        this.terminalService = terminalService;
    }

    @Override
    public void createConnection(SshConnectionEntity entity, SshConnectionConfigEntity configEntity) {
        // 1. 校验必填字段
        entity.validate();

        // 2. 生成连接ID
        if (entity.getConnectionId() == null || entity.getConnectionId().isBlank()) {
            entity.setConnectionId(UUID.randomUUID().toString().replace("-", ""));
        }

        // 3. 设置默认值
        entity.setStatus(ConnectionStatusEnum.DISCONNECTED);
        if (entity.getPort() == null) {
            entity.setPort(22);
        }
        if (entity.getEncrypted() == null) {
            entity.setEncrypted(1);
        }
        if (StringUtils.isBlank(entity.getUserId())) {
            entity.setUserId("default");
        }

        // 4. 密钥认证：把「路径」解析成「私钥内容」再落库（库里必须存内容，否则换机/删文件就连不上）
        normalizePrivateKey(entity, null);

        // 5. 保存连接
        repository.saveConnection(entity);

        // 6. 保存高级配置
        if (configEntity != null) {
            configEntity.setConnectionId(entity.getConnectionId());
            configEntity.withDefaults();
            repository.saveConnectionConfig(configEntity);
        }

        log.info("SSH连接创建成功 connectionId={}", entity.getConnectionId());
    }

    @Override
    public void updateConnection(String userId, SshConnectionEntity entity, SshConnectionConfigEntity configEntity) {
        if (entity == null || StringUtils.isBlank(entity.getConnectionId())) {
            throw new IllegalArgumentException("连接ID不能为空");
        }
        // 0. 归属校验（先校验再动运行期资源）
        SshConnectionEntity existing = repository.queryConnectionByIdAndUserId(entity.getConnectionId(), userId);
        if (existing == null) {
            throw new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo());
        }

        /*
         * 配置变更（尤其是 host / 密码 / 私钥）后，旧的 SSH Session 已经没有意义；
         * 不主动断开的话，用户会以为改动生效了，实际仍连着老配置。
         */
        if (sshSessionService.isConnected(entity.getConnectionId())) {
            log.info("连接配置更新，先回收旧会话 connectionId={}", entity.getConnectionId());
            releaseRuntime(entity.getConnectionId());
        }
        // 1. 校验必填字段
        entity.validate();
        entity.setUserId(existing.getUserId());

        // 3. 密码/私钥留空则保留原值
        if (entity.getPassword() == null || entity.getPassword().isEmpty()) {
            entity.setPassword(existing.getPassword());
        }
        normalizePrivateKey(entity, existing);
        // encrypted 保留原值
        if (entity.getEncrypted() == null) {
            entity.setEncrypted(existing.getEncrypted());
        }

        // 4. 更新连接
        repository.updateConnection(entity);

        // 5. 更新高级配置（补默认值，否则没传的列会是 null，违反非空约束）
        if (configEntity != null) {
            configEntity.setConnectionId(entity.getConnectionId());
            configEntity.withDefaults();
            repository.saveConnectionConfig(configEntity);
        }

        log.info("SSH连接更新成功 connectionId={}", entity.getConnectionId());
    }

    @Override
    public void deleteConnection(String userId, String connectionId) {
        if (StringUtils.isBlank(connectionId)) {
            throw new IllegalArgumentException("连接ID不能为空");
        }
        SshConnectionEntity existing = repository.queryConnectionByIdAndUserId(connectionId, userId);
        if (existing == null) {
            throw new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo());
        }
        /*
         * 先回收运行期资源再删库：否则终端 ChannelShell 和 SSH Session 会永远挂在内存里，
         * 用户看到的却是「连接已删除」，属于典型的资源泄漏。
         */
        releaseRuntime(connectionId);
        repository.deleteConnection(connectionId);
        log.info("SSH连接删除成功 connectionId={}", connectionId);
    }

    /**
     * 释放某个连接的全部运行期资源：先关终端会话，再断 SSH。
     *
     * @return 关闭的终端会话数量
     */
    private int releaseRuntime(String connectionId) {
        int closed = 0;
        try {
            closed = terminalService.closeTerminalsByConnection(connectionId);
        } catch (Exception e) {
            log.warn("关闭终端会话失败 connectionId={} error={}", connectionId, e.getMessage());
        }
        try {
            sshSessionService.disconnect(connectionId);
        } catch (Exception e) {
            log.warn("断开 SSH 会话失败 connectionId={} error={}", connectionId, e.getMessage());
        }
        return closed;
    }

    @Override
    public SshConnectionProbeVO testConnection(String userId, String connectionId) {
        SshConnectionEntity entity = repository.queryConnectionByIdAndUserId(connectionId, userId);
        if (entity == null) {
            throw new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo());
        }
        return probe(entity);
    }

    @Override
    public SshConnectionProbeVO testConnection(SshConnectionEntity entity, SshConnectionConfigEntity configEntity) {
        return probe(entity, configEntity);
    }

    @Override
    public SshConnectionEntity getConnection(String userId, String connectionId) {
        SshConnectionEntity entity = repository.queryConnectionByIdAndUserId(connectionId, userId);
        if (entity == null) {
            throw new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo());
        }
        return entity;
    }

    @Override
    public List<SshConnectionEntity> getConnectionList(String userId) {
        if (userId == null || userId.isBlank()) {
            userId = "default";
        }
        List<SshConnectionEntity> list = repository.queryConnectionListByUserId(userId);
        /*
         * status 是落库字段，但 SSH 会话是内存态：服务重启后库里仍写着「已连接」。
         * 列表是给用户看的权威状态，这里用真实会话校正一次，避免「显示已连接、点开却连不上」。
         */
        for (SshConnectionEntity entity : list) {
            boolean connected = sshSessionService.isConnected(entity.getConnectionId());
            if (connected && entity.getStatus() != ConnectionStatusEnum.CONNECTED) {
                entity.setStatus(ConnectionStatusEnum.CONNECTED);
            } else if (!connected && entity.getStatus() == ConnectionStatusEnum.CONNECTED) {
                entity.setStatus(ConnectionStatusEnum.DISCONNECTED);
            }
        }
        return list;
    }

    @Override
    public SshConnectionConfigEntity getConnectionConfig(String userId, String connectionId) {
        SshConnectionEntity entity = repository.queryConnectionByIdAndUserId(connectionId, userId);
        if (entity == null) {
            throw new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo());
        }
        return repository.queryConnectionConfigById(connectionId);
    }

    @Override
    public boolean connect(String userId, String connectionId) {
        // 1. 查询连接信息并校验归属
        SshConnectionEntity entity = repository.queryConnectionByIdAndUserId(connectionId, userId);
        if (entity == null) {
            throw new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo());
        }

        // 2. 建立 SSH 连接：超时与主机指纹策略都来自连接配置
        SshConnectionConfigEntity config = repository.queryConnectionConfigById(connectionId);
        int timeoutMs = resolveTimeoutMs(config);
        boolean strict = config != null && Boolean.TRUE.equals(config.getStrictHostKeyCheck());
        boolean success = sshSessionService.connect(
                connectionId,
                entity.getHost(),
                entity.getPort(),
                entity.getUsername(),
                toAuth(entity),
                timeoutMs,
                strict
        );

        // 3. 更新连接状态
        entity.setStatus(success ? ConnectionStatusEnum.CONNECTED : ConnectionStatusEnum.FAILED);
        repository.updateConnection(entity);

        return success;
    }

    @Override
    public void disconnect(String userId, String connectionId) {
        // 0. 校验归属
        SshConnectionEntity entity = repository.queryConnectionByIdAndUserId(connectionId, userId);
        if (entity == null) {
            throw new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo());
        }
        // 1. 断开 SSH 连接
        sshSessionService.disconnect(connectionId);

        // 2. 更新连接状态
        entity.setStatus(ConnectionStatusEnum.DISCONNECTED);
        repository.updateConnection(entity);
    }

    @Override
    public boolean isConnected(String connectionId) {
        return sshSessionService.isConnected(connectionId);
    }

    /** 用已保存的连接配置探活（不改状态、不留会话） */
    private SshConnectionProbeVO probe(SshConnectionEntity entity) {
        return probe(entity, repository.queryConnectionConfigById(entity.getConnectionId()));
    }

    private SshConnectionProbeVO probe(SshConnectionEntity entity, SshConnectionConfigEntity config) {
        /*
         * 探活只关心「能不能连上」，不校验连接名称 / userId 这类落库字段：
         * 新建表单里往往还没填名字，先测试再保存是正常操作。
         */
        if (entity.getHost() == null || entity.getHost().isBlank()) {
            throw new IllegalArgumentException("主机地址不能为空");
        }
        if (entity.getUsername() == null || entity.getUsername().isBlank()) {
            throw new IllegalArgumentException("用户名不能为空");
        }
        return sshSessionService.testConnection(
                entity.getHost(),
                entity.getPort(),
                entity.getUsername(),
                toAuth(entity),
                resolveTimeoutMs(config),
                config != null && Boolean.TRUE.equals(config.getStrictHostKeyCheck())
        );
    }

    /**
     * 组装认证信息。
     *
     * <p>密钥认证时只带私钥，密码认证时只带密码：
     * 两个都传会让 JSch 先试公钥再试密码，认证失败时原因变得难以判断。
     */
    private SshAuthVO toAuth(SshConnectionEntity entity) {
        if (entity.getAuthType() == AuthTypeEnum.PRIVATE_KEY) {
            return SshAuthVO.builder()
                    .privateKey(entity.getPrivateKey())
                    .passphrase(entity.getPrivateKeyPassphrase())
                    .build();
        }
        return SshAuthVO.builder().password(entity.getPassword()).build();
    }

    /**
     * 密钥认证的私钥归一化：把路径读成内容，并把路径与口令一起带回实体。
     *
     * @param entity   待保存的实体
     * @param existing 库里已有的实体（新增时为 null）
     */
    private void normalizePrivateKey(SshConnectionEntity entity, SshConnectionEntity existing) {
        if (entity.getAuthType() != AuthTypeEnum.PRIVATE_KEY) {
            // 切到密码认证：清掉私钥相关字段，避免库里留着旧密钥
            entity.setPrivateKey(null);
            entity.setPrivateKeyPath(null);
            entity.setPrivateKeyPassphrase(null);
            return;
        }
        String incomingKey = entity.getPrivateKey();
        boolean blank = incomingKey == null || incomingKey.isBlank();
        /*
         * 两种情况都沿用库里的私钥：
         * 1. 表单没填（密钥已在服务端保存过，用户只是改端口/分组）；
         * 2. 表单回传的还是「原来的私钥路径」（编辑时前端只会回显路径）。
         */
        boolean samePath = existing != null && incomingKey != null
                && incomingKey.trim().equals(existing.getPrivateKeyPath());
        if (existing != null && (blank || samePath)) {
            entity.setPrivateKey(existing.getPrivateKey());
            entity.setPrivateKeyPath(existing.getPrivateKeyPath());
            if (entity.getPrivateKeyPassphrase() == null || entity.getPrivateKeyPassphrase().isBlank()) {
                entity.setPrivateKeyPassphrase(existing.getPrivateKeyPassphrase());
            }
            return;
        }
        if (blank) {
            throw new IllegalArgumentException("密钥认证需要填写私钥内容或私钥文件路径");
        }
        String raw = incomingKey.trim();
        // 解析失败会抛 IllegalArgumentException，消息可直接展示给用户
        String content = sshSessionService.resolvePrivateKey(raw);
        entity.setPrivateKey(content);
        /*
         * 只有「路径」才写进回显字段。
         * 用户是上传/粘贴私钥内容时，raw 就是私钥原文，写进去会让前端把整段私钥当路径显示。
         */
        entity.setPrivateKeyPath(sshSessionService.isPrivateKeyContent(raw) ? null : raw);
    }

    /** 配置里的超时单位是秒，转成毫秒；缺省 15 秒 */
    private int resolveTimeoutMs(SshConnectionConfigEntity config) {
        if (config == null || config.getConnectTimeout() == null || config.getConnectTimeout() <= 0) {
            return 15_000;
        }
        return config.getConnectTimeout() * 1000;
    }

}

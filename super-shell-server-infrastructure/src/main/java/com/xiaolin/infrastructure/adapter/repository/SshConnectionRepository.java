package com.xiaolin.infrastructure.adapter.repository;

import com.xiaolin.domain.shell.adapter.repository.ISshConnectionRepository;
import com.xiaolin.domain.shell.model.entity.SshConnectionConfigEntity;
import com.xiaolin.domain.shell.model.entity.SshConnectionEntity;
import com.xiaolin.domain.shell.model.valobj.AuthTypeEnum;
import com.xiaolin.domain.shell.model.valobj.ConnectionStatusEnum;
import com.xiaolin.infrastructure.dao.ISshConnectionConfigDao;
import com.xiaolin.infrastructure.dao.ISshConnectionDao;
import com.xiaolin.infrastructure.dao.po.SshConnectionConfigPO;
import com.xiaolin.infrastructure.dao.po.SshConnectionPO;
import com.xiaolin.infrastructure.security.PasswordEncryptor;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.stream.Collectors;

/**
 * SSH连接仓储实现
 *
 * @author xiaolin
 */
@Repository
public class SshConnectionRepository implements ISshConnectionRepository {

    @Resource
    private ISshConnectionDao sshConnectionDAO;
    @Resource
    private ISshConnectionConfigDao sshConnectionConfigDAO;

    private final PasswordEncryptor passwordEncryptor = new PasswordEncryptor();

    /**
     * 私钥打包前缀。
     *
     * <p>{@code ssh_connection} 只有一列 {@code private_key}（longtext），
     * 但密钥登录还需要记住「私钥文件路径」（界面回显）与「口令」。
     * 改表结构要动线上库，这里用一段自描述文本把三项打包进同一列：
     * <pre>SSHKEY1|&lt;pathBase64&gt;|&lt;passphraseBase64&gt;|&lt;keyBase64&gt;</pre>
     * 读取时兼容老数据（直接就是私钥原文），因此历史连接不受影响。
     */
    private static final String KEY_ENVELOPE_PREFIX = "SSHKEY1|";

    @Override
    public void saveConnection(SshConnectionEntity entity) {
        sshConnectionDAO.insert(toPO(entity));
    }

    @Override
    public void updateConnection(SshConnectionEntity entity) {
        sshConnectionDAO.update(toPO(entity));
    }

    @Override
    public void deleteConnection(String connectionId) {
        sshConnectionDAO.delete(connectionId);
    }

    @Override
    public SshConnectionEntity queryConnectionById(String connectionId) {
        SshConnectionPO po = sshConnectionDAO.queryByConnectionId(connectionId);
        return po != null ? toEntity(po) : null;
    }

    @Override
    public SshConnectionEntity queryConnectionByIdAndUserId(String connectionId, String userId) {
        if (connectionId == null || userId == null) {
            return null;
        }
        SshConnectionPO po = sshConnectionDAO.queryByConnectionIdAndUserId(connectionId, userId);
        return po != null ? toEntity(po) : null;
    }

    @Override
    public List<SshConnectionEntity> queryConnectionListByUserId(String userId) {
        return sshConnectionDAO.queryListByUserId(userId).stream()
                .map(this::toEntity)
                .collect(Collectors.toList());
    }

    @Override
    public void saveConnectionConfig(SshConnectionConfigEntity entity) {
        sshConnectionConfigDAO.insertOrUpdate(toConfigPO(entity));
    }

    @Override
    public SshConnectionConfigEntity queryConnectionConfigById(String connectionId) {
        SshConnectionConfigPO po = sshConnectionConfigDAO.queryByConnectionId(connectionId);
        return po != null ? toConfigEntity(po) : null;
    }

    // ========== Entity <-> PO 转换 ==========

    private SshConnectionPO toPO(SshConnectionEntity entity) {
        // 加密密码和私钥
        String encryptedPassword = entity.getPassword();
        String encryptedPrivateKey = entity.getPrivateKey();
        Integer encryptedFlag = entity.getEncrypted();

        if (encryptedPassword != null && !encryptedPassword.isEmpty() && !passwordEncryptor.isEncrypted(encryptedPassword)) {
            encryptedPassword = passwordEncryptor.encrypt(encryptedPassword);
            encryptedFlag = 1;
        }
        if (encryptedPrivateKey != null && !encryptedPrivateKey.isEmpty()) {
            // 先把「私钥 + 路径 + 口令」打包，再整体加密，避免口令明文落库
            String packed = packPrivateKey(encryptedPrivateKey,
                    entity.getPrivateKeyPath(), entity.getPrivateKeyPassphrase());
            if (!passwordEncryptor.isEncrypted(packed)) {
                encryptedPrivateKey = passwordEncryptor.encrypt(packed);
                encryptedFlag = 1;
            } else {
                encryptedPrivateKey = packed;
            }
        }

        return SshConnectionPO.builder()
                .id(entity.getId())
                .connectionId(entity.getConnectionId())
                .connectionName(entity.getConnectionName())
                .host(entity.getHost())
                .port(entity.getPort())
                .username(entity.getUsername())
                .authType(entity.getAuthType() != null ? entity.getAuthType().getCode() : AuthTypeEnum.PASSWORD.getCode())
                .password(encryptedPassword)
                .privateKey(encryptedPrivateKey)
                .encrypted(encryptedFlag)
                .status(entity.getStatus() != null ? entity.getStatus().getCode() : ConnectionStatusEnum.DISCONNECTED.getCode())
                .userId(entity.getUserId())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    private SshConnectionEntity toEntity(SshConnectionPO po) {
        // 解密密码和私钥
        String password = po.getPassword();
        String privateKey = po.getPrivateKey();

        if (po.getEncrypted() != null && po.getEncrypted() == 1) {
            if (password != null && !password.isEmpty()) {
                password = passwordEncryptor.decrypt(password);
            }
            if (privateKey != null && !privateKey.isEmpty()) {
                privateKey = passwordEncryptor.decrypt(privateKey);
            }
        }

        // 解包私钥：path / passphrase 是界面回显与重连用的补充信息
        String privateKeyPath = null;
        String privateKeyPassphrase = null;
        if (privateKey != null && privateKey.startsWith(KEY_ENVELOPE_PREFIX)) {
            String[] parts = privateKey.split("\\|", -1);
            privateKeyPath = decodePart(parts, 1);
            privateKeyPassphrase = decodePart(parts, 2);
            privateKey = decodePart(parts, 3);
        }

        return SshConnectionEntity.builder()
                .id(po.getId())
                .connectionId(po.getConnectionId())
                .connectionName(po.getConnectionName())
                .host(po.getHost())
                .port(po.getPort())
                .username(po.getUsername())
                .authType(AuthTypeEnum.fromCode(po.getAuthType()))
                .password(password)
                .privateKey(privateKey)
                .privateKeyPath(privateKeyPath)
                .privateKeyPassphrase(privateKeyPassphrase)
                .encrypted(po.getEncrypted())
                .status(ConnectionStatusEnum.fromCode(po.getStatus()))
                .userId(po.getUserId())
                .createdAt(po.getCreatedAt())
                .updatedAt(po.getUpdatedAt())
                .build();
    }

    private SshConnectionConfigPO toConfigPO(SshConnectionConfigEntity entity) {
        return SshConnectionConfigPO.builder()
                .id(entity.getId())
                .connectionId(entity.getConnectionId())
                .connectTimeout(entity.getConnectTimeout())
                .keepaliveInterval(entity.getKeepaliveInterval())
                .startupCommand(entity.getStartupCommand())
                .compression(booleanToInt(entity.getCompression()))
                .strictHostKeyCheck(booleanToInt(entity.getStrictHostKeyCheck()))
                .knownHosts(entity.getKnownHosts())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    private SshConnectionConfigEntity toConfigEntity(SshConnectionConfigPO po) {
        return SshConnectionConfigEntity.builder()
                .id(po.getId())
                .connectionId(po.getConnectionId())
                .connectTimeout(po.getConnectTimeout())
                .keepaliveInterval(po.getKeepaliveInterval())
                .startupCommand(po.getStartupCommand())
                .compression(intToBoolean(po.getCompression()))
                .strictHostKeyCheck(intToBoolean(po.getStrictHostKeyCheck()))
                .knownHosts(po.getKnownHosts())
                .updatedAt(po.getUpdatedAt())
                .build();
    }

    /**
     * 打包私钥相关字段。
     *
     * <p>没有路径也没有口令时保持原样（不套壳），让存量数据与纯私钥内容保持简洁。
     */
    private String packPrivateKey(String key, String path, String passphrase) {
        boolean hasPath = path != null && !path.isBlank();
        boolean hasPassphrase = passphrase != null && !passphrase.isBlank();
        if (!hasPath && !hasPassphrase) {
            return key;
        }
        return KEY_ENVELOPE_PREFIX
                + encodePart(path) + "|"
                + encodePart(passphrase) + "|"
                + encodePart(key);
    }

    private String encodePart(String value) {
        return value == null ? "" : Base64.getEncoder()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private String decodePart(String[] parts, int index) {
        if (index >= parts.length || parts[index].isEmpty()) {
            return null;
        }
        return new String(Base64.getDecoder().decode(parts[index]), StandardCharsets.UTF_8);
    }

    private Integer booleanToInt(Boolean val) {
        return Boolean.TRUE.equals(val) ? 1 : 0;
    }

    private Boolean intToBoolean(Integer val) {
        return val != null && val == 1;
    }

}

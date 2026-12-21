package com.xiaolin.infrastructure.adapter.repository;

import com.xiaolin.domain.sync.adapter.repository.ISyncVersionRepository;
import com.xiaolin.infrastructure.dao.ISyncVersionDao;
import com.xiaolin.infrastructure.dao.po.SyncAgentConfigPO;
import com.xiaolin.infrastructure.dao.po.SyncChatMessageSummaryPO;
import com.xiaolin.infrastructure.dao.po.SyncChatSessionPO;
import com.xiaolin.infrastructure.dao.po.SyncModelConfigPO;
import com.xiaolin.infrastructure.dao.po.SyncSshConnectionPO;
import com.xiaolin.infrastructure.dao.po.SyncUserPO;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 用户数据版本仓储实现
 *
 * <p>按数据域聚合查询用户相关表的关键字段并计算摘要：只读无写入，
 * 轮询实现
 *
 * @author xiaolin
 */
@Repository
public class SyncVersionRepository implements ISyncVersionRepository {

    @Resource
    private ISyncVersionDao syncVersionDao;

    @Override
    public Map<String, String> querySections(String userId) {
        Map<String, String> sections = new LinkedHashMap<>();

        /* 用户资料（昵称 / 角色 / 官网绑定状态） */
        sections.put("user", fingerprint(rows(
                syncVersionDao.queryUserList(userId), this::toUserRow)));

        /* SSH 连接列表与高级配置（排除运行态 status / updated_at，避免连接状态变化触发无意义刷新） */
        sections.put("ssh", fingerprint(rows(
                syncVersionDao.querySshConnectionList(userId), this::toSshConnectionRow)));

        /* 模型配置（不读取密钥内容，只看是否存在） */
        sections.put("models", fingerprint(rows(
                syncVersionDao.queryModelConfigList(userId), this::toModelConfigRow)));

        /* 智能体配置与模型绑定 */
        sections.put("agents", fingerprint(rows(
                syncVersionDao.queryAgentConfigList(userId), this::toAgentConfigRow)));

        /* 历史会话列表 */
        sections.put("sessions", fingerprint(rows(
                syncVersionDao.queryChatSessionList(userId), this::toChatSessionRow)));

        /* 历史消息（条数 / 最大 id / 总长度，覆盖新增、删除与内容修改） */
        sections.put("messages", fingerprint(List.of(
                toMessageSummaryRow(syncVersionDao.queryChatMessageSummary(userId)))));

        return sections;
    }

    /**
     * 把 DAO 查询结果按行转换为「列名 → 文本值」的规范化视图，保持 SQL 的 ORDER BY 顺序
     */
    private <T> List<Map<String, String>> rows(List<T> list, Function<T, Map<String, String>> mapper) {
        if (list == null || list.isEmpty()) {
            return List.of();
        }
        List<Map<String, String>> result = new ArrayList<>(list.size());
        for (T item : list) {
            if (item != null) {
                result.add(mapper.apply(item));
            }
        }
        return result;
    }

    private Map<String, String> toUserRow(SyncUserPO po) {
        return rowOf(
                "user_id", po.getUserId(),
                "username", po.getUsername(),
                "nickname", po.getNickname(),
                "role", po.getRole(),
                "cloud_uid", po.getCloudUid(),
                "cloud_bound_at", po.getCloudBoundAt(),
                "updated_at", po.getUpdatedAt());
    }

    private Map<String, String> toSshConnectionRow(SyncSshConnectionPO po) {
        return rowOf(
                "connection_id", po.getConnectionId(),
                "connection_name", po.getConnectionName(),
                "host", po.getHost(),
                "port", po.getPort(),
                "username", po.getUsername(),
                "auth_type", po.getAuthType(),
                "has_password", po.getHasPassword(),
                "has_private_key", po.getHasPrivateKey(),
                "connect_timeout", po.getConnectTimeout(),
                "keepalive_interval", po.getKeepaliveInterval(),
                "startup_command", po.getStartupCommand(),
                "compression", po.getCompression(),
                "strict_host_key_check", po.getStrictHostKeyCheck());
    }

    private Map<String, String> toModelConfigRow(SyncModelConfigPO po) {
        return rowOf(
                "id", po.getId(),
                "name", po.getName(),
                "base_url", po.getBaseUrl(),
                "model_name", po.getModelName(),
                "completions_path", po.getCompletionsPath(),
                "reasoning_effort", po.getReasoningEffort(),
                "updated_at", po.getUpdatedAt(),
                "has_api_key", po.getHasApiKey());
    }

    private Map<String, String> toAgentConfigRow(SyncAgentConfigPO po) {
        return rowOf(
                "id", po.getId(),
                "agent_id", po.getAgentId(),
                "name", po.getName(),
                "description", po.getDescription(),
                "model_config_id", po.getModelConfigId(),
                "enabled", po.getEnabled(),
                "updated_at", po.getUpdatedAt());
    }

    private Map<String, String> toChatSessionRow(SyncChatSessionPO po) {
        return rowOf(
                "id", po.getId(),
                "agent_id", po.getAgentId(),
                "title", po.getTitle(),
                "message_count", po.getMessageCount(),
                "created_at", po.getCreatedAt(),
                "updated_at", po.getUpdatedAt());
    }

    private Map<String, String> toMessageSummaryRow(SyncChatMessageSummaryPO po) {
        return rowOf(
                "message_count", po == null || po.getMessageCount() == null ? 0L : po.getMessageCount(),
                "max_id", po == null || po.getMaxId() == null ? 0L : po.getMaxId(),
                "total_length", po == null || po.getTotalLength() == null ? 0L : po.getTotalLength());
    }

    private Map<String, String> rowOf(Object... keyValues) {
        Map<String, String> row = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            row.put((String) keyValues[i], String.valueOf(keyValues[i + 1]));
        }
        return row;
    }

    /**
     * 把查询结果规范化后做摘要：列按键名排序，行顺序沿用 SQL 的 ORDER BY
     */
    private String fingerprint(List<Map<String, String>> rows) {
        StringBuilder raw = new StringBuilder();
        for (Map<String, String> row : rows) {
            raw.append('{');
            row.entrySet().stream()
                    .sorted(Map.Entry.comparingByKey(String.CASE_INSENSITIVE_ORDER))
                    .forEach(entry -> raw.append(entry.getKey())
                            .append('=')
                            .append(entry.getValue())
                            .append(';'));
            raw.append('}');
        }
        return digest(raw.toString());
    }

    private String digest(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

}

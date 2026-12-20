package com.xiaolin.domain.agent.model.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户模型渠道配置实体
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ModelConfigEntity {

    private Long id;

    /** 所属用户ID */
    private String userId;

    /** 配置名称 */
    private String name;

    /** API 基础地址（以 / 结尾） */
    private String baseUrl;

    /** API 密钥（仓储层加解密，领域内为明文） */
    private String apiKey;

    /** 模型 ID，如 gpt-4.1 / deepseek-flash */
    private String modelName;

    /** 补全路径，缺省 v1/chat/completions */
    private String completionsPath;

    /** 推理强度：minimal / low / medium / high（可空） */
    private String reasoningEffort;

    /** 逻辑删除：0 正常，1 已删除 */
    private Integer deleted;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

}

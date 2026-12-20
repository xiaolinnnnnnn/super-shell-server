package com.xiaolin.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户模型配置持久化对象（对应 model_config 表）
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ModelConfigPO {

    private Long id;

    private String userId;

    private String name;

    private String baseUrl;

    /** AES-256-GCM 密文 */
    private String apiKey;

    private String modelName;

    private String completionsPath;

    private String reasoningEffort;

    private Integer deleted;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

}

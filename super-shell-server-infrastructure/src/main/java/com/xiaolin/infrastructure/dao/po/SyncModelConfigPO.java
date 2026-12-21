package com.xiaolin.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户数据版本指纹投影：模型配置（对应 model_config 表部分字段）
 *
 * <p>不读取 API Key 原文，只暴露是否已配置标记。
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SyncModelConfigPO {

    private Long id;

    private String name;

    private String baseUrl;

    private String modelName;

    private String completionsPath;

    private String reasoningEffort;

    private LocalDateTime updatedAt;

    private Integer hasApiKey;

}

package com.xiaolin.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 模型配置响应（apiKey 只回显掩码，不返回明文）
 *
 * @author xiaolin
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ModelConfigResponseDTO {

    private Long id;

    private String name;

    private String baseUrl;

    private String modelName;

    private String completionsPath;

    private String reasoningEffort;

    /** 是否已配置密钥 */
    private Boolean hasApiKey;

    /** 掩码后的密钥，如 sk-1****abcd */
    private String apiKeyMasked;

    private String createdAt;

    private String updatedAt;

}

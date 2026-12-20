package com.xiaolin.api.dto;

import lombok.Data;

/**
 * 模型配置请求（新增 / 更新 / 连通性测试共用）
 *
 * @author xiaolin
 */
@Data
public class ModelConfigRequestDTO {

    /** 为空表示新增，非空表示更新 */
    private Long id;

    /** 配置名称 */
    private String name;

    /** API 基础地址（以 / 结尾） */
    private String baseUrl;

    /** API 密钥（更新时留空表示保留原值） */
    private String apiKey;

    /** 模型 ID，如 gpt-4.1 / deepseek-flash */
    private String modelName;

    /** 补全路径，缺省 v1/chat/completions */
    private String completionsPath;

    /** 推理强度：minimal / low / medium / high（可空） */
    private String reasoningEffort;

}

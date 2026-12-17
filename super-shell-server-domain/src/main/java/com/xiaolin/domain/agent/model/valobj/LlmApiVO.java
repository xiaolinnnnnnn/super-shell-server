package com.xiaolin.domain.agent.model.valobj;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * LLM 渠道配置值对象（baseUrl + apiKey）。
 *
 * <p>装配链路：AiApiNode 解析 yml → DynamicContext.llmApi →
 * RunnerNode 透传进 AiAgentRegisterVO，供意图识别、规划器等旁路能力复用
 * 与主 Agent 同一套渠道配置。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmApiVO {

    /** 渠道地址（如 https://api.deepseek.com） */
    private String baseUrl;

    /** 渠道密钥 */
    private String apiKey;
}

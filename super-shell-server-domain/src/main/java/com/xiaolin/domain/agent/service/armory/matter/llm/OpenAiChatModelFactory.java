package com.xiaolin.domain.agent.service.armory.matter.llm;

import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.xiaolin.domain.agent.model.valobj.LlmApiVO;
import com.xiaolin.domain.agent.service.armory.matter.llm.converter.ThinkingChatModel;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * OpenAI 兼容渠道的 ChatModel 工厂。
 *
 * <p>Spring AI 2.0 起模型构建走 OpenAI 官方客户端（{@link OpenAIClient}），
 * 各处（主 Agent、意图分类器、规划器）统一在这里创建，
 * 渠道地址 / 密钥 / 模型名 / 工具回调的差异全部收敛到参数里。
 */
@Slf4j
@Service
public class OpenAiChatModelFactory {

    /**
     * 构建一个 ChatModel。
     *
     * <p>返回值外面统一套一层 {@link ThinkingChatModel}：把 DeepSeek 等模型的
     * {@code reasoning_content} 转成 ADK 认的 thought part，上层才能做到
     * 「思考边说边到」。非流式调用不受影响（原样透传）。
     *
     * @param api              渠道配置（baseUrl + apiKey）
     * @param modelName        模型名（如 deepseek-reasoner）
     * @param toolCallbacks    工具回调（可为空：意图识别等纯文本场景不挂工具）
     * @param reasoningEffort  推理强度（仅推理模型生效，可空）
     */
    public ChatModel create(LlmApiVO api, String modelName,
                            List<ToolCallback> toolCallbacks, String reasoningEffort) {
        OpenAiChatOptions.Builder options = OpenAiChatOptions.builder()
                .model(modelName)
                // 开启流式 usage 统计：OpenAI 协议要求 stream_options.include_usage=true，
                // 末块才返回完整 usage（含缓存命中数）。
                .streamUsage(true);
        if (toolCallbacks != null && !toolCallbacks.isEmpty()) {
            options.toolCallbacks(toolCallbacks);
        }
        if (StringUtils.isNotBlank(reasoningEffort)) {
            options.reasoningEffort(reasoningEffort);
        }
        OpenAIClient client = client(api);
        OpenAiChatModel model = OpenAiChatModel.builder()
                .openAiClient(client)
                // 流式（ADK SSE）走的是异步客户端；只给同步客户端时，
                // Builder 会自己去 new 一个 async client，那里没有 apiKey 会直接抛
                // "At least one credential source must be specified"。
                .openAiClientAsync(client.async())
                .options(options.build())
                .build();
        log.info("构建 ChatModel：baseUrl={}, model={}, tools={}",
                api.getBaseUrl(), modelName, toolCallbacks == null ? 0 : toolCallbacks.size());
        return new ThinkingChatModel(model);
    }

    /** 按渠道配置构建 OpenAI 官方客户端（OkHttp 实现） */
    public OpenAIClient client(LlmApiVO api) {
        return OpenAIOkHttpClient.builder()
                .baseUrl(api.getBaseUrl())
                .apiKey(api.getApiKey())
                .build();
    }
}

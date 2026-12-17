package com.xiaolin.test.support;

import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.tool.ToolCallback;

import java.util.List;

/**
 * 手动演示脚本共用的 ChatModel 构建器。
 *
 * <p>Spring AI 2.0 起 {@code org.springframework.ai.openai.api.OpenAiApi} 已被移除，
 * 模型改为基于 OpenAI 官方客户端构建（与生产侧
 * {@code OpenAiChatModelFactory} 保持同一套写法）：
 * <ul>
 *   <li>同步客户端给非流式 {@code call()}；</li>
 *   <li>异步客户端给 ADK 的流式链路——只给同步客户端时，Builder 会自建一个
 *       没有 apiKey 的 async client，直接抛「At least one credential source must be specified」。</li>
 * </ul>
 *
 * <p>这些演示脚本只用于人工跑 {@code main}，不参与自动化测试。
 *
 * @author xiaolin
 */
public final class DemoChatModel {

    private DemoChatModel() {
    }

    /**
     * 按渠道地址 + 模型名构建 ChatModel。
     *
     * @param baseUrl       渠道地址（例如 https://apis.itedus.cn）
     * @param modelName     模型名（例如 gpt-4.1 / deepseek-reasoner）
     * @param toolCallbacks 工具回调，可为 null
     */
    public static ChatModel create(String baseUrl, String modelName, List<ToolCallback> toolCallbacks) {
        OpenAIClient client = OpenAIOkHttpClient.builder()
                .baseUrl(baseUrl)
                .apiKey(System.getenv("SUPER_SHELL_AI_API_KEY"))
                .build();

        OpenAiChatOptions.Builder options = OpenAiChatOptions.builder().model(modelName);
        if (toolCallbacks != null && !toolCallbacks.isEmpty()) {
            options.toolCallbacks(toolCallbacks);
        }

        return OpenAiChatModel.builder()
                .openAiClient(client)
                .openAiClientAsync(client.async())
                .options(options.build())
                .build();
    }
}

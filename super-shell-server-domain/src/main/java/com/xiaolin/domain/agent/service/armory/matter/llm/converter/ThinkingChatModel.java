package com.xiaolin.domain.agent.service.armory.matter.llm.converter;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 推理内容适配器：把 Spring AI 2.0 的 {@code reasoningContent} 元数据翻成 ADK 的 thought part。
 *
 * <p>背景（实测 Spring AI 2.0.1 + google-adk-spring-ai 1.15.0）：
 * <ul>
 *   <li>DeepSeek 的 {@code reasoning_content} 会被 Spring AI 解析进
 *       {@link AssistantMessage#getMetadata()} 的 {@code reasoningContent} 键，
 *       但值是**累计全文**（第 N 个 chunk 带的是前 N 段的拼接），不是增量。</li>
 *   <li>ADK 的 SpringAI 适配器只认两个键：{@code isThought=true}（据此调用
 *       {@code Part.builder().text(...).thought(true)}）与 {@code signature}。</li>
 * </ul>
 *
 * <p>所以这里做两件事：把累计值差分回增量，再以 {@code isThought=true} 的独立
 * {@link ChatResponse} 补一帧给 ADK。这样 ADK 事件流里就真的有 thought part，
 * 上层（{@code AiCallNode}）按 {@code part.thought()} 逐字推 {@code thinking} 事件，
 * 做到「思考边说边到」，不依赖任何反射/HTTP 拦截补丁。
 *
 * <p>非流式 {@link #call(Prompt)} 原样透传：单次响应里没有「边说边到」的语义，
 * 且意图识别等场景不需要推理内容。
 */
@Slf4j
public class ThinkingChatModel implements ChatModel {

    /** Spring AI OpenAiChatModel 里的私有常量，值是固定的元数据键 */
    private static final String REASONING_KEY = "reasoningContent";
    /** ADK MessageConverter 识别的思考标记 */
    private static final String THOUGHT_FLAG = "isThought";

    private final ChatModel delegate;

    public ThinkingChatModel(ChatModel delegate) {
        this.delegate = delegate;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        return delegate.call(prompt);
    }

    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        // 每个 generation 的「已消费推理长度」，用累计值做差分
        Map<Integer, String> consumed = new HashMap<>();
        return delegate.stream(prompt).concatMap(response -> {
            List<ChatResponse> frames = new ArrayList<>(2);
            int index = 0;
            for (Generation generation : response.getResults()) {
                String reasoning = reasoningOf(generation);
                String delta = consume(consumed, index, reasoning);
                if (!delta.isEmpty()) {
                    frames.add(thoughtFrame(generation, delta, response));
                }
                index++;
            }
            // 原始帧放最后：思考先到、正文后到
            frames.add(response);
            return Flux.fromIterable(frames);
        });
    }

    @Override
    public ChatOptions getOptions() {
        // ADK 的 SpringAI 适配器用 getOptions() 判断渠道类型并合并出 ChatOptions；
        // 委托给真实模型（OpenAiChatModel 返回 OpenAiChatOptions），
        // 否则会退化成 DefaultToolCallingChatOptions，在 OpenAiChatModel 里强转失败。
        return delegate.getOptions();
    }

    @Override
    public ChatOptions getDefaultOptions() {
        return delegate.getDefaultOptions();
    }

    // ═══════════════════════════════════════════════════════════════
    //  内部实现
    // ═══════════════════════════════════════════════════════════════

    private String reasoningOf(Generation generation) {
        AssistantMessage message = generation.getOutput();
        if (message == null || message.getMetadata() == null) {
            return "";
        }
        Object value = message.getMetadata().get(REASONING_KEY);
        return value instanceof String text ? text : "";
    }

    /**
     * 累计值 → 本次增量。
     *
     * <p>正常情况累计值以旧值为前缀；若模型换了新的推理段落（前缀不匹配），
     * 直接整段作为增量，避免吞内容。
     */
    private String consume(Map<Integer, String> consumed, int index, String accumulated) {
        if (accumulated == null || accumulated.isEmpty()) {
            return "";
        }
        String previous = consumed.getOrDefault(index, "");
        String delta;
        if (accumulated.startsWith(previous)) {
            delta = accumulated.substring(previous.length());
        } else {
            delta = accumulated;
        }
        consumed.put(index, accumulated);
        return delta;
    }

    /** 造一帧「只含思考文本」的响应，带上 ADK 认的 isThought 标记 */
    private ChatResponse thoughtFrame(Generation source, String delta, ChatResponse origin) {
        AssistantMessage thought = AssistantMessage.builder()
                .content(delta)
                .properties(Map.of(THOUGHT_FLAG, Boolean.TRUE))
                .build();
        Generation generation = new Generation(thought, source.getMetadata());
        ChatResponseMetadata metadata = origin.getMetadata();
        return metadata != null
                ? new ChatResponse(List.of(generation), metadata)
                : new ChatResponse(List.of(generation));
    }
}

package com.xiaolin.domain.agent.service.armory.utils.eventbus;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.adk.events.Event;
import com.google.genai.types.Part;
import com.xiaolin.domain.agent.service.armory.matter.tools.dispatch.SubAgentDispatchTool;
import lombok.extern.slf4j.Slf4j;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 工具事件总线：把「子 Agent 内部发生的工具调用」回传给本轮对话的 SSE 流。
 *
 * <p>为什么需要它：
 * 当前架构里子 Agent 不是被 ADK 原生调度的，而是由 {@link SubAgentDispatchTool} 自己起一个
 * {@link com.google.adk.runner.Runner}、阻塞收集完事件后只把最终文本返回给父 Agent。
 * 这样一来，子 Agent 内部真正执行的 {@code executeCommand}（SshExecuteAdkTool）事件
 * 不会出现在父 Agent 的事件流里，前端「执行过程」里永远看不到工具调用。
 *
 * <p>桥接方式：{@code AiCallNode} 在一轮对话开始前按 ADK sessionId 注册一个 Sink，
 * 子 Agent 派发工具在遍历事件时把 function_call / function_response 转成回调推给 Sink，
 * Sink 再写 SSE。注册表按会话隔离，天然避免并发串台。
 */
@Slf4j
public final class ToolEventBus {

    /** 事件接收方（由 case 层实现，写 SSE） */
    public interface Sink {
        void onToolCall(String callId, String toolName, String args);

        void onToolResult(String callId, String toolName, String content, boolean success);
    }

    private static final Map<String, Sink> SINKS = new ConcurrentHashMap<>();
    /** 已经转发过的调用/结果 id，避免重复上报（ADK 聚合事件会回放） */
    private static final Map<String, Set<String>> SEEN = new ConcurrentHashMap<>();

    private ToolEventBus() {
    }

    public static void register(String sessionId, Sink sink) {
        if (sessionId == null || sessionId.isBlank() || sink == null) {
            return;
        }
        SINKS.put(sessionId, sink);
        SEEN.put(sessionId, ConcurrentHashMap.newKeySet());
    }

    public static void unregister(String sessionId) {
        if (sessionId == null) {
            return;
        }
        SINKS.remove(sessionId);
        SEEN.remove(sessionId);
    }

    /**
     * 转发一条 ADK 事件里的工具信息（子 Agent 的 Runner 事件）。
     *
     * @param sessionId 父会话 id（子 Agent 派发工具从 ToolContext 拿到）
     */
    public static void forwardEvent(String sessionId, Event event) {
        Sink sink = sessionId == null ? null : SINKS.get(sessionId);
        if (sink == null || event == null) {
            return;
        }
        Set<String> seen = SEEN.computeIfAbsent(sessionId, key -> ConcurrentHashMap.newKeySet());
        event.content().flatMap(content -> content.parts()).orElse(java.util.List.of())
                .forEach(part -> forwardPart(sink, seen, part));
    }

    private static void forwardPart(Sink sink, Set<String> seen, Part part) {
        part.functionCall().ifPresent(call -> {
            String callId = call.id().orElse("");
            String toolName = call.name().orElse("tool");
            if (callId.isBlank() || !seen.add("call:" + callId)) {
                return;
            }
            /*
             * 参数必须是 JSON：前端要按 key 取 command / request 来显示
             * 「执行命令 · 具体命令」那一行小字。这里原来用 String::valueOf，
             * 得到的是 Map.toString() 的 `{command=ls -la}`，不是 JSON，
             * 前端 JSON.parse 直接失败 → 右侧小字空白。
             */
            String args = call.args().map(ToolEventBus::toJson).orElse("");
            try {
                sink.onToolCall(callId, toolName, args);
            } catch (Exception e) {
                log.warn("转发工具调用事件失败: {}", e.getMessage());
            }
        });

        part.functionResponse().ifPresent(response -> {
            String callId = response.id().orElse("");
            String toolName = response.name().orElse("tool");
            if (callId.isBlank() || !seen.add("result:" + callId)) {
                return;
            }
            String content = response.response().map(ToolEventBus::toText).orElse("");
            boolean success = !content.toLowerCase().contains("success=false")
                    && !content.contains("无法执行");
            try {
                sink.onToolResult(callId, toolName, content, success);
            } catch (Exception e) {
                log.warn("转发工具结果事件失败: {}", e.getMessage());
            }
        });
    }

    /** Jackson 是固定依赖，单独提一个实例避免每次 new */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 工具入参 → JSON 串（前端按 key 取 command / request） */
    private static String toJson(Map<String, Object> value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("工具入参序列化失败，回退原始文本: {}", e.getMessage());
            return String.valueOf(value);
        }
    }

    /**
     * 工具结果 → 可读文本。
     *
     * <p>只有一个 String 字段时直接取该值（例如 {@code {output: "..."}} → 命令输出原文），
     * 多字段才退化成 JSON，避免前端「输出」区里出现一层无意义的包裹。
     */
    private static String toText(Map<String, Object> value) {
        if (value.size() == 1) {
            Optional<Object> only = value.values().stream().findFirst();
            if (only.isPresent() && only.get() instanceof String text) {
                return text;
            }
        }
        return toJson(value);
    }
}

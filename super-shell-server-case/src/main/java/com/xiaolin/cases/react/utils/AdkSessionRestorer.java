package com.xiaolin.cases.react.utils;

import com.google.adk.events.Event;
import com.google.adk.sessions.BaseSessionService;
import com.google.adk.sessions.Session;
import com.google.genai.types.Content;
import com.google.genai.types.Part;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * ADK 会话自愈：会话不存在时按原 sessionId 重建，并回放数据库里的对话历史。
 *
 * <p>背景：ADK 会话由 {@code TurnSessionService} 保存在内存中，应用重启即全部丢失；
 * 而前端 tab 里持久化的 sessionId 是后端 id，重启后会继续用它发消息。
 * 以前这种请求会直接撞上 ADK 的 {@code Session not found}，表现为「0 个事件 + 没有有效回复」。
 * 这里在建流之前补一步：先确认会话在不在，不在就原地重建并把历史补回去。
 *
 * @author xiaolin
 */
@Slf4j
@Component
public class AdkSessionRestorer {

    /** 回放上限：只补最近若干条，避免一次把上下文顶爆 */
    private static final int REPLAY_LIMIT = 40;

    /**
     * 确保 ADK 会话存在，缺失则重建并回放历史。
     *
     * @param sessionService ADK 会话服务
     * @param appName        智能体应用名（ADK 按 appName 分区）
     * @param userId         用户 ID
     * @param sessionId      会话 ID（缺失时按原值重建，保证前端手里的 id 继续可用）
     * @param agentId        智能体 ID，用于给 assistant 事件填 author
     * @param history        DB 恢复出来的对话历史（role/content）
     * @param currentMessage 本轮用户消息，回放时去重（它稍后会作为本轮输入单独发送）
     * @return 是否发生了重建
     */
    public boolean ensure(BaseSessionService sessionService,
                          String appName,
                          String userId,
                          String sessionId,
                          String agentId,
                          List<Map<String, Object>> history,
                          String currentMessage) {
        if (sessionService == null || isBlank(appName) || isBlank(userId) || isBlank(sessionId)) {
            return false;
        }

        try {
            boolean exists = !sessionService
                    .getSession(appName, userId, sessionId, Optional.empty())
                    .isEmpty()
                    .blockingGet();
            if (exists) {
                return false;
            }

            Session session = sessionService
                    .createSession(appName, userId, new ConcurrentHashMap<>(), sessionId)
                    .blockingGet();
            int replayed = replay(sessionService, session, agentId, history, currentMessage);
            log.warn("[rehydrate] ADK 会话不存在，已按原 sessionId 重建 sessionId={} appName={} userId={} 回放历史 {} 条",
                    sessionId, appName, userId, replayed);
            return true;

        } catch (Exception e) {
            /*
             * 重建失败不阻断本轮：后面 ADK 仍会抛 Session not found，
             * 但至少有这条日志说明「自愈没成功」，不用再靠猜。
             */
            log.error("[rehydrate] 会话重建失败 sessionId={} appName={}", sessionId, appName, e);
            return false;
        }
    }

    /**
     * 把历史消息回放成 ADK 事件。
     *
     * <p>只回放 user / assistant 的纯文本，工具消息跳过：ADK 的 Content 只有 user/model 两种 role，
     * 硬塞 functionResponse 需要原始调用 ID，历史里未必齐全，宁可不补。
     */
    private int replay(BaseSessionService sessionService,
                       Session session,
                       String agentId,
                       List<Map<String, Object>> history,
                       String currentMessage) {
        if (history == null || history.isEmpty()) {
            return 0;
        }

        List<Map<String, Object>> usable = new ArrayList<>();
        for (Map<String, Object> message : history) {
            String role = asText(message.get("role"));
            String content = asText(message.get("content"));
            if (content.isBlank()) {
                continue;
            }
            if (!"user".equals(role) && !"assistant".equals(role) && !"model".equals(role)) {
                continue;
            }
            usable.add(message);
        }

        // 本轮用户消息已经追加到 history 末尾，回放时要跳过，否则模型会收到两遍
        if (!usable.isEmpty()) {
            Map<String, Object> last = usable.get(usable.size() - 1);
            if ("user".equals(asText(last.get("role")))
                    && !isBlank(currentMessage)
                    && currentMessage.trim().equals(asText(last.get("content")).trim())) {
                usable.remove(usable.size() - 1);
            }
        }

        int from = Math.max(0, usable.size() - REPLAY_LIMIT);
        int replayed = 0;
        for (Map<String, Object> message : usable.subList(from, usable.size())) {
            boolean fromUser = "user".equals(asText(message.get("role")));
            Event event = Event.builder()
                    .id(UUID.randomUUID().toString())
                    .invocationId("rehydrate-" + UUID.randomUUID())
                    .author(fromUser ? "user" : (isBlank(agentId) ? "assistant" : agentId))
                    .content(Content.builder()
                            .role(fromUser ? "user" : "model")
                            .parts(Part.builder().text(asText(message.get("content"))).build())
                            .build())
                    .build();
            sessionService.appendEvent(session, event).blockingGet();
            replayed++;
        }
        return replayed;
    }

    private String asText(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

}

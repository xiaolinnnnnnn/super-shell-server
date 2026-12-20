package com.xiaolin.domain.agent.service.armory.catalog;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 会话 → 运行时智能体 ID 映射
 *
 * <p>ADK 工具上下文里只有父 Agent 的名称（如 sshOperator），拿不到运行时装配 ID；
 * 派发类工具（批量 / 动态计划）需要按运行时 ID 去 {@link AgentCatalog} 精确查找当前用户的子 Agent，
 * 避免多用户下跨分组兜底命中别人的运行时分组。这里按会话记录当前轮使用的运行时智能体 ID。
 *
 * @author xiaolin
 */
@Component
public class RuntimeAgentSessionCatalog {

    private final Map<String, String> sessionRuntimeAgent = new ConcurrentHashMap<>();

    public void bind(String sessionId, String runtimeAgentId) {
        if (sessionId == null || sessionId.isBlank() || runtimeAgentId == null || runtimeAgentId.isBlank()) {
            return;
        }
        sessionRuntimeAgent.put(sessionId, runtimeAgentId);
    }

    public String get(String sessionId) {
        return sessionId == null ? null : sessionRuntimeAgent.get(sessionId);
    }

    public void unbind(String sessionId) {
        if (sessionId != null) {
            sessionRuntimeAgent.remove(sessionId);
        }
    }

}

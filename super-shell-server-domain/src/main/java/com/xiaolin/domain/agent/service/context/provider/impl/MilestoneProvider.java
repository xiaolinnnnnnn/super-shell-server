package com.xiaolin.domain.agent.service.context.provider.impl;

import com.xiaolin.domain.agent.model.valobj.prompt.MilestoneVO;
import com.xiaolin.domain.agent.service.context.provider.ContextProvider;
import com.xiaolin.domain.agent.service.prompt.dynamic.MilestoneTracker;
import org.springframework.stereotype.Component;

import jakarta.annotation.Resource;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 里程碑上下文提供者（order=30）
 * <p>
 * 功能：把会话中的"关键事件"（用户纠偏、任务切换、工具报错等）注入上下文，
 * 让模型感知对话过程中的重要转折点，避免重复犯错。
 * <p>
 * 运行过程：
 * <pre>
 *   ReAct 循环中（AiCallNode / ToolCallNode）
 *   每条 user/tool 消息 --> PromptService.detectAndRecordMilestone()
 *                              |
 *                              v
 *                     MilestoneTracker（正则识别 + 会话级缓存）
 *                     user: "不对/换个思路" --> TASK_CHANGE
 *                     user: "完成/搞定"     --> TASK_COMPLETE
 *                     user: "不要/停/别"    --> USER_CORRECTION
 *                     tool: "error/failed"  --> ERROR
 *                              |
 *   ============ 下一轮 provide() 时 ============
 *                              |
 *                              v
 *                     MilestoneTracker.getRecent(sessionId, 10)
 *                              |
 *                              v
 *                     Map{ milestoneVOS: 最近10条里程碑 }
 *                              |
 *                              v
 *              消息前缀 [关键事件] 段落：- [ERROR] xxx
 * </pre>
 *
 * @author xiaolin
 */
@Component
public class MilestoneProvider implements ContextProvider {

    @Resource
    private MilestoneTracker milestoneTracker;

    @Override
    public String getName() {
        return "milestoneVO";
    }

    @Override
    public int getOrder() {
        return 30;
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public Map<String, Object> provide(String sessionId, String userId, String terminalSessionId, List<Map<String, Object>> messageHistory) {
        Map<String, Object> result = new HashMap<>();
        /*
         * 「[USER_CORRECTION] 不要调用任何工具」这类一次性指令会被当成里程碑一直注入。
         * 用户后来重新接了终端让 AI 干活，模型仍会照着旧指令拒绝动手。
         * 一次性指令只对当轮有效，不进后续上下文。
         */
        List<MilestoneVO> milestoneVOS = milestoneTracker.getRecent(sessionId, 10).stream()
                .filter(item -> !isTurnScopedInstruction(item.getContent()))
                .toList();
        result.put("milestoneVOS", milestoneVOS);
        return result;
    }

    /** 一次性指令特征（与长期记忆的过滤口径保持一致） */
    private boolean isTurnScopedInstruction(String content) {
        if (content == null || content.isBlank()) {
            return false;
        }
        return content.contains("只回复")
                || content.contains("只回答")
                || content.contains("不要调用")
                || content.contains("不要使用")
                || content.contains("不要用")
                || content.contains("这一次")
                || content.contains("本次")
                || content.contains("这一步");
    }

}

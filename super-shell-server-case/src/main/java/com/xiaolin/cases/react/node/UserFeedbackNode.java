package com.xiaolin.cases.react.node;

import com.xiaolin.api.dto.ChatRequestDTO;
import com.xiaolin.api.dto.ReActResultDTO;
import com.xiaolin.cases.react.AbstractAIAgentReActSupport;
import com.xiaolin.cases.react.factory.DefaultReActFactory;
import com.xiaolin.domain.agent.service.IChatContextService;
import com.xiaolin.domain.agent.service.IPromptService;
import com.xiaolin.domain.agent.service.armory.matter.tools.SshExecuteAdkTool;
import cn.bugstack.wrench.design.framework.tree.StrategyHandler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import jakarta.annotation.Resource;

/**
 * ReAct 用户反馈/结束节点
 *
 * <p>职责：
 * 1. 组装最终结果
 * 2. 清理会话绑定的终端资源
 * 3. 将 DynamicContext 中的统计信息同步到 ResultDTO
 * 4. 清理会话级别的上下文缓存（如工具摘要、里程碑等）
 *
 * @author xiaolin
 */
@Slf4j
@Component("reactUserFeedbackNode")
public class UserFeedbackNode extends AbstractAIAgentReActSupport {

    @Resource
    private IChatContextService chatContextService;

    @Resource
    private IPromptService promptService;

    @Override
    protected ReActResultDTO doApply(ChatRequestDTO requestParameter, DefaultReActFactory.DynamicContext dynamicContext) throws Exception {
        log.info("ReAct UserFeedbackNode - 生成最终结果");

        String sessionId = dynamicContext.getSessionId();

        // 1. 构建最终结果
        ReActResultDTO result = dynamicContext.getResult();
        result.setFinalResponse(dynamicContext.getAssistantContent() != null
                ? dynamicContext.getAssistantContent().toString() : "");

        // 2. 同步真实的统计数据
        result.setTotalSteps(dynamicContext.getStep());
        result.setTotalToolCalls(dynamicContext.getTotalToolCallCount().get());

        // 3. 将会话中实际执行的工具调用记录设置到结果中
        result.setToolCalls(dynamicContext.getExecutedToolCalls());

        // 4. 发送收尾事件（流式场景；非流式 emitter 为空时自动跳过）
        sendDoneEvent(dynamicContext.getEmitter(), result);

        // 5. 清理资源绑定和缓存
        unbindTerminalSession(sessionId);
        clearCurrentTerminalSession();
        SshExecuteAdkTool.clearCurrentTerminalSession();
        chatContextService.clearSessionContext(sessionId);
        promptService.clearMilestones(sessionId);

        log.info("会话 {} 结束，总步数: {}, 总工具调用: {}, 状态: {}",
                sessionId, result.getTotalSteps(), result.getTotalToolCalls(), dynamicContext.getStopReason());

        return result;
    }

    @Override
    public StrategyHandler<ChatRequestDTO, DefaultReActFactory.DynamicContext, ReActResultDTO> get(
            ChatRequestDTO requestParameter, DefaultReActFactory.DynamicContext dynamicContext) throws Exception {
        // 这是链条最后一环
        return defaultStrategyHandler;
    }

}
package com.xiaolin.cases.react.node;

import cn.bugstack.wrench.design.framework.tree.StrategyHandler;
import com.xiaolin.api.dto.ChatRequestDTO;
import com.xiaolin.api.dto.ReActResultDTO;
import com.xiaolin.cases.react.AbstractAgentReActSupport;
import com.xiaolin.cases.react.factory.DefaultReActFactory;
import com.xiaolin.cases.react.utils.TerminalSessionBinder;
import com.xiaolin.domain.agent.service.IChatContextService;
import com.xiaolin.domain.agent.service.IPromptService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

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
public class UserFeedbackNode extends AbstractAgentReActSupport {

    @Resource
    private IChatContextService chatContextService;

    @Resource
    private IPromptService promptService;

    @Resource
    private TerminalSessionBinder terminalSessionBinder;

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
        /*
         * 终止原因必须同步进结果对象：前端靠 done 事件里的 stopReason / result.stopReason
         * 区分「正常完成」和「用户取消」
         */
        result.setStopReason(dynamicContext.getStopReason());

        // 3. 将会话中实际执行的工具调用记录设置到结果中
        result.setToolCalls(dynamicContext.getExecutedToolCalls());

        // 4. 发送收尾事件（流式场景；非流式 emitter 为空时自动跳过）
        //    失败态先补一条 error 事件：前端要能区分「空回复」和「执行失败」，才能触发会话重建重试
        if ("error".equals(dynamicContext.getStopReason())) {
            sendErrorEvent(dynamicContext.getEmitter(), dynamicContext.getErrorMessage());
        }
        sendDoneEvent(dynamicContext.getEmitter(), result);

        // 5. 清理资源绑定和缓存（终端三处绑定一起解掉）
        terminalSessionBinder.releaseSession(sessionId);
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

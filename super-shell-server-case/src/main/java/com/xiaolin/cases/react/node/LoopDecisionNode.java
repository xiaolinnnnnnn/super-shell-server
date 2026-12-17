package com.xiaolin.cases.react.node;

import cn.bugstack.wrench.design.framework.tree.StrategyHandler;
import com.xiaolin.api.dto.ChatRequestDTO;
import com.xiaolin.api.dto.ReActResultDTO;
import com.xiaolin.cases.react.AbstractAgentReActSupport;
import com.xiaolin.cases.react.factory.DefaultReActFactory;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/**
 * ReAct 循环决策节点
 *
 * <p>职责：
 * 1. 检查终止条件（错误、最大步数、最大工具调用次数、用户终止、finish 指令）
 * 2. 根据终止原因决定「继续回环」还是「收口到 UserFeedbackNode」
 *
 * <p><b>判定口径</b>：{@link #doApply} 负责写入 {@code stopReason}（本类是全链路唯一的终止判定点），
 * {@link #get} 只读它——只要 {@code stopReason} 非空就收口。
 * 早期版本 get() 忽略 stopReason、只比 step 与 maxSteps，导致「正常答完也要跑到 50 步」。
 *
 * @author xiaolin
 */
@Slf4j
@Component("reactLoopDecisionNode")
public class LoopDecisionNode extends AbstractAgentReActSupport {

    @Resource
    @Lazy
    private AICallNode aiCallNode;

    @Resource
    private UserFeedbackNode userFeedbackNode;

    @Override
    protected ReActResultDTO doApply(ChatRequestDTO requestParameter, DefaultReActFactory.DynamicContext dynamicContext) throws Exception {
        log.info("ReAct LoopDecisionNode - 检查结束条件，当前步数: {}/{}",
                dynamicContext.getStep(), dynamicContext.getMaxSteps());

        // 1. 已有终止原因（取消 / 上一步失败）：不再覆盖，直接收口
        String stopReason = dynamicContext.getStopReason();
        if (stopReason != null) {
            log.info("已设置终止原因: {}，直接收口", stopReason);
            return router(requestParameter, dynamicContext);
        }

        // 2. 检查最大步数（防死循环的最后一道闸）
        if (dynamicContext.getStep() >= dynamicContext.getMaxSteps()) {
            log.info("达到最大步数: {}, 终止处理", dynamicContext.getMaxSteps());
            dynamicContext.setStopReason("max_steps");
            dynamicContext.getResult().setMaxStepsReached(true);
            return router(requestParameter, dynamicContext);
        }

        // 3. 检查最大工具调用次数 (使用一致的计数器)
        if (dynamicContext.getTotalToolCallCount().get() >= dynamicContext.getMaxToolCalls()) {
            log.info("达到最大工具调用次数: {}, 终止处理",
                    dynamicContext.getTotalToolCallCount().get());
            dynamicContext.setStopReason("max_tool_calls");
            return router(requestParameter, dynamicContext);
        }

        // 4. 检查 assistant 消息是否包含终止指令
        String assistantContent = dynamicContext.getAssistantContent() != null
                ? dynamicContext.getAssistantContent().toString()
                : "";

        if (containsFinishCommand(assistantContent)) {
            log.info("AI 返回 finish 指令，终止处理");
            dynamicContext.setStopReason("finish");
            return router(requestParameter, dynamicContext);
        }

        // 5. 检查错误
        if (dynamicContext.getErrorMessage() != null) {
            log.info("发生错误: {}, 终止处理", dynamicContext.getErrorMessage());
            dynamicContext.setStopReason("error");
            return router(requestParameter, dynamicContext);
        }

        // 6. 无异常且工具/正文都已回流 → 本轮正常完成
        log.info("本轮 ADK 执行正常结束");
        dynamicContext.setStopReason("completed");
        return router(requestParameter, dynamicContext);
    }

    @Override
    public StrategyHandler<ChatRequestDTO, DefaultReActFactory.DynamicContext, ReActResultDTO> get(
            ChatRequestDTO requestParameter, DefaultReActFactory.DynamicContext dynamicContext) throws Exception {

        String stopReason = dynamicContext.getStopReason();
        if (stopReason == null) {
            // 没有终止原因 = 还没裁决完，继续下一步（正常流程不会走到这里）
            return aiCallNode;
        }

        switch (stopReason) {
            case "cancelled", "user_stop" -> dynamicContext.getResult().setUserStopped(true);
            case "idle_timeout" -> dynamicContext.getResult().setIdleTimeout(true);
            case "max_steps" -> dynamicContext.getResult().setMaxStepsReached(true);
            default -> {
                // completed / max_tool_calls / finish / error：不需要额外标记
            }
        }
        return userFeedbackNode;
    }

    // ═══════════════════════════════════════════════════════════════
    //  辅助方法
    // ═══════════════════════════════════════════════════════════════

    private boolean containsFinishCommand(String content) {
        if (content == null || content.isEmpty()) {
            return false;
        }
        String lowerContent = content.toLowerCase();
        return lowerContent.contains("<finish>")
                || lowerContent.contains("[finish]")
                || lowerContent.contains("action: finish");
    }
}

package com.xiaolin.cases.react.node;

import cn.bugstack.wrench.design.framework.tree.StrategyHandler;
import com.xiaolin.api.dto.ChatRequestDTO;
import com.xiaolin.api.dto.ReActResultDTO;
import com.xiaolin.cases.react.AbstractAgentReActSupport;
import com.xiaolin.cases.react.factory.DefaultReActFactory;
import com.xiaolin.domain.agent.service.ILongTermMemoryService;
import com.xiaolin.domain.agent.service.ITurnControlService;
import jakarta.annotation.Resource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/**
 * ReAct 工具执行节点
 *
 * <p>职责：
 * 1. 从上下文中获取 AI 返回的工具调用列表（由 AiCallNode 设置）
 * 2. 检查工具是否已被 ADK 自动执行（FunctionResponse 已存在）
 * 3. 整理自动执行的工具事件并记录补偿日志（ADK 负责真正执行，本节点不再补执行）
 * 4. 路由：{@link #canContinueLoop} 为真才有必要回环到 AiCallNode，否则交给 LoopDecisionNode 收口
 *
 * <p><b>当前是 ADK 自动执行模式</b>：一次 {@code runAsync} 已经把工具调用与结果都跑完，
 * 所以绝大多数轮次在这里直接收口（单步）；只有在「有调用没有结果」时才回环一步。
 *
 * @author xiaolin
 */
@Slf4j
@Component("reactToolCallNode")
public class ToolCallNode extends AbstractAgentReActSupport {

    /**
     * 回环边：工具处理完回到 AI 节点跑下一步。
     * @Lazy 防止循环依赖
     */
    @Lazy
    @Resource
    private AICallNode aiCallNode;

    /** 收口出口：不需要回环时统一交给 LoopDecisionNode 判定终止原因 */
    @Resource
    private LoopDecisionNode loopDecisionNode;

    @Resource
    private ILongTermMemoryService longTermMemoryService;

    @Resource
    private ITurnControlService turnControlService;

    @Override
    protected ReActResultDTO doApply(ChatRequestDTO requestParameter, DefaultReActFactory.DynamicContext dynamicContext) throws Exception {
        List<Map<String, Object>> toolCalls = dynamicContext.getCurrentToolCalls();
        List<Map<String, Object>> toolResults = dynamicContext.getCurrentToolResults();

        if (toolCalls == null || toolCalls.isEmpty()) {
            log.info("ReAct ToolCallNode - 无工具调用，跳过");
            return router(requestParameter, dynamicContext);
        }

        log.info("ReAct ToolCallNode - 处理 {} 个工具调用，已有 {} 个结果",
                toolCalls.size(), toolResults != null ? toolResults.size() : 0);

        boolean adkAutoExecuted = toolResults != null && !toolResults.isEmpty();
        if (adkAutoExecuted) {
            log.info("工具已被 ADK 自动执行，记录执行痕迹至MessageHistory和长期记忆");
            handleAdkToolResults(dynamicContext, toolCalls, toolResults);
        } else if (turnControlService.isCancelled(dynamicContext.getSessionId())) {
            log.info("本轮已取消，跳过记录执行痕迹 sessionId={}", dynamicContext.getSessionId());
        } else {
            log.info("工具结果尚未回流，ADK 执行: {}", toolCalls.stream()
                    .map(call -> String.valueOf(call.get("name"))).toList());
        }

        return router(requestParameter, dynamicContext);
    }

    @Override
    public StrategyHandler<ChatRequestDTO, DefaultReActFactory.DynamicContext, ReActResultDTO> get(
            ChatRequestDTO requestParameter,
            DefaultReActFactory.DynamicContext dynamicContext) throws Exception {
        if (!canContinueLoop(dynamicContext)) {
            log.info("工具观测节点处理完成，本轮不再回环，路由到 LoopDecisionNode 收口");
            return loopDecisionNode;
        }
        log.info("仍有未执行的工具调用，回环到 AiCallNode 续跑（第 {} 步）",
                dynamicContext.getStep() + 1);
        return aiCallNode;
    }

    /**
     * 回环判定：只有「确实还有活要干」时才回到 AI 节点跑下一步。
     *
     * <p><b>为什么默认不回环</b>：ADK 的 {@code runAsync} 内部本身就是完整的 ReAct 循环
     * （模型 → 工具 → 模型，上限 {@code maxLlmCalls}）。工具调用与结果在同一步里全部回流，
     * 助手正文也已经在同一步里产出。此时再回环一次，等于把同一件事重做一遍：
     *
     * <p>唯一值得回环的情况是 <b>有工具调用、却没有对应结果</b>
     * （ADK 触顶 {@code maxLlmCalls} 或工具执行中断），这时补一条续跑指令让模型换路子继续。
     *
     * <p>四道护栏，任一命中路由至 LoopDecisionNode：
     * <ol>
     *   <li>{@code stopReason} 已写（取消 / 失败 / 触顶）；</li>
     *   <li>轮次被取消（{@code isCancelled}，兜底 stopReason 尚未写入的瞬间）；</li>
     *   <li>步数到 {@code maxSteps}、工具总数到 {@code maxToolCalls}；</li>
     *   <li>本步工具数到 {@code maxToolCallsPerStep}（单步限流，防止一个模型回合狂刷工具）。</li>
     * </ol>
     */
    public boolean canContinueLoop(DefaultReActFactory.DynamicContext dynamicContext) {
        if (dynamicContext.getStopReason() != null) {
            return false;
        }
        if (turnControlService.isCancelled(dynamicContext.getSessionId())) {
            return false;
        }
        if (dynamicContext.getStep() >= dynamicContext.getMaxSteps()) {
            log.warn("达到最大步数 {}，不再回环", dynamicContext.getMaxSteps());
            return false;
        }
        if (dynamicContext.getTotalToolCallCount().get() >= dynamicContext.getMaxToolCalls()) {
            log.warn("工具调用总数达到上限 {}，不再回环", dynamicContext.getMaxToolCalls());
            return false;
        }
        int stepToolCalls = dynamicContext.getStepToolCallCount().get();
        if (dynamicContext.getMaxToolCallsPerStep() > 0
                && stepToolCalls >= dynamicContext.getMaxToolCallsPerStep()) {
            log.warn("本步工具调用 {} 次达到单步上限 {}，不再回环",
                    stepToolCalls, dynamicContext.getMaxToolCallsPerStep());
            return false;
        }
        return hasPendingToolCall(dynamicContext);
    }

    /** 是否存在「已调用但没拿到结果」的工具：这才是真正需要再跑一步的信号 */
    private boolean hasPendingToolCall(DefaultReActFactory.DynamicContext dynamicContext) {
        List<Map<String, Object>> toolCalls = dynamicContext.getCurrentToolCalls();
        List<Map<String, Object>> toolResults = dynamicContext.getCurrentToolResults();
        int callCount = toolCalls == null ? 0 : toolCalls.size();
        int resultCount = toolResults == null ? 0 : toolResults.size();
        return callCount > resultCount;
    }

    // ═══════════════════════════════════════════════════════════════
    //  ADK 自动执行模式
    // ═══════════════════════════════════════════════════════════════
    private void handleAdkToolResults(DefaultReActFactory.DynamicContext dynamicContext,
                                       List<Map<String, Object>> toolCalls,
                                       List<Map<String, Object>> toolResults) {
        // 收集这一步调用的工具结果，tool_id -> tool_result
        Map<String, Map<String, Object>> resultMap = new HashMap<>();
        for (Map<String, Object> result : toolResults) {
            String id = (String) result.get("id");
            if (id != null) {
                resultMap.put(id, result);
            }
        }

        // 按照这一步的tool_call_id去匹配该tool_call的tool_result
        for (Map<String, Object> toolCall : toolCalls) {
            String toolCallId = (String) toolCall.get("id");
            String toolName = (String) toolCall.get("name");

            Map<String, Object> matchedResult = resultMap.get(toolCallId);
            if (matchedResult != null) {
                String content = (String) matchedResult.get("content");
                log.info("ADK 工具结果记录完毕: id={}, name={}, result_length={}",
                        toolCallId, toolName, content != null ? content.length() : 0);

                // 将工具输出写入dynamicContextd的messageHistory
                dynamicContext.appendToolMessage(toolCallId, content);
                // 长期记忆提取：从工具输出中自动识别环境信息、软件版本、失败信号等，
                // 提取为 ENVIRONMENT_FACT / SOFTWARE_FACT / TROUBLESHOOTING_CASE 记忆，存入长期记忆。
                longTermMemoryService.recordToolObservation(
                        dynamicContext.getUserId(),
                        dynamicContext.getSessionId(),
                        toolName,
                        content,
                        !isFailureContent(content)
                );
            } else {
                log.warn("未找到工具结果记录: id={}, name={}", toolCallId, toolName);
            }
        }
        
        // 保留 toolCalls 供后续节点(UserFeedbackNode)输出
    }

    /**
     * 判断工具输出内容是否包含失败特征（error、failed、permission denied 等）。
     *
     * <p>用于长期记忆提取时判断 success 参数：状态为 success 但内容带失败信号时，
     * 仍会按 TROUBLESHOOTING_CASE 记录。
     */
    private boolean isFailureContent(String content) {
        if (content == null) {
            return false;
        }
        String normalized = content.toLowerCase();
        return normalized.contains("error")
                || normalized.contains("failed")
                || normalized.contains("not found")
                || normalized.contains("no such")
                || normalized.contains("permission denied")
                || normalized.contains("connection refused");
    }

}

package com.xiaolin.cases.react.node;

import cn.bugstack.wrench.design.framework.tree.StrategyHandler;
import com.google.adk.runner.Runner;
import com.google.genai.types.Content;
import com.google.genai.types.Part;
import com.xiaolin.api.dto.ChatRequestDTO;
import com.xiaolin.api.dto.ReActResultDTO;
import com.xiaolin.cases.react.AbstractAgentReActSupport;
import com.xiaolin.cases.react.factory.DefaultReActFactory;
import com.xiaolin.cases.react.model.entity.StreamOutcome;
import com.xiaolin.cases.react.utils.AdkEventStreamConsumer;
import com.xiaolin.cases.react.utils.AdkSessionRestorer;
import com.xiaolin.cases.react.utils.InterruptionSupport;
import com.xiaolin.cases.react.utils.TerminalSessionBinder;
import com.xiaolin.domain.agent.model.valobj.AiAgentRegisterVO;
import com.xiaolin.domain.agent.model.valobj.enums.IntentTypeEnumVO;
import com.xiaolin.domain.agent.model.valobj.intent.IntentResultVO;
import com.xiaolin.domain.agent.model.valobj.intent.TaskStateVO;
import com.xiaolin.domain.agent.service.IChatContextService;
import com.xiaolin.domain.agent.service.IIntentService;
import com.xiaolin.domain.agent.service.ILongTermMemoryService;
import com.xiaolin.domain.agent.service.IPromptService;
import com.xiaolin.domain.agent.service.ITurnControlService;
import com.xiaolin.domain.agent.service.armory.factory.DefaultArmoryFactory;
import com.xiaolin.domain.agent.service.intent.IntentService;
import jakarta.annotation.Resource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

/**
 * AI 调用节点（ReAct 循环核心）。
 *
 * <p>一次调用的步骤：
 * <pre>
 *   1. 取 Agent 注册信息与 ADK Runner
 *   2. 取最新用户消息（首步 = 请求参数；后续步不重发，见 STEP_CONTINUE_PROMPT）
 *   3. 意图识别（configure → classify → 存上下文）+ 任务态同步（仅首步）
 *   4. 重置本步缓冲 + 裁剪消息历史
 *   5. 终端绑定（校验存活，失效即解绑）        → TerminalSessionBinder
 *   6. 构建消息（首步：动态上下文/中断续跑/无终端约束；后续步：续跑指令）→ InterruptionSupport
 *   7. 用户消息落库 + 长期记忆提取（仅首步）
 *   8. 跑 ADK 事件流                            → AdkEventStreamConsumer
 *   9. 收尾：取消→修补历史 / 失败→错误态        → InterruptionSupport
 *  10. 意图反馈：工具结果判定是否重分类（reportFeedback）
 *  11. 步数统计 + 助手落库 + step_end
 *  12. 路由：已终止 → LoopDecisionNode 收口；
 *           有工具调用 → ToolCallNode（判定是否需要回环）；无 → LoopDecisionNode
 * </pre>
 *
 * <p><b>一步 ≠ 一次模型调用</b>：ADK 的 {@code runAsync} 内部自身就是完整 ReAct 循环
 * （模型 → 工具 → 模型，上限 {@code maxLlmCalls}），所以绝大多数轮次只有 1 步；
 * 节点级回环只在「有工具调用但没有结果」时补一步，并且受 maxSteps / maxToolCalls /
 * maxToolCallsPerStep / 取消信号四道护栏约束（见 {@code ToolCallNode#canContinueLoop}）。
 *
 * @author xiaolin
 */
@Slf4j
@Component("reactAiCallNode")
public class AICallNode extends AbstractAgentReActSupport {

    /** 低置信度阈值：低于它不信任分类结果，全交主模型 */
    private static final double LOW_CONFIDENCE = 0.5;

    /**
     * 续跑指令：第 2 步及以后发给模型的「用户消息」。
     *
     * <p><b>为什么不能重发原问题</b>：ADK 的会话存储会把每次传入的用户内容追加成一条 user 事件。
     * 回环时若再次传原问题，历史里就出现「同一个问题问了两遍」，模型据此重复作答、
     * 甚至重复执行有副作用的工具（日志实测：同一轮里 sshDiagnosisAgent 被调了 8 次）。
     * 这里只发一条续跑指令，工具结果本来就在 ADK 会话里，模型能直接接上。
     */
    private static final String STEP_CONTINUE_PROMPT =
            "[续跑] 上一步有工具调用未能返回结果。工具的历史结果已在会话上下文中，"
                    + "请据此继续完成当前任务：可以重新发起一次调用，或改用其它可行方式；"
                    + "若任务已经完成，请直接输出最终结论，不要再调用任何工具。";

    @Resource
    private ToolCallNode toolCallNode;

    @Resource
    private LoopDecisionNode loopDecisionNode;

    @Resource
    private DefaultArmoryFactory defaultArmoryFactory;

    @Resource
    private IPromptService promptService;

    @Resource
    private IChatContextService chatContextService;

    @Resource
    private ILongTermMemoryService longTermMemoryService;

    @Resource
    private IIntentService intentService;

    @Resource
    private TerminalSessionBinder terminalSessionBinder;

    @Resource
    private AdkEventStreamConsumer adkEventStreamConsumer;

    @Resource
    private InterruptionSupport interruptionSupport;

    @Resource
    private AdkSessionRestorer adkSessionRestorer;

    @Resource
    private ITurnControlService turnControlService;

    @Override
    protected ReActResultDTO doApply(ChatRequestDTO requestParameter, DefaultReActFactory.DynamicContext dynamicContext) throws Exception {
        log.info("ReAct AiCallNode - 开始 AI 调用，第 {} 步", dynamicContext.getStep() + 1);

        /*
         * 0. 准备阶段就被取消（用户点了停止 / 关了会话标签）：
         * 直接写终止原因交给 LoopDecisionNode 收口，保证 done 事件照常发出。
         */
        if (turnControlService.isCancelled(dynamicContext.getSessionId())) {
            log.info("[cancel] 本轮在准备阶段已取消，跳过意图识别与模型调用 sessionId={}",
                    dynamicContext.getSessionId());
            dynamicContext.setStopReason("cancelled");
            dynamicContext.getResult().setUserStopped(true);
            return router(requestParameter, dynamicContext);
        }

        // 1. 获取 Agent 注册信息和 ADK Runner
        AiAgentRegisterVO aiAgentRegisterVO = defaultArmoryFactory.getAiAgentRegisterVO(dynamicContext.getAgentId());
        if (aiAgentRegisterVO == null) {
            throw new RuntimeException("Agent not found: " + dynamicContext.getAgentId());
        }
        Runner runner = aiAgentRegisterVO.getRunner();

        // 2. 获取最新用户消息：首步用请求参数，后续步只做日志/兜底（不再发给模型，见 STEP_CONTINUE_PROMPT）
        boolean firstStep = dynamicContext.getStep() == 0;
        String lastUserMessage = getLastUserMessage(requestParameter, dynamicContext);

        /*
         * 2.1 ADK 会话自愈：adk会话只存在内存里，服务重启后前端手里的旧 sessionId 会撞「Session not found」。
         * 这里先确认会话在不在，不在就按原 id 重建并回放数据库历史，让旧会话能接着聊。
         */
        adkSessionRestorer.ensure(
                runner.sessionService(),
                aiAgentRegisterVO.getAppName(),
                dynamicContext.getUserId(),
                dynamicContext.getSessionId(),
                dynamicContext.getAgentId(),
                dynamicContext.getMessageHistory(),
                lastUserMessage);

        // 3. 意图识别 + 任务态同步：只在首步做一次,防止重复消耗token并导致意图飘逸。
        IntentResultVO intentResult = firstStep
                ? classifyAndSyncIntent(aiAgentRegisterVO, dynamicContext, lastUserMessage)
                : dynamicContext.getCurrentIntentResult();

        // 4. 重置本轮缓冲；裁剪消息历史（优先级 + 滑动窗口混合策略，8000 token 预算）
        dynamicContext.resetStepBuffers();
        dynamicContext.resetStepToolCalls();
        List<Map<String, Object>> trimmedHistory = chatContextService.trimHistory(dynamicContext.getMessageHistory(), 8000);
        dynamicContext.setMessageHistory(new ArrayList<>(trimmedHistory));

        // 5. 绑定终端会话（失效即解绑，缺省回退缓存；null = 本轮没有可用终端）
        String terminalSessionId = terminalSessionBinder.rebindAlive(dynamicContext);

        // 6. 构建富化消息：首步 = 动态上下文 + 中断续跑；后续step = 续跑指令（绝不重发原问题）
        String enrichedMessage;
        if (firstStep) {
            enrichedMessage = buildEnrichedMessage(lastUserMessage, dynamicContext);
            enrichedMessage = interruptionSupport.apply(
                    dynamicContext.getSessionId(), enrichedMessage, lastUserMessage, intentResult);
        } else {
            enrichedMessage = STEP_CONTINUE_PROMPT;
        }
        /*
         * 没有终端会话时，直接告诉模型「别调工具」：
         * 否则子智能体会反复换命令重试（executeCommand 每次都失败），整轮对话被拖死。
         */
        if (StringUtils.isBlank(terminalSessionId)) {
            enrichedMessage = "[环境约束] 当前没有已连接的 SSH 终端会话，任何命令都无法执行。"
                    + "禁止调用 sshDiagnosisAgent / sshChangeAgent / planAndDispatchSubAgents 等任何操作终端工具，"
                    + "请直接用文字回答，并提示用户先连接服务器终端。\n\n" + enrichedMessage;
        }
        log.debug("第 {} 步注入上下文后消息长度: {} -> {}", dynamicContext.getStep() + 1,
                lastUserMessage.length(), enrichedMessage.length());

        // 7. 用户消息落库 + 长期记忆提取（仅首步落库 user 消息，避免回环里重复写入）
        longTermMemoryService.saveUserMessage(
                dynamicContext.getUserId(),
                dynamicContext.getSessionId(),
                lastUserMessage,
                dynamicContext.getCurrentIntent(),
                firstStep
        );

        /*
         * 8. 构建 ADK 用户消息。
         *
         * <p>这里<b>不</b>清空 stopReason / errorMessage：终止原因一旦由 LoopDecisionNode 写下，
         * 整轮就应该收口；在步内清空会让「取消」「达到上限」在下一步被抹掉，回环永远停不下来
         * （历史事故：取消后又被重新拉回 AICallNode，done 事件一直发不出来）。
         */
        Content userContent = Content.builder()
                .role("user")
                .parts(Part.builder().text(enrichedMessage).build())
                .build();

        // 9. ADK 事件流
        log.info("调用 ADK Runner，第 {} 步，实际发送内容: {}", dynamicContext.getStep() + 1,
                enrichedMessage.length() > 200 ? enrichedMessage.substring(0, 200) + "..." : enrichedMessage);
        StreamOutcome outcome = adkEventStreamConsumer.consume(runner, userContent, dynamicContext);

        // 10. 收尾：取消 → 停止语义 + 修补历史；失败 → 错误态
        if (outcome.cancelled()) {
            dynamicContext.setStopReason("cancelled");
            dynamicContext.getResult().setUserStopped(true);
            // 把「半截」的轮次补成合法历史，用户下一句「继续」才不会 400
            interruptionSupport.repair(runner, dynamicContext, outcome.pendingToolCalls());
        } else if (outcome.failed()) {
            dynamicContext.setErrorMessage(outcome.errorMessage());
            dynamicContext.setStopReason("error");
            /*
             * 必须把原因打出来：事件流失败时消费器只记事件数，
             * 以前这里也不再打日志，最终只剩「0 个事件 / 没有有效回复」，排查全靠猜。
             */
            log.error("ReAct AiCallNode - 本轮执行失败 sessionId={} 事件数={} 原因:{}",
                    dynamicContext.getSessionId(), outcome.eventCount(), outcome.errorMessage());
        }

        /*
         * 11. 意图反馈回路：本轮观测到的工具结果逐条判定,functionResponse + stateDelta 两路来源，
         * 出现「找不到 / 不存在 / 权限拒绝」信号，说明意图选错，交给 reportFeedback 用候选意图递补
         */
        if (!outcome.cancelled() && !outcome.failed()) {
            for (String toolResult : outcome.toolResults()) {
                handleIntentFeedback(dynamicContext, toolResult);
            }
        }

        // 12. 步数统计 + 助手落库 + step_end（shouldContinue 与 ToolCallNode 用同一套回环判定）
        dynamicContext.incrementStep();
        dynamicContext.getResult().setTotalSteps(dynamicContext.getStep());
        log.info("ReAct AiCallNode - 第 {} 步完成，本轮工具调用 {} 次，文本长度 {}",
                dynamicContext.getStep(), dynamicContext.getStepToolCallCount().get(), outcome.stepText().length());

        if (!outcome.stepText().isEmpty()) {
            longTermMemoryService.saveAssistantMessage(
                    dynamicContext.getUserId(),
                    dynamicContext.getSessionId(),
                    outcome.stepText()
            );
        }
        sendStepEndEvent(
                dynamicContext.getEmitter(),
                dynamicContext.getStep(),
                dynamicContext.getMaxSteps(),
                toolCallNode.canContinueLoop(dynamicContext),
                dynamicContext.getTotalToolCallCount().get()
        );

        return router(requestParameter, dynamicContext);
    }

    /**
     * 路由：终止优先。
     *
     * <p>只要 {@code stopReason} 已写（取消 / 失败 / 触顶），就不再进工具节点、也不回环，
     * 直接交给 {@link LoopDecisionNode} 收口，保证 {@code done} 事件一定会发出。
     */
    @Override
    public StrategyHandler<ChatRequestDTO, DefaultReActFactory.DynamicContext, ReActResultDTO> get(
            ChatRequestDTO requestParameter, DefaultReActFactory.DynamicContext dynamicContext) throws Exception {

        if (dynamicContext.getStopReason() != null) {
            log.info("本轮已终止（{}），跳过工具与回环，路由到 LoopDecisionNode 收口",
                    dynamicContext.getStopReason());
            return loopDecisionNode;
        }

        List<Map<String, Object>> toolCalls = dynamicContext.getCurrentToolCalls();

        if (toolCalls != null && !toolCalls.isEmpty()) {
            log.info("本轮发现工具调用，路由到 ToolCallNode 处理结果事件");
            return toolCallNode;
        }

        log.info("本轮无工具调用，路由到 LoopDecisionNode");
        return loopDecisionNode;
    }

    // ═══════════════════════════════════════════════════════════════
    //  意图识别与任务态
    // ═══════════════════════════════════════════════════════════════

    /**
     * 识别用户意图并同步任务态。
     *
     * <p>复用智能体自己的模型配置（不单独配意图识别模型）：
     * configure 注入 API → classify 识别 → 存入上下文 → 同步任务态 → 不确定时全交主模型。
     */
    private IntentResultVO classifyAndSyncIntent(AiAgentRegisterVO register,
                                                  DefaultReActFactory.DynamicContext dynamicContext,
                                                  String lastUserMessage) {
        if (register.getLlmApi() != null) {
            intentService.configure(register.getLlmApi(), register.getChatModelName());
        }
        IntentResultVO intentResult = intentService.classify(
                dynamicContext.getSessionId(), dynamicContext.getUserId(), lastUserMessage);
        log.info("识别到用户意图: {}, 置信度: {}, 候选: {}, 重分类: {}",
                intentResult.getIntent().getLabel(),
                intentResult.getConfidence(),
                intentResult.getCandidateIntents(),
                intentResult.isReclassified());

        dynamicContext.setCurrentIntent(intentResult.getIntent().name());
        dynamicContext.setCurrentIntentResult(intentResult);
        syncTaskStateAfterClassification(dynamicContext, lastUserMessage, intentResult);

        if (intentResult.getIntent() == IntentTypeEnumVO.COMPOUND) {
            log.info("复合意图，候选 {} —— 交由主模型拆解", intentResult.getCandidateIntents());
        } else if (intentResult.getIntent() == IntentTypeEnumVO.UNKNOWN
                || intentResult.getConfidence() < LOW_CONFIDENCE) {
            log.info("意图不确定 ({}，conf={}) —— 全交主模型决策",
                    intentResult.getIntent(), intentResult.getConfidence());
        }
        return intentResult;
    }

    /**
     * 反馈回路：根据工具执行结果判定当前意图是否需要重分类。
     *
     * <p>触发源是事件流 stateDelta 里检出的子智能体产出：
     * <pre>
     *   stateDelta 检出工具结果(result)
     *     ├─ 无本轮意图结果 → 直接返回
     *     ├─ 判定 success（非空 && 不像意图走偏）
     *     └─ intentService.reportFeedback(...)
     *          ├─ 返回 null  → 维持原意图（高置信度 / 已重分类 / 非失败 都在这里被挡回）
     *          └─ 返回新结果 → 更新 currentIntent / currentIntentResult
     * </pre>
     * 案例：意图 CONFIGURE，工具结果 "No such file" → success=false →
     * reportFeedback 用候选 MONITOR 递补 → 后续 Prompt 注入 [用户意图] 监控查看。
     */
    private void handleIntentFeedback(DefaultReActFactory.DynamicContext dynamicContext, String toolResult) {
        IntentResultVO lastIntent = dynamicContext.getCurrentIntentResult();
        if (lastIntent == null) {
            return;
        }
        // 复用 IntentService 的失败特征判定，保持两处逻辑一致
        boolean success = toolResult != null && !toolResult.isBlank()
                && !IntentService.looksLikeIntentMismatch(toolResult);

        IntentResultVO reclassified = intentService.reportFeedback(
                dynamicContext.getSessionId(), lastIntent, success, toolResult);
        if (reclassified != null) {
            log.info("反馈回路触发重分类: {} -> {} (conf={})",
                    lastIntent.getIntent(), reclassified.getIntent(), reclassified.getConfidence());
            dynamicContext.setCurrentIntent(reclassified.getIntent().name());
            dynamicContext.setCurrentIntentResult(reclassified);
        } else {
            log.debug("意图反馈：无需重分类（success={}, intent={}）", success, lastIntent.getIntent());
        }

        updateTaskStateAfterFeedback(dynamicContext, success, reclassified);
    }

    /**
     * 分类后同步任务态：处理 CONTINUE 续接、非业务意图跳过、新任务创建/覆盖。
     *
     * <ul>
     *   <li>CONTINUE：如有进行中任务态则校准步骤索引、清除失败标记，并回写 currentIntent 为根意图</li>
     *   <li>UNKNOWN/CHAT：不维护任务态，直接返回</li>
     *   <li>其他业务意图：无任务态/已完成/意图变更 → 创建新 TaskStateVO；否则复用并刷新</li>
     * </ul>
     */
    private void syncTaskStateAfterClassification(DefaultReActFactory.DynamicContext dynamicContext,
                                                   String lastUserMessage,
                                                   IntentResultVO intentResult) {
        if (intentResult == null) {
            return;
        }
        String sessionId = dynamicContext.getSessionId();
        IntentTypeEnumVO intent = intentResult.getIntent();
        TaskStateVO taskState = intentService.getTaskState(sessionId);

        if (intent == IntentTypeEnumVO.CONTINUE) {
            if (taskState != null && !taskState.isCompleted()) {
                // 任务未开始，设步数为0
                if (taskState.getCurrentStepIndex() < 0) {
                    taskState.setCurrentStepIndex(0);
                }
                taskState.setLastFeedbackFailed(false);
                intentService.updateTaskState(sessionId, taskState);
                if (taskState.getRootIntent() != null) {
                    // 动态上下文设置当前意图为任务根意图
                    dynamicContext.setCurrentIntent(taskState.getRootIntent().name());
                }
            }
            return;
        }

        // 未知/闲聊直接返回，不做任务态处理
        if (intent == IntentTypeEnumVO.UNKNOWN || intent == IntentTypeEnumVO.CHAT) {
            return;
        }

        // 判断是否为新任务，如是则替换
        boolean shouldReplace = taskState == null
                || taskState.isCompleted()
                || taskState.getRootIntent() != intent; //任务根意图和当前识别意图不一致，判断为新任务，此处已过滤“继续”

        if (shouldReplace) {
            List<String> steps = new ArrayList<>();
            steps.add(lastUserMessage);
            // 设置新任务态
            taskState = TaskStateVO.builder()
                    .taskDescription(lastUserMessage)
                    .rootIntent(intent)
                    .steps(steps)
                    .currentStepIndex(0)
                    .completed(false)
                    .lastFeedbackFailed(false)
                    .build();
        } else {
            // 任务态属性补写兜底
            if (taskState.getTaskDescription() == null || taskState.getTaskDescription().isBlank()) {
                taskState.setTaskDescription(lastUserMessage);
            }
            if (taskState.getSteps() == null || taskState.getSteps().isEmpty()) {
                taskState.setSteps(new ArrayList<>(List.of(lastUserMessage)));
            }
            if (taskState.getCurrentStepIndex() < 0) {
                taskState.setCurrentStepIndex(0);
            }
            taskState.setCompleted(false);
            taskState.setLastFeedbackFailed(false);
        }

        intentService.updateTaskState(sessionId, taskState);
    }

    /**
     * 反馈后更新任务态：成功推进步骤索引，失败标记 lastFeedbackFailed，
     * 重分类时替换 rootIntent。
     */
    private void updateTaskStateAfterFeedback(DefaultReActFactory.DynamicContext dynamicContext,
                                               boolean success,
                                               IntentResultVO reclassified) {
        TaskStateVO taskState = intentService.getTaskState(dynamicContext.getSessionId());
        if (taskState == null) {
            return;
        }

        // 重分类为新任务，更新任务态
        if (reclassified != null
                && reclassified.getIntent() != null
                && reclassified.getIntent() != IntentTypeEnumVO.UNKNOWN
                && reclassified.getIntent() != IntentTypeEnumVO.CONTINUE
                && reclassified.getIntent() != IntentTypeEnumVO.CHAT) {
            taskState.setRootIntent(reclassified.getIntent());
        }

        taskState.setLastFeedbackFailed(!success);

        // 任务态更新
        if (success) {
            if (taskState.getSteps() == null || taskState.getSteps().isEmpty()) {
                taskState.setSteps(new ArrayList<>(List.of(taskState.getTaskDescription())));
            }
            if (taskState.getCurrentStepIndex() < 0) {
                taskState.setCurrentStepIndex(0);
            }
            if (taskState.getCurrentStepIndex() >= taskState.getSteps().size() - 1) {
                taskState.setCompleted(true);
            } else {
                taskState.setCurrentStepIndex(taskState.getCurrentStepIndex() + 1);
            }
        }

        intentService.updateTaskState(dynamicContext.getSessionId(), taskState);
    }

    // ═══════════════════════════════════════════════════════════════
    //  消息准备
    // ═══════════════════════════════════════════════════════════════

    /**
     * 获取最新的一条用户消息：首轮用请求参数，后续轮次从历史记录倒序找。
     */
    private String getLastUserMessage(ChatRequestDTO requestParameter, DefaultReActFactory.DynamicContext dynamicContext) {
        if (dynamicContext.getStep() == 0) {
            return requestParameter.getMessage();
        }
        List<Map<String, Object>> history = dynamicContext.getMessageHistory();
        for (int i = history.size() - 1; i >= 0; i--) {
            Map<String, Object> msg = history.get(i);
            if ("user".equals(msg.get("role"))) {
                return (String) msg.get("content");
            }
        }
        return requestParameter.getMessage();
    }

    /**
     * 构建注入了动态上下文的用户消息。
     */
    private String buildEnrichedMessage(String userMessage, DefaultReActFactory.DynamicContext dynamicContext) {
        // 记录用户消息里程碑
        promptService.detectAndRecordMilestone(dynamicContext.getSessionId(), "user", userMessage);
        // 委托 PromptService 完成环境采集、里程碑获取、前缀构建；意图标签
        return promptService.buildEnrichedMessage(
                userMessage,
                dynamicContext.getSessionId(),
                dynamicContext.getUserId(),
                dynamicContext.getTerminalSessionId(),
                dynamicContext.getRecentCommands(),
                dynamicContext.getMessageHistory(),
                dynamicContext.getCurrentIntent()
        );
    }
}

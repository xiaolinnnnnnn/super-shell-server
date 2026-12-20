package com.xiaolin.cases.react.utils;

import com.google.adk.events.Event;
import com.google.adk.runner.Runner;
import com.google.adk.sessions.Session;
import com.google.genai.types.Content;
import com.google.genai.types.FunctionResponse;
import com.google.genai.types.Part;
import com.xiaolin.cases.react.factory.DefaultReActFactory;
import com.xiaolin.domain.agent.model.valobj.AiAgentRegisterVO;
import com.xiaolin.domain.agent.model.valobj.enums.IntentTypeEnumVO;
import com.xiaolin.domain.agent.model.valobj.intent.IntentResultVO;
import com.xiaolin.domain.agent.service.ITurnControlService;
import com.xiaolin.domain.agent.service.armory.factory.DefaultArmoryFactory;
import jakarta.annotation.Resource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

/**
 * 被中止轮次的中断支撑——覆盖「中断」这件事的生命周期两端。
 *
 * <p>历史为什么必须回滚：模型下一轮的请求由 ADK 按会话事件拼装，如果历史停在一个
 * 没有响应的 {@code function_call} 上，OpenAI 兼容协议会直接 400
 * （"tool_calls must be followed by tool messages"）。回滚把这一轮整段删掉
 * （历史回到用户提问那一刻）是确定能用的方案；合成 function_response 只是兜底——
 * ADK 把它转成 OpenAI 消息时不一定被当作 tool 消息，下一轮仍可能 400。
 */
@Slf4j
@Component
public class InterruptionSupport {

    /** 「可以继续」标记的有效期：超过这个时间的「继续」按新任务处理 */
    private static final long INTERRUPTION_TTL_MILLIS = 30 * 60 * 1000L;

    /**
     * 「继续」语句里的**填充词**：把它们从用户输入里剥掉后，剩下的内容才是「真正要干什么」。
     *
     * <pre>
     *   继续上一次未完成的任务 → 剥完是空   → 是在说继续   ✅
     *   继续之前先把端口改一下 → 剥完还剩 8 字 → 是新动作    ✅
     * </pre>
     */
    private static final List<String> CONTINUE_FILLERS = List.of(
            // 继续类动词
            "继续", "接着来", "接着说", "接着", "继续吧", "继续执行", "往下", "然后呢",
            "go on", "keep going", "continue",
            // 指代「被中断的那件事」的词
            "上一次", "上次", "刚才", "刚刚", "之前", "上面", "上一个", "原来的", "原来",
            "原本", "那个", "那步", "这步", "未完成", "没完成", "中断的", "中断", "被中止",
            "任务", "步骤",
            // 语气词（不参与语义）
            "一下", "的", "吧", "呢", "啊");

    /** 去掉填充词与标点后，剩余内容不超过这个长度就当作「纯继续指令」 */
    private static final int CONTINUE_RESIDUE_LIMIT = 4;

    /** 标点 / 空白：参与「还剩多少字」的计算只会添噪音，统一剔掉 */
    private static final Pattern NOISE_PATTERN = Pattern.compile(
            "[\\p{Punct}\\s，。！？、；：\"'‘’“”（）【】《》…—]+");

    @Resource
    private ITurnControlService turnControlService;

    @Resource
    private DefaultArmoryFactory defaultArmoryFactory;

    // ═══════════════════════════════════════════════════════════════
    //  下一轮开始：续跑上下文注入
    // ═══════════════════════════════════════════════════════════════

    /**
     * 按需注入「继续被中止任务」的上下文。
     *
     * @param sessionId       会话 ID
     * @param enrichedMessage 已完成环境富化的用户消息
     * @param lastUserMessage 原始用户消息（判「继续」用）
     * @param intentResult    本轮意图识别结果（可为 null）
     * @return 注入上下文后的消息；不需要注入时原样返回
     */
    public String apply(String sessionId,
                        String enrichedMessage,
                        String lastUserMessage,
                        IntentResultVO intentResult) {
        /*
         * 本轮的「用户消息」如果是被取消的那一轮留下的（取消发生在本轮准备阶段），
         * 千万不能在这里把中断标记清掉：用户紧接着说的「继续」会拿不到上下文，
         * 表现就是「点了继续，模型却从零开始 / 完全不知道刚才在干什么」。
         */
        if (turnControlService.isCancelled(sessionId)) {
            return enrichedMessage;
        }
        if (!turnControlService.hasInterruption(sessionId, INTERRUPTION_TTL_MILLIS)) {
            return enrichedMessage;
        }
        if (!wantsContinue(intentResult, lastUserMessage)) {
            // 换了话题：旧的中断标记不该一直挂着，否则很久以后一句「继续」会莫名其妙接回旧任务
            turnControlService.clearInterruption(sessionId);
            return enrichedMessage;
        }
        log.info("[cancel] continue-injected sessionId={} (用户要求继续被中止的任务)", sessionId);
        String step = turnControlService.interruptionStep(sessionId);
        turnControlService.clearInterruption(sessionId);
        return "[上下文] 上一轮任务在你执行到一半时被用户中止了"
                + (step.isBlank() ? "" : "（停在：" + step + "）")
                + "，中止前的输出不完整。"
                + "用户现在要求继续，请从中断处接着完成剩余步骤；已完成的步骤不要重复，"
                + "如需重新执行被取消的操作，先说明为什么要重跑。\n\n" + enrichedMessage;
    }

    /**
     * 用户是否在表达「继续被中断的那件事」。
     *
     * <p>两道判定，命中任一即可：
     * <ol>
     *   <li>意图识别已给出 CONTINUE（模型判过语义，最可信）；</li>
     *   <li>本地兜底：剥掉继续类动词与指代词后，几乎没有别的内容 ——
     *       「继续」「接着来」「继续上一次未完成的任务」都算，
     *       「继续之前先把端口改一下」不算（剩下的是明确的新动作）。</li>
     * </ol>
     *
     * <p>以前只有第 2 条的**整句正则**：`继续上一次未完成的任务` 因为带了宾语而匹配不上，
     * 会被当成「换话题」直接清掉中断标记 —— 用户明明在说继续，模型却从零开始。
     *
     * @param intentResult    意图识别结果（可为 null）
     * @param lastUserMessage 原始用户消息
     */
    public static boolean wantsContinue(IntentResultVO intentResult, String lastUserMessage) {
        if (intentResult != null && intentResult.getIntent() == IntentTypeEnumVO.CONTINUE) {
            return true;
        }
        String text = StringUtils.defaultString(lastUserMessage).toLowerCase();
        if (text.isBlank()) {
            return false;
        }
        for (String filler : CONTINUE_FILLERS) {
            text = text.replace(filler, "");
        }
        String residue = NOISE_PATTERN.matcher(text).replaceAll("");
        return residue.length() <= CONTINUE_RESIDUE_LIMIT;
    }

    // ═══════════════════════════════════════════════════════════════
    //  取消发生时：记录中断位置 + 修补历史
    // ═══════════════════════════════════════════════════════════════

    /**
     * 修补被中止的轮次：先记下停在哪一步，再回滚半截历史。
     *
     * @param pendingToolCalls 只发了调用、没拿到结果的工具（callId → toolName），
     *                         用来告诉下一轮「上次停在哪些工具上」
     */
    public void repair(Runner runner,
                       DefaultReActFactory.DynamicContext dynamicContext,
                       Map<String, String> pendingToolCalls) {
        String sessionId = dynamicContext.getSessionId();
        String userId = dynamicContext.getUserId();
        String appName = appNameOf(dynamicContext);

        if (!pendingToolCalls.isEmpty()) {
            String step = String.join("、", pendingToolCalls.values());
            turnControlService.recordInterruptionStep(sessionId, step);
            log.info("[cancel] 中止时的执行步骤 sessionId={} step={}", sessionId, step);
        }

        /*
         * 首选回滚（历史回到提问那一刻）
         * 这里只按返回值分流：>= 0 表示回滚已生效（0 = 历史本来就干净），
         * 负数表示回滚执行失败。
         */
        int removed = turnControlService.rollbackToLastUserMessage(appName, userId, sessionId);
        if (removed >= 0) {
            return;
        }

        // 回滚不可用才退而求其次：给每个未完成的调用补一条 cancelled 响应
        if (!pendingToolCalls.isEmpty()) {
            appendCancelledResponses(runner, dynamicContext, appName, pendingToolCalls);
        }
    }

    /** 给「只发了调用、没拿到结果」的工具补一条 cancelled 的 function_response */
    private void appendCancelledResponses(Runner runner,
                                          DefaultReActFactory.DynamicContext dynamicContext,
                                          String appName,
                                          Map<String, String> pending) {
        String sessionId = dynamicContext.getSessionId();
        String userId = dynamicContext.getUserId();
        try {
            Session session = runner.sessionService()
                    .getSession(appName, userId, sessionId, Optional.empty())
                    .blockingGet();
            if (session == null) {
                return;
            }
            for (Map.Entry<String, String> entry : pending.entrySet()) {
                String callId = entry.getKey();
                String toolName = entry.getValue();
                Map<String, Object> payload = new HashMap<>();
                payload.put("success", false);
                payload.put("cancelled", true);
                payload.put("output", "【已取消】用户中止了本轮任务，该工具没有执行完成。");

                FunctionResponse response = FunctionResponse.builder()
                        .id(callId)
                        .name(toolName)
                        .response(payload)
                        .build();
                Content content = Content.builder()
                        // Gemini 协议里 function response 的 role 就是 user
                        .role("user")
                        .parts(List.of(Part.builder().functionResponse(response).build()))
                        .build();
                Event repair = Event.builder()
                        .id(UUID.randomUUID().toString())
                        .invocationId("cancel-" + UUID.randomUUID())
                        .author(dynamicContext.getSourceAgentId())
                        .content(content)
                        .build();
                // 返回 Single<Event>（有些版本是 Completable）：用 blockingGet 兼容两者
                runner.sessionService().appendEvent(session, repair).blockingGet();
                log.info("[cancel] 已补齐未完成的工具调用 callId={} tool={}", callId, toolName);
            }
        } catch (Exception e) {
            // 补历史失败不影响取消语义，只是下一轮可能带一条孤立工具调用
            log.warn("[cancel] 修补会话历史失败 sessionId={} error={}", sessionId, e.getMessage());
        }
    }

    /** 取当前 Agent 的 appName（ADK 会话按 appName 分区） */
    private String appNameOf(DefaultReActFactory.DynamicContext dynamicContext) {
        AiAgentRegisterVO register = defaultArmoryFactory.getAiAgentRegisterVO(dynamicContext.getAgentId());
        return register == null ? null : register.getAppName();
    }
}

package com.xiaolin.test.cases.react;

import com.xiaolin.cases.react.factory.DefaultReActFactory;
import com.xiaolin.cases.react.utils.InterruptionSupport;
import com.xiaolin.domain.agent.model.valobj.AiAgentRegisterVO;
import com.xiaolin.domain.agent.model.valobj.intent.IntentResultVO;
import com.xiaolin.domain.agent.model.valobj.enums.IntentTypeEnumVO;
import com.xiaolin.domain.agent.service.ITurnControlService;
import com.xiaolin.domain.agent.service.armory.factory.DefaultArmoryFactory;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 中断支撑（{@link InterruptionSupport}）的白盒单测——覆盖生命周期两端。
 *
 * <p>「下一轮开始」（apply）：
 * <ol>
 *   <li>本轮已取消 → 不清标记、不注入（否则用户接下来的「继续」会拿不到上下文）；</li>
 *   <li>有中断标记 + 用户说「继续」→ 注入续跑前缀并清标记（只生效一次）；</li>
 *   <li>有中断标记 + 用户换话题 → 只清标记，不干扰新任务。</li>
 * </ol>
 * <p>「取消发生时」（repair）：记录停在哪个步骤，并交给轮次域回滚历史。
 */
public class InterruptionSupportTest {

    private static final String SESSION_ID = "session-interruption";
    private static final String USER_ID = "user-001";
    private static final String AGENT_ID = "100000";
    private static final String APP_NAME = "super_shell-app";
    private static final String MESSAGE = "先看看 nginx 配置";

    private InterruptionSupport interruptionSupport;
    private ITurnControlService turnControlService;
    private DefaultArmoryFactory defaultArmoryFactory;

    @Before
    public void setUp() throws Exception {
        interruptionSupport = new InterruptionSupport();
        turnControlService = mock(ITurnControlService.class);
        defaultArmoryFactory = mock(DefaultArmoryFactory.class);
        setField(interruptionSupport, "turnControlService", turnControlService);
        setField(interruptionSupport, "defaultArmoryFactory", defaultArmoryFactory);
    }

    // ═══════════════════════════════════════════════════════════════
    //  下一轮开始：apply
    // ═══════════════════════════════════════════════════════════════

    @Test
    public void shouldNotInjectNorClearWhenCurrentTurnAlreadyCancelled() {
        when(turnControlService.isCancelled(SESSION_ID)).thenReturn(true);
        when(turnControlService.hasInterruption(eq(SESSION_ID), anyLong())).thenReturn(true);

        String result = interruptionSupport.apply(SESSION_ID, MESSAGE, "继续", null);

        assertEquals("本轮已取消时消息不得被改写", MESSAGE, result);
        verify(turnControlService, never()).clearInterruption(SESSION_ID);
    }

    @Test
    public void shouldKeepMessageWhenNoInterruptionMark() {
        when(turnControlService.isCancelled(SESSION_ID)).thenReturn(false);
        when(turnControlService.hasInterruption(eq(SESSION_ID), anyLong())).thenReturn(false);

        String result = interruptionSupport.apply(SESSION_ID, MESSAGE, "继续", null);

        assertEquals("没有中断标记时不注入上下文", MESSAGE, result);
    }

    @Test
    public void shouldInjectContinueContextAndClearMark() {
        when(turnControlService.isCancelled(SESSION_ID)).thenReturn(false);
        when(turnControlService.hasInterruption(eq(SESSION_ID), anyLong())).thenReturn(true);
        when(turnControlService.interruptionStep(SESSION_ID)).thenReturn("executeCommand");

        String result = interruptionSupport.apply(SESSION_ID, MESSAGE, "继续", null);

        assertTrue("应注入续跑上下文", result.startsWith("[上下文] 上一轮任务"));
        assertTrue("应带上中断时的步骤", result.contains("停在：executeCommand"));
        assertTrue("原始消息应保留在尾部", result.endsWith(MESSAGE));
        verify(turnControlService).clearInterruption(SESSION_ID);
    }

    @Test
    public void shouldOnlyClearMarkWhenUserSwitchesTopic() {
        when(turnControlService.isCancelled(SESSION_ID)).thenReturn(false);
        when(turnControlService.hasInterruption(eq(SESSION_ID), anyLong())).thenReturn(true);

        String result = interruptionSupport.apply(SESSION_ID, MESSAGE, "查一下磁盘占用", null);

        assertEquals("换话题时不注入上下文", MESSAGE, result);
        verify(turnControlService).clearInterruption(SESSION_ID);
    }

    @Test
    public void shouldTrustIntentContinueEvenIfTextDoesNotMatchPattern() {
        when(turnControlService.isCancelled(SESSION_ID)).thenReturn(false);
        when(turnControlService.hasInterruption(eq(SESSION_ID), anyLong())).thenReturn(true);
        when(turnControlService.interruptionStep(SESSION_ID)).thenReturn("");

        IntentResultVO intentResult = IntentResultVO.builder()
                .intent(IntentTypeEnumVO.CONTINUE)
                .confidence(0.9)
                .build();

        String result = interruptionSupport.apply(SESSION_ID, MESSAGE, "好，你接着弄", intentResult);

        assertTrue("意图识别为 CONTINUE 时即使文本不命中正则也要注入", result.startsWith("[上下文] 上一轮任务"));
    }

    @Test
    public void shouldMatchCommonContinuePhrases() {
        assertTrue(InterruptionSupport.wantsContinue(null, "继续"));
        assertTrue(InterruptionSupport.wantsContinue(null, " 接着来。"));
        assertTrue(InterruptionSupport.wantsContinue(null, "continue"));
        assertTrue(InterruptionSupport.wantsContinue(null, "Go on!"));
        assertFalse(InterruptionSupport.wantsContinue(null, "继续之前先把端口改一下"));
        assertFalse(InterruptionSupport.wantsContinue(null, ""));
    }

    /**
     * 带宾语的「继续」也必须命中。
     *
     * <p>历史实现用整句正则，`继续上一次未完成的任务` 因为多了中心词而匹配失败，
     * 被当成「换话题」清掉了中断标记，用户看到的是「说了继续，模型却从零开始」。
     */
    @Test
    public void shouldMatchContinuePhrasesWithObject() {
        assertTrue(InterruptionSupport.wantsContinue(null, "继续上一次未完成的任务"));
        assertTrue(InterruptionSupport.wantsContinue(null, "接着把刚才中断的那步做完"));
        assertTrue(InterruptionSupport.wantsContinue(null, "继续"));
        assertTrue(InterruptionSupport.wantsContinue(null, "未完成的继续往下走"));
    }

    /** 带明确新动作的「继续…」不能算续跑，否则会把新任务硬接到旧任务上 */
    @Test
    public void shouldNotMatchContinueWithNewAction() {
        assertFalse(InterruptionSupport.wantsContinue(null, "继续之前先把端口改一下"));
        assertFalse(InterruptionSupport.wantsContinue(null, "继续排查 8080 端口占用"));
        assertFalse(InterruptionSupport.wantsContinue(null, "帮我把 nginx 重载一下"));
    }

    // ═══════════════════════════════════════════════════════════════
    //  取消发生时：repair
    // ═══════════════════════════════════════════════════════════════

    @Test
    public void shouldRecordStepAndRollbackWhenCancelled() {
        when(defaultArmoryFactory.getAiAgentRegisterVO(AGENT_ID))
                .thenReturn(AiAgentRegisterVO.builder().appName(APP_NAME).agentId(AGENT_ID).build());
        when(turnControlService.rollbackToLastUserMessage(APP_NAME, USER_ID, SESSION_ID)).thenReturn(2);

        DefaultReActFactory.DynamicContext ctx = DefaultReActFactory.DynamicContext.builder()
                .sessionId(SESSION_ID)
                .userId(USER_ID)
                .agentId(AGENT_ID)
                .build();

        // 回滚成功（removed >= 0）时不需要 runner，传 null 即可验证「不走兜底」
        interruptionSupport.repair(null, ctx, Map.of("call-1", "executeCommand"));

        verify(turnControlService).recordInterruptionStep(SESSION_ID, "executeCommand");
        verify(turnControlService).rollbackToLastUserMessage(APP_NAME, USER_ID, SESSION_ID);
    }

    @Test
    public void shouldNotRecordStepWhenNoPendingToolCall() {
        when(defaultArmoryFactory.getAiAgentRegisterVO(AGENT_ID))
                .thenReturn(AiAgentRegisterVO.builder().appName(APP_NAME).agentId(AGENT_ID).build());
        when(turnControlService.rollbackToLastUserMessage(APP_NAME, USER_ID, SESSION_ID)).thenReturn(0);

        DefaultReActFactory.DynamicContext ctx = DefaultReActFactory.DynamicContext.builder()
                .sessionId(SESSION_ID)
                .userId(USER_ID)
                .agentId(AGENT_ID)
                .build();

        interruptionSupport.repair(null, ctx, Map.of());

        verify(turnControlService, never()).recordInterruptionStep(eq(SESSION_ID), org.mockito.ArgumentMatchers.anyString());
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }
}

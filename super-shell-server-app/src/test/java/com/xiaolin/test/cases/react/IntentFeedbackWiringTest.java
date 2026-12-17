package com.xiaolin.test.cases.react;

import com.xiaolin.cases.react.factory.DefaultReActFactory;
import com.xiaolin.cases.react.node.AICallNode;
import com.xiaolin.domain.agent.model.valobj.intent.IntentResultVO;
import com.xiaolin.domain.agent.model.valobj.enums.IntentTypeEnumVO;
import com.xiaolin.domain.agent.model.valobj.intent.TaskStateVO;
import com.xiaolin.domain.agent.service.IIntentService;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 意图反馈回路的白盒单测（原 IntentFlowSupport.handleIntentFeedback，现内联在 AICallNode）。
 *
 * <p>反馈回路此前设计完成但从未接线，本次按「stateDelta 检出工具结果 → 节点调用」接上，
 * 这里锁定节点侧必须承担的三件事：
 * <ol>
 *   <li>没有本轮意图结果 → 不做任何反馈；</li>
 *   <li>工具结果带「不存在」类信号 → reportFeedback 以 success=false 调用，重分类结果回写上下文 + 任务态 rootIntent；</li>
 *   <li>工具结果正常 → success=true，任务态推进步骤索引、清失败标记。</li>
 * </ol>
 * 门控细节（高置信度不重分类、已重分类不二次重分类）在 IntentService 内部，属于领域层职责，不在此重复断言。
 */
public class IntentFeedbackWiringTest {

    private static final String SESSION_ID = "session-feedback";

    private AICallNode aiCallNode;
    private IIntentService intentService;

    @Before
    public void setUp() throws Exception {
        aiCallNode = new AICallNode();
        intentService = mock(IIntentService.class);
        setField(aiCallNode, "intentService", intentService);
    }

    @Test
    public void shouldSkipFeedbackWhenNoIntentResult() throws Exception {
        DefaultReActFactory.DynamicContext ctx = context();

        invokeFeedback(ctx, "No such file or directory: /etc/nginx/nginx.conf");

        verify(intentService, never()).reportFeedback(anyString(), any(), anyBoolean(), anyString());
    }

    @Test
    public void shouldReclassifyWhenToolResultLooksLikeIntentMismatch() throws Exception {
        IntentResultVO lastIntent = IntentResultVO.builder()
                .intent(IntentTypeEnumVO.CONFIGURE)
                .confidence(0.4)
                .candidateIntents(List.of(IntentTypeEnumVO.MONITOR))
                .reclassified(false)
                .build();
        DefaultReActFactory.DynamicContext ctx = context();
        ctx.setCurrentIntent(lastIntent.getIntent().name());
        ctx.setCurrentIntentResult(lastIntent);

        TaskStateVO taskState = TaskStateVO.builder()
                .taskDescription("看看 nginx 配置")
                .rootIntent(IntentTypeEnumVO.CONFIGURE)
                .steps(new ArrayList<>(List.of("看看 nginx 配置", "查询状态")))
                .currentStepIndex(0)
                .completed(false)
                .lastFeedbackFailed(false)
                .build();
        when(intentService.getTaskState(SESSION_ID)).thenReturn(taskState);

        IntentResultVO reclassified = IntentResultVO.builder()
                .intent(IntentTypeEnumVO.MONITOR)
                .confidence(0.32)
                .reclassified(true)
                .build();
        when(intentService.reportFeedback(eq(SESSION_ID), eq(lastIntent), eq(false),
                contains("No such file"))).thenReturn(reclassified);

        invokeFeedback(ctx, "No such file or directory: /etc/nginx/nginx.conf");

        assertEquals("重分类后上下文意图应更新", "MONITOR", ctx.getCurrentIntent());
        assertSame("意图结果对象应替换为重分类结果", reclassified, ctx.getCurrentIntentResult());
        assertEquals("任务态根意图应递补", IntentTypeEnumVO.MONITOR, taskState.getRootIntent());
        assertTrue("失败反馈应标记 lastFeedbackFailed", taskState.isLastFeedbackFailed());
        verify(intentService).updateTaskState(eq(SESSION_ID), same(taskState));
    }

    @Test
    public void shouldAdvanceTaskStateWhenToolResultSucceeds() throws Exception {
        IntentResultVO lastIntent = IntentResultVO.builder()
                .intent(IntentTypeEnumVO.MONITOR)
                .confidence(0.9)
                .reclassified(false)
                .build();
        DefaultReActFactory.DynamicContext ctx = context();
        ctx.setCurrentIntent(lastIntent.getIntent().name());
        ctx.setCurrentIntentResult(lastIntent);

        TaskStateVO taskState = TaskStateVO.builder()
                .taskDescription("检查 nginx")
                .rootIntent(IntentTypeEnumVO.MONITOR)
                .steps(new ArrayList<>(List.of("检查 nginx", "输出结论")))
                .currentStepIndex(0)
                .completed(false)
                .lastFeedbackFailed(true)
                .build();
        when(intentService.getTaskState(SESSION_ID)).thenReturn(taskState);
        when(intentService.reportFeedback(eq(SESSION_ID), eq(lastIntent), eq(true), anyString()))
                .thenReturn(null);

        invokeFeedback(ctx, "nginx is active (running)");

        assertFalse("成功反馈应清除失败标记", taskState.isLastFeedbackFailed());
        assertEquals("步骤索引应推进", 1, taskState.getCurrentStepIndex());
        assertFalse("还有后续步骤时任务态不应完成", taskState.isCompleted());
        assertEquals("无重分类时上下文意图不变", "MONITOR", ctx.getCurrentIntent());
        verify(intentService).updateTaskState(eq(SESSION_ID), same(taskState));
    }

    @Test
    public void shouldCompleteTaskStateWhenLastStepSucceeds() throws Exception {
        IntentResultVO lastIntent = IntentResultVO.builder()
                .intent(IntentTypeEnumVO.MONITOR)
                .confidence(0.9)
                .reclassified(false)
                .build();
        DefaultReActFactory.DynamicContext ctx = context();
        ctx.setCurrentIntent(lastIntent.getIntent().name());
        ctx.setCurrentIntentResult(lastIntent);

        TaskStateVO taskState = TaskStateVO.builder()
                .taskDescription("检查 nginx")
                .rootIntent(IntentTypeEnumVO.MONITOR)
                .steps(new ArrayList<>(List.of("检查 nginx", "输出结论")))
                .currentStepIndex(1)
                .completed(false)
                .lastFeedbackFailed(false)
                .build();
        when(intentService.getTaskState(SESSION_ID)).thenReturn(taskState);
        when(intentService.reportFeedback(eq(SESSION_ID), eq(lastIntent), eq(true), anyString()))
                .thenReturn(null);

        invokeFeedback(ctx, "nginx is active (running)");

        assertEquals("停在最后一步时索引不再增长", 1, taskState.getCurrentStepIndex());
        assertTrue("最后一步成功 → 任务态完成", taskState.isCompleted());
    }

    // ═══════════════════════════════════════════════════════════════
    //  测试辅助
    // ═══════════════════════════════════════════════════════════════

    private DefaultReActFactory.DynamicContext context() {
        return DefaultReActFactory.DynamicContext.builder()
                .sessionId(SESSION_ID)
                .userId("tester")
                .build();
    }

    /** 反射调用节点私有反馈方法（与 doApply 里的调用口径一致） */
    private void invokeFeedback(DefaultReActFactory.DynamicContext ctx, String toolResult) throws Exception {
        Method method = AICallNode.class.getDeclaredMethod(
                "handleIntentFeedback", DefaultReActFactory.DynamicContext.class, String.class);
        method.setAccessible(true);
        method.invoke(aiCallNode, ctx, toolResult);
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }
}

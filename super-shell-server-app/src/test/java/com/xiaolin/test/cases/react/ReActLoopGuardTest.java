package com.xiaolin.test.cases.react;

import com.xiaolin.api.dto.ReActResultDTO;
import com.xiaolin.cases.react.factory.DefaultReActFactory;
import com.xiaolin.cases.react.node.AICallNode;
import com.xiaolin.cases.react.node.LoopDecisionNode;
import com.xiaolin.cases.react.node.ToolCallNode;
import com.xiaolin.cases.react.node.UserFeedbackNode;
import com.xiaolin.domain.agent.service.ITurnControlService;
import cn.bugstack.wrench.design.framework.tree.StrategyHandler;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 节点回环护栏白盒测试。
 *
 * <p>背景：ADK 的 {@code runAsync} 内部已是完整 ReAct 循环（模型 → 工具 → 模型），
 * 所以节点级回环只应在「有工具调用、却没有结果」时发生。历史事故是每步都回环、
 * 且把原问题重发一次，导致同一轮跑到第 9 步、工具被重复执行 8 次。
 *
 * <p>本测试锁定三件事：
 * <ol>
 *   <li>{@code ToolCallNode#canContinueLoop} 的七种判定（含四道护栏与「无 pending 不回环」）；</li>
 *   <li>{@code AICallNode#get} 在已终止时直接收口，不再进工具节点；</li>
 *   <li>{@code LoopDecisionNode#get} 只要 stopReason 非空就收口到 UserFeedbackNode。</li>
 * </ol>
 */
public class ReActLoopGuardTest {

    private ToolCallNode toolCallNode;
    private LoopDecisionNode loopDecisionNode;
    private AICallNode aiCallNode;
    private ITurnControlService turnControlService;
    private UserFeedbackNode userFeedbackNode;

    @Before
    public void setUp() throws Exception {
        turnControlService = mock(ITurnControlService.class);
        userFeedbackNode = mock(UserFeedbackNode.class);

        toolCallNode = new ToolCallNode();
        setField(toolCallNode, "turnControlService", turnControlService);

        loopDecisionNode = new LoopDecisionNode();
        setField(loopDecisionNode, "userFeedbackNode", userFeedbackNode);

        // AICallNode 用真实实例：要验证的是它自己的路由分支，mock 出来的 get() 只会返回 null
        aiCallNode = new AICallNode();
        setField(aiCallNode, "toolCallNode", toolCallNode);
        setField(aiCallNode, "loopDecisionNode", loopDecisionNode);
        setField(loopDecisionNode, "aiCallNode", aiCallNode);
    }

    // ═══════════════════════════════════════════════════════════════
    //  回环判定
    // ═══════════════════════════════════════════════════════════════

    @Test
    public void shouldNotContinueWhenAllToolsExecuted() {
        DefaultReActFactory.DynamicContext ctx = context();
        // ADK 自动执行模式下最典型的一步：调了 2 个工具，结果也都回来了
        ctx.setCurrentToolCalls(toolCalls("c1", "c2"));
        ctx.setCurrentToolResults(toolResults("c1", "c2"));

        Assert.assertFalse("工具全部执行完就不该再跑一步（否则重发原问题、重复执行工具）",
                toolCallNode.canContinueLoop(ctx));
    }

    @Test
    public void shouldContinueWhenToolCallHasNoResult() {
        DefaultReActFactory.DynamicContext ctx = context();
        ctx.setCurrentToolCalls(toolCalls("c1", "c2"));
        ctx.setCurrentToolResults(toolResults("c1"));

        Assert.assertTrue("有调用没有结果才需要补一步", toolCallNode.canContinueLoop(ctx));
    }

    @Test
    public void shouldNotContinueWithoutAnyToolCall() {
        DefaultReActFactory.DynamicContext ctx = context();

        Assert.assertFalse("纯文字回答（无工具）必须收口", toolCallNode.canContinueLoop(ctx));
    }

    @Test
    public void shouldNotContinueWhenTurnStopped() {
        DefaultReActFactory.DynamicContext ctx = context();
        ctx.setCurrentToolCalls(toolCalls("c1"));
        ctx.setStopReason("cancelled");

        Assert.assertFalse("已终止（取消/失败）不再回环", toolCallNode.canContinueLoop(ctx));
    }

    @Test
    public void shouldNotContinueWhenCancelled() {
        DefaultReActFactory.DynamicContext ctx = context();
        ctx.setCurrentToolCalls(toolCalls("c1"));
        when(turnControlService.isCancelled(anyString())).thenReturn(true);

        Assert.assertFalse("取消信号是兜底护栏：即使 stopReason 还没写入也要停", 
                toolCallNode.canContinueLoop(ctx));
    }

    @Test
    public void shouldNotContinueWhenMaxStepsReached() {
        DefaultReActFactory.DynamicContext ctx = context();
        ctx.setCurrentToolCalls(toolCalls("c1"));
        ctx.getCurrentStep().set(ctx.getMaxSteps());

        Assert.assertFalse("步数到上限必须收口", toolCallNode.canContinueLoop(ctx));
    }

    @Test
    public void shouldNotContinueWhenTotalToolCallsReached() {
        DefaultReActFactory.DynamicContext ctx = context();
        ctx.setCurrentToolCalls(toolCalls("c1"));
        ctx.getTotalToolCallCount().set(ctx.getMaxToolCalls());

        Assert.assertFalse("工具总数到上限必须收口", toolCallNode.canContinueLoop(ctx));
    }

    @Test
    public void shouldNotContinueWhenStepToolCallCapReached() {
        DefaultReActFactory.DynamicContext ctx = context();
        ctx.setCurrentToolCalls(toolCalls("c1"));
        ctx.getStepToolCallCount().set(ctx.getMaxToolCallsPerStep());

        Assert.assertFalse("单步工具数到上限必须收口（防一个回合狂刷工具）",
                toolCallNode.canContinueLoop(ctx));
    }

    // ═══════════════════════════════════════════════════════════════
    //  路由：终止优先
    // ═══════════════════════════════════════════════════════════════

    @Test
    public void aiNodeShouldRouteToLoopDecisionWhenStopped() throws Exception {
        DefaultReActFactory.DynamicContext ctx = context();
        ctx.setCurrentToolCalls(toolCalls("c1"));
        ctx.setStopReason("cancelled");
        StrategyHandler<?, ?, ?> next = aiCallNode.get(null, ctx);

        Assert.assertSame("已终止时不能再进 ToolCallNode（否则取消后又被拉回 AI 节点）",
                loopDecisionNode, next);
    }

    @Test
    public void aiNodeShouldRouteToToolNodeWhenToolCallAlive() throws Exception {
        DefaultReActFactory.DynamicContext ctx = context();
        ctx.setCurrentToolCalls(toolCalls("c1"));

        Assert.assertSame(toolCallNode, aiCallNode.get(null, ctx));
    }

    @Test
    public void loopDecisionShouldStopOnAnyStopReason() throws Exception {
        DefaultReActFactory.DynamicContext ctx = context();
        ctx.setStopReason("completed");

        Assert.assertSame("stopReason 非空就必须收口，去发 done 事件",
                userFeedbackNode, loopDecisionNode.get(null, ctx));
        Assert.assertFalse(ctx.getResult().isUserStopped());
    }

    @Test
    public void loopDecisionShouldMarkUserStoppedOnCancel() throws Exception {
        DefaultReActFactory.DynamicContext ctx = context();
        ctx.setStopReason("cancelled");

        Assert.assertSame(userFeedbackNode, loopDecisionNode.get(null, ctx));
        Assert.assertTrue("取消要落成 userStopped 标记", ctx.getResult().isUserStopped());
    }

    // ═══════════════════════════════════════════════════════════════
    //  构造工具
    // ═══════════════════════════════════════════════════════════════

    /** 一份「所有护栏都宽松」的上下文，子用例只改需要触发的那一项 */
    private DefaultReActFactory.DynamicContext context() {
        ReActResultDTO result = ReActResultDTO.builder().build();
        return DefaultReActFactory.DynamicContext.builder()
                .sessionId("test-session")
                .maxSteps(50)
                .maxToolCalls(200)
                .maxToolCallsPerStep(10)
                .result(result)
                .build();
    }

    private List<Map<String, Object>> toolCalls(String... ids) {
        List<Map<String, Object>> calls = new ArrayList<>();
        for (String id : ids) {
            Map<String, Object> call = new HashMap<>();
            call.put("id", id);
            call.put("name", "sshDiagnosisAgent");
            calls.add(call);
        }
        return calls;
    }

    private List<Map<String, Object>> toolResults(String... ids) {
        List<Map<String, Object>> results = new ArrayList<>();
        for (String id : ids) {
            Map<String, Object> result = new HashMap<>();
            result.put("id", id);
            result.put("content", "ok");
            results.add(result);
        }
        return results;
    }

    private void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}

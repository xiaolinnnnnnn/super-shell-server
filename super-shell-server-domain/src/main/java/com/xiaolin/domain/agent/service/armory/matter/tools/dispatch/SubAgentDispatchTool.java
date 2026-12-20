package com.xiaolin.domain.agent.service.armory.matter.tools.dispatch;

import com.xiaolin.domain.agent.service.armory.matter.custom4adk.factory.CustomRunnerFactory;
import com.xiaolin.domain.agent.service.armory.matter.tools.ssh.SshExecuteAdkTool;
import com.xiaolin.domain.agent.service.armory.utils.eventbus.ToolEventBus;
import com.xiaolin.domain.agent.service.ITurnControlService;
import com.google.adk.agents.RunConfig;
import com.google.adk.agents.BaseAgent;
import com.google.adk.events.Event;
import com.google.adk.runner.Runner;
import com.google.adk.tools.BaseTool;
import com.google.adk.tools.ToolContext;
import com.google.genai.types.Content;
import com.google.genai.types.FunctionDeclaration;
import com.google.genai.types.Part;
import com.google.genai.types.Schema;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Single;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 子 Agent 派发工具（单个） - 把一个子 Agent 包装成 ADK FunctionTool 供父 Agent 调用。
 * <p>
 * 配置了 subAgents 的父 Agent 装配时，每个子 Agent 都会被包装为本工具
 * （工具名/描述即子 Agent 的 name/description，LLM 通过函数调用触发派发）。
 * 派发过程：为子 Agent 创建独立 Runner 与会话，同步收集全部事件，
 * 取最后一个事件的文本作为执行结果返回给父 Agent。
 * <p>
 * 注：本工具在装配阶段创建（非 Spring 管理），需传入 runnerFactory 手工构造 Runner。
 */
@Slf4j
public class SubAgentDispatchTool extends BaseTool {

    /** 被包装、派发的子 Agent */
    private final BaseAgent subAgent;
    /** Runner 工厂，为子 Agent 构建独立执行器 */
    private final CustomRunnerFactory runnerFactory;
    /** 轮次控制服务：父会话取消时子 Agent 派发立刻中止 */
    private final ITurnControlService turnControlService;

    public SubAgentDispatchTool(BaseAgent subAgent, CustomRunnerFactory runnerFactory,
                                ITurnControlService turnControlService) {
        super(subAgent.name(), subAgent.description());
        this.subAgent = subAgent;
        this.runnerFactory = runnerFactory;
        this.turnControlService = turnControlService;
    }

    /**
     * 声明工具的函数签名：入参仅一个必填字符串 request（下发给子 Agent 的任务指令）。
     */
    @Override
    public Optional<FunctionDeclaration> declaration() {
        return Optional.of(FunctionDeclaration.builder()
                .name(name())
                .description(description())
                .parameters(Schema.builder()
                        .type("OBJECT")
                        .properties(ImmutableMap.of(
                                "request", Schema.builder().type("STRING").build()))
                        .required(ImmutableList.of("request"))
                        .build())
                .build());
    }

    /**
     * 执行派发：以独立会话运行子 Agent，阻塞收集全部事件后汇总结果。
     * 执行异常时返回 {success:false, error:...}，由父 Agent 感知并决定下一步。
     */
    @Override
    public Single<Map<String, Object>> runAsync(Map<String, Object> args, ToolContext toolContext) {
        String request = String.valueOf(args.getOrDefault("request", ""));
        String invocationId = UUID.randomUUID().toString();

        log.info("子Agent派发开始 | subAgent:{} | request:{} | invocationId:{}",
                subAgent.name(), request, invocationId);

        Runner runner = runnerFactory.create(subAgent, subAgent.name(), List.of());
        Content content = Content.fromParts(Part.fromText(request));

        RunConfig runConfig = RunConfig.builder()
                .autoCreateSession(true)
                .build();

        /*
         * 子 Agent 的 Runner 跑在 ADK 的响应式线程上，ThreadLocal 不可靠，
         * 这里用「子会话 id → 终端会话 id」的映射把父会话的终端带过去，
         * 子 Agent 内部的 executeCommand 才真的能执行命令。
         * 同时把父会话 id 交给事件总线，让子 Agent 内部的 tool_call / tool_result
         * 回到本轮的 SSE 流（否则前端「执行过程」里看不到真实工具）。
         */
        String parentSessionId = toolContext == null ? null : toolContext.sessionId();
        String inheritedTerminal = toolContext == null ? null : SshExecuteAdkTool.resolveTerminalSessionId(toolContext);
        /*
         * 子会话继承父会话的终端绑定与取消信号：
         * 父会话取消时，子 Agent 里正在执行的命令也会停下来。
         */
        String subSessionId = "subagent-" + invocationId;
        turnControlService.linkChild(subSessionId, parentSessionId);
        /** takeWhile 断流时置位：结果要如实告诉父 Agent「这轮是被取消的」 */
        AtomicBoolean streamCancelled = new AtomicBoolean(false);
        if (inheritedTerminal != null && !inheritedTerminal.isBlank()) {
            SshExecuteAdkTool.bindSession(subSessionId, inheritedTerminal);
        }

        return Flowable
                .defer(() -> runner.runAsync("subagent-user", subSessionId, content, runConfig)
                        .doOnNext(event -> ToolEventBus.forwardEvent(parentSessionId, event))
                        /*
                         * 用户点了「停止」：子 Agent 的事件流必须在这里断掉。
                         * 只靠「工具层看到取消标记就不执行命令」是不够的——
                         * 子 Agent 的模型仍在逐字思考、仍在发起下一次工具调用，
                         * 前端早就显示「已终止」，服务器上却还在跑。
                         * takeWhile 返回 false 时会 dispose 上游，ADK 的模型流随之取消。
                         */
                        .takeWhile(event -> {
                            boolean cancelled = turnControlService.isCancelled(subSessionId);
                            if (cancelled) {
                                streamCancelled.set(true);
                            }
                            return !cancelled;
                        }))
                .doFinally(() -> {
                    SshExecuteAdkTool.unbindSession(subSessionId);
                    turnControlService.unlinkChild(subSessionId);
                })
                .toList()
                .map(events -> streamCancelled.get()
                        ? ImmutableMap.<String, Object>of(
                                "success", false,
                                "cancelled", true,
                                "error", "已被用户取消",
                                "output", "【已取消】用户中止了本轮任务，子智能体没有执行完成。")
                        : toResult(events, invocationId))
                .onErrorReturn(error -> {
                    log.error("子Agent派发异常 | subAgent:{} | invocationId:{}",
                            subAgent.name(), invocationId, error);
                    return ImmutableMap.of(
                            "success", false,
                            "error", String.valueOf(error.getMessage()));
                });
    }

    /**
     * 从后往前取最后一条「纯文本」事件作为子 Agent 的最终回复。
     *
     * <p>最后一帧可能是 function_response（结构化 part），
     * 直接把它的 text 当结果会得到空串或 "Function Response: ..." 这类序列化文本。
     */
    private String lastTextOf(List<Event> events) {
        for (int i = events.size() - 1; i >= 0; i -= 1) {
            Event event = events.get(i);
            String text = event.content()
                    .flatMap(Content::parts)
                    .flatMap(parts -> parts.stream()
                            .filter(part -> part.functionCall().isEmpty() && part.functionResponse().isEmpty())
                            .map(part -> part.text().orElse(""))
                            .reduce((left, right) -> left + right))
                    .orElse("");
            if (!text.isBlank()) {
                return text;
            }
        }
        return "";
    }

    /** 取最后一个事件的文本内容作为子 Agent 的最终回复 */
    private Map<String, Object> toResult(List<Event> events, String invocationId) {
        String result = lastTextOf(events);

        log.info("子Agent派发完成 | subAgent:{} | resultLength:{} | invocationId:{}",
                subAgent.name(), result.length(), invocationId);

        return ImmutableMap.of(
                "success", true,
                "result", result);
    }

}

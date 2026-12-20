package com.xiaolin.cases.react.utils;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.adk.agents.RunConfig;
import com.google.adk.events.Event;
import com.google.adk.events.EventActions;
import com.google.adk.runner.Runner;
import com.google.genai.types.Content;
import com.google.genai.types.Part;
import com.xiaolin.cases.react.AbstractAgentReActSupport;
import com.xiaolin.cases.react.factory.DefaultReActFactory;
import com.xiaolin.cases.react.model.entity.AdkStreamState;
import com.xiaolin.cases.react.model.entity.StreamOutcome;
import com.xiaolin.domain.agent.service.IChatContextService;
import com.xiaolin.domain.agent.service.ILongTermMemoryService;
import com.xiaolin.domain.agent.service.IPromptService;
import com.xiaolin.domain.agent.service.ITurnControlService;
import com.xiaolin.domain.agent.service.armory.matter.tools.ssh.SshExecuteAdkTool;
import com.xiaolin.domain.agent.service.armory.utils.eventbus.ToolEventBus;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.disposables.Disposable;
import jakarta.annotation.Resource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

/**
 * ADK 事件流消费器
 * 
 * <ol>
 *   <li><b>起流</b>：SSE/非 SSE 两种 RunConfig；已取消时直接给空流（省一次真实模型调用）；</li>
 *   <li><b>搬运</b>：订阅 → 阻塞队列 → 200ms 定长轮询。手里留着 {@link Disposable}，
 *       用户点停止可立刻 dispose 上游；循环定期醒，不会把「正在生成中」的锁一直占着；</li>
 *   <li><b>分派</b>：逐事件按 part 拆成思考 / 正文（分片/聚合两种帧）/ 工具调用 / 工具结果，
 *       外加子智能体跟踪（author 切换）与 stateDelta 产出上报；</li>
 *   <li><b>去重</b>：ADK 聚合事件会整段回放，按 callId / 结果 id / state 指纹 / 段文本去重；</li>
 *   <li><b>转发</b>：注册 ToolEventBus 接收方，把子智能体内部的真实工具调用转发进本次 SSE，
 *       否则前端「执行过程」看不到 SshExecuteAdkTool。</li>
 * </ol>
 *
 * <p>结束时通过 {@link StreamOutcome} 一次性汇报：取消与否 / 本步正文 / 未完成工具 / 错误原因。
 * 取消后的会话历史修补不在这里（那是节点的收尾职责，见 {@link InterruptionSupport}）。
 */
@Slf4j
@Component
public class AdkEventStreamConsumer {

    /** writeValueAsString 线程安全，本类内共享 */
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /** 单轮对话里允许的 LLM 调用次数上限（ADK 默认 500，太宽松） */
    private static final int MAX_LLM_CALLS = 40;

    /** 事件循环的轮询间隔：取消最迟在这个时间内生效 */
    private static final long EVENT_POLL_INTERVAL_MILLIS = 200L;

    /** state 键 → 子智能体名称（output-key 命名约定），出现即代表该子智能体真的跑过一轮 */
    private static final Map<String, String> SUB_AGENT_STATE_MAP = Map.of(
            "ssh_diagnosis_result", "sshDiagnosisAgent",
            "ssh_change_result", "sshChangeAgent"
    );

    @Resource
    private ITurnControlService turnControlService;

    @Resource
    private IChatContextService chatContextService;

    @Resource
    private ILongTermMemoryService longTermMemoryService;

    @Resource
    private IPromptService promptService;

    /**
     * 跑一次 ADK 事件流并消费完毕，返回结果快照。
     *
     * <p>不抛业务异常：流错误、执行异常都折叠进 {@link StreamOutcome#errorMessage()}，
     * 节点统一按失败收尾。
     */
    public StreamOutcome consume(Runner runner, Content userContent,
                                 DefaultReActFactory.DynamicContext dynamicContext) {
        ResponseBodyEmitter emitter = dynamicContext.getEmitter();
        String sessionId = dynamicContext.getSessionId();

        StringBuilder stepText = new StringBuilder();
        AdkStreamState state = new AdkStreamState();
        TextSegmentTracker segments = new TextSegmentTracker(dynamicContext::nextTextSegment);
        /** 本轮观测到的工具结果（functionResponse + stateDelta 产出）：交给节点做意图反馈判定 */
        List<String> toolResults = new ArrayList<>();
        registerSubAgentToolSink(dynamicContext, emitter);

        int eventCount = 0;
        boolean cancelled = false;
        String errorMessage = null;
        /* 本轮 ADK 事件流的订阅句柄：必须在 finally 里兜底 dispose，见 finally 内注释 */
        Disposable subscription = null;
        try {
            /*
             * 准备阶段（意图识别 + 终端环境采集，约 1~2 秒）也可能被取消。
             * 这时不要再真的发一次模型请求：省一次真实 API 调用，
             * 也避免用户在点了「停止」之后还看到模型在服务器侧继续思考。
             */
            Flowable<Event> eventStream = turnControlService.isCancelled(sessionId)
                    ? Flowable.empty()
                    : runner.runAsync(dynamicContext.getUserId(), sessionId, userContent, buildRunConfig(emitter));

            BlockingQueue<Event> eventQueue = new LinkedBlockingQueue<>();
            CountDownLatch streamFinished = new CountDownLatch(1);
            AtomicReference<Throwable> streamError = new AtomicReference<>();
            Disposable disposable = eventStream.subscribe(
                    eventQueue::offer,
                    error -> {
                        streamError.set(error);
                        streamFinished.countDown();
                    },
                    streamFinished::countDown);
            subscription = disposable;
            turnControlService.bindSubscriber(sessionId, subscription);

            while (true) {
                if (turnControlService.isCancelled(sessionId)) {
                    log.info("[cancel] 检测到取消，立刻停止消费事件 sessionId={}", sessionId);
                    break;
                }
                Event event;
                try {
                    event = eventQueue.poll(EVENT_POLL_INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException interrupted) {
                    /*
                     * 取消时会 interrupt 本线程：这是预期内的唤醒，不是异常。
                     * 必须在这里吞掉，否则会走到外层 catch 变成「执行失败」。
                     */
                    if (turnControlService.isCancelled(sessionId)) {
                        Thread.interrupted();
                        break;
                    }
                    Thread.currentThread().interrupt();
                    break;
                }
                if (event == null) {
                    // 上游已结束且队列排空 → 正常收尾
                    if (streamFinished.getCount() == 0 && eventQueue.isEmpty()) {
                        break;
                    }
                    continue;
                }
                eventCount++;
                dispatchEvent(event, dynamicContext, emitter, state, segments, stepText, toolResults);
            }

            /*
             * 取消判定在流结束后再做一次：循环正常跑完、但标记刚好落在收尾瞬间的情况也算取消。
             */
            cancelled = turnControlService.isCancelled(sessionId);
            if (cancelled) {
                log.info("本轮对话被用户终止 sessionId={}", sessionId);
            } else if (streamError.get() != null) {
                log.error("ADK Runner 事件流异常 sessionId={} appName 侧事件数={}",
                        sessionId, eventCount, streamError.get());
                errorMessage = friendlyStreamError(streamError.get());
            }
            log.info("ADK Runner 事件流处理完成，共 {} 个事件", eventCount);
            closeSubAgent(emitter, state);
        } catch (Exception e) {
            log.error("ADK Runner 调用失败", e);
            errorMessage = friendlyStreamError(e);
        } finally {
            /*
             * 兜底断流：无论怎么退出（取消 / 线程被中断 / 异常），上游都必须停。
             *
             * <p>正常取消路径是 {@code TurnControlService.cancel} → {@code TurnEntity.disposeSubscriber}，
             * 但有两类出口不经过它：<b>父会话取消</b>（子会话自己没被 cancel，只是 isCancelled 命中）
             * 与<b>线程被中断</b>。这两条路以前只 break 循环、不断上游，
             * ADK 会在后台继续把模型调用跑完 —— 这正是用户看到的"停了但服务器还在生成"。
             * dispose 是幂等的，重复调用没有副作用。
             */
            if (subscription != null && !subscription.isDisposed()) {
                try {
                    subscription.dispose();
                } catch (Exception e) {
                    log.warn("[cancel] 关闭 ADK 事件流失败 sessionId={} error={}", sessionId, e.getMessage());
                }
            }
            ToolEventBus.unregister(sessionId);
            // 清除当前线程绑定的终端会话，但保留 session 的映射关系（下一轮 rebind 会校验后复用）
            SshExecuteAdkTool.clearCurrentTerminalSession();
        }
        return new StreamOutcome(cancelled, stepText.toString(), eventCount,
                state.pendingToolCalls(), toolResults, errorMessage);
    }

    /**
     * 把底层模型/框架异常翻译成用户能看懂的一句话；原始异常由调用方写入日志。
     */
    private String friendlyStreamError(Throwable e) {
        String reason = e.getMessage() == null ? "" : e.getMessage();
        String lower = reason.toLowerCase();
        if (lower.contains("session not found") || reason.contains("会话不存在") || reason.contains("会话已失效")) {
            return "会话已失效，请重试";
        }
        return "本轮回复失败，请稍后重试";
    }

    // ═══════════════════════════════════════════════════════════════
    //  起流与搬运
    // ═══════════════════════════════════════════════════════════════

    /** SSE 场景开流式 RunConfig；非流式（/chat）只限制调用次数 */
    private RunConfig buildRunConfig(ResponseBodyEmitter emitter) {
        RunConfig.Builder builder = RunConfig.builder().maxLlmCalls(MAX_LLM_CALLS);
        if (emitter != null) {
            builder.streamingMode(RunConfig.StreamingMode.SSE);
        }
        return builder.build();
    }

    // ═══════════════════════════════════════════════════════════════
    //  事件分派
    // ═══════════════════════════════════════════════════════════════

    private void dispatchEvent(Event event,
                               DefaultReActFactory.DynamicContext ctx,
                               ResponseBodyEmitter emitter,
                               AdkStreamState state,
                               TextSegmentTracker segments,
                               StringBuilder stepText,
                               List<String> toolResults) {
        log.debug("处理事件: final={}, partial={}, content_len={}",
                event.finalResponse(), event.partial().orElse(null), event.stringifyContent().length());

        trackAgent(emitter, event.author(), state);

        List<Part> parts = event.content()
                .flatMap(content -> content.parts())
                .orElse(Collections.emptyList());
        boolean partial = event.partial().orElse(false);
        boolean hasTool = false;

        for (Part part : parts) {
            if (part.functionCall().isPresent() || part.functionResponse().isPresent()) {
                hasTool = true;
            }
            part.functionCall().ifPresent(call -> handleToolCall(call, ctx, emitter, state));
            part.functionResponse().ifPresent(response -> handleToolResult(response, ctx, emitter, state, toolResults));

            String text = part.text().orElse("");
            if (text.isEmpty()) {
                continue;
            }
            if (Boolean.TRUE.equals(part.thought().orElse(false))) {
                handleThinking(text, emitter, state);
            } else if (partial) {
                handlePartialText(text, ctx, emitter, segments, stepText);
            } else {
                handleAggregateText(text, ctx, emitter, segments, stepText);
            }
        }

        // 工具边界即段落边界：工具回来后模型重新开口就是新的一段
        if (hasTool) {
            segments.closeSegment();
        }

        handleStateDelta(event, ctx, emitter, state, toolResults);
        recordAssistantContent(event, ctx);
    }

    /** 思考增量：差分后发送（ADK 聚合事件会把整段思考再回放一次） */
    private void handleThinking(String text, ResponseBodyEmitter emitter, AdkStreamState state) {
        String delta = state.thinkingDelta(text);
        if (delta.isEmpty()) {
            return;
        }
        state.appendThinking(delta);
        AbstractAgentReActSupport.sendThinkingEvent(emitter, delta, state.thinkingText());
    }

    /** 流式分片：直接进当前段，整段替换语义见 {@link TextSegmentTracker} */
    private void handlePartialText(String text,
                                   DefaultReActFactory.DynamicContext ctx,
                                   ResponseBodyEmitter emitter,
                                   TextSegmentTracker segments,
                                   StringBuilder stepText) {
        TextSegmentTracker.TextFrame frame = segments.acceptPartial(text);
        stepText.append(text);
        ctx.setAssistantContent(stepText);
        AbstractAgentReActSupport.sendTextEvent(emitter, frame.delta(), frame.fullText(), frame.segmentNo());
    }

    /** 聚合帧：回放帧丢弃，差集补发，接不上则另起一段 */
    private void handleAggregateText(String text,
                                      DefaultReActFactory.DynamicContext ctx,
                                      ResponseBodyEmitter emitter,
                                      TextSegmentTracker segments,
                                      StringBuilder stepText) {
        TextSegmentTracker.TextFrame frame = segments.acceptAggregate(text);
        if (frame == null) {
            return;
        }
        stepText.append(frame.delta());
        ctx.setAssistantContent(stepText);
        AbstractAgentReActSupport.sendTextEvent(emitter, frame.delta(), frame.fullText(), frame.segmentNo());
    }

    /**
     * 工具调用：ADK 自己执行，事件里带完整 id / name / args。
     * 同一 callId 再现可能是聚合回放，也可能是流式分片里「参数变完整」的补发，按需合并。
     */
    private void handleToolCall(com.google.genai.types.FunctionCall call,
                                DefaultReActFactory.DynamicContext ctx,
                                ResponseBodyEmitter emitter,
                                AdkStreamState state) {
        String callId = call.id().orElseGet(() -> "call-" + state.nextSeq());
        String toolName = call.name().orElse("unknown");
        String args = call.args().map(this::formatStateValue).orElse("");

        if (!state.markToolCall(callId, toolName)) {
            /*
             * 同一个 callId 又出现一次：首个分片的参数常常还是空的，
             * 只有参数确实变完整才补发一次，前端按 id 合并不会多出一行。
             */
            if (args.isBlank() || args.equals(state.toolArgsOf(callId))) {
                return;
            }
            state.rememberToolArgs(callId, args);
            AbstractAgentReActSupport.sendToolCallEvent(emitter, callId, toolName, args, "executing");
            return;
        }
        log.info("工具调用: id={}, name={}", callId, toolName);
        state.rememberToolArgs(callId, args);
        Map<String, Object> toolCallInfo = new HashMap<>();
        toolCallInfo.put("id", callId);
        toolCallInfo.put("name", toolName);
        toolCallInfo.put("args", args);
        ctx.getCurrentToolCalls().add(toolCallInfo);
        ctx.getExecutedToolCalls().add(toolCallInfo);
        AbstractAgentReActSupport.sendToolCallEvent(emitter, callId, toolName, args, "executing");
    }

    /** 工具结果：ADK 执行完把 function_response 放回事件流，按 id 去重后上报 + 记历史 + 记审计 */
    private void handleToolResult(com.google.genai.types.FunctionResponse response,
                                   DefaultReActFactory.DynamicContext ctx,
                                   ResponseBodyEmitter emitter,
                                   AdkStreamState state,
                                   List<String> toolResults) {
        String callId = response.id().orElse("");
        if (!state.markToolResult(callId)) {
            return;
        }
        String toolName = response.name().orElse("unknown");
        String content = response.response().map(this::formatStateValue).orElse("");
        log.info("工具结果: id={}, name={}, length={}", callId, toolName, content.length());

        Map<String, Object> toolResultInfo = new HashMap<>();
        toolResultInfo.put("id", callId);
        toolResultInfo.put("name", toolName);
        toolResultInfo.put("content", content);
        toolResultInfo.put("status", "success");
        ctx.getCurrentToolResults().add(toolResultInfo);
        toolResults.add(content);
        AbstractAgentReActSupport.sendToolResultEvent(emitter, callId, content, "success");
        ctx.incrementTotalToolCalls();
        ctx.incrementStepToolCalls();
        chatContextService.pushToolResult(ctx.getSessionId(), toolName, content);
        // 工具执行审计：出问题能回放「哪个工具、什么时候、输出了什么」
        longTermMemoryService.saveToolMessage(ctx.getUserId(), ctx.getSessionId(), toolName, callId, content, true);
    }

    /**
     * stateDelta：子智能体产出。
     *
     * <p>子智能体各有一个 output-key（ssh_diagnosis_result / ssh_change_result）。
     * ADK 会把当前状态挂在<b>每个</b>事件上，同一个 key 会重复出现几十次，
     * 用「首帧基线 + 值指纹」过滤：值没变就当回显跳过。
     */
    private void handleStateDelta(Event event,
                                  DefaultReActFactory.DynamicContext ctx,
                                  ResponseBodyEmitter emitter,
                                  AdkStreamState state,
                                  List<String> toolResults) {
        EventActions actions = event.actions();
        if (actions == null || actions.stateDelta() == null) {
            return;
        }
        for (Map.Entry<String, Object> entry : actions.stateDelta().entrySet()) {
            String stateKey = entry.getKey();
            Object stateValue = entry.getValue();
            if ("REMOVED".equals(stateValue)) {
                continue;
            }
            if (state.markChanged(stateKey, fingerprintOf(stateKey, stateValue))) {
                continue;
            }
            String agent = SUB_AGENT_STATE_MAP.get(stateKey);
            if (agent == null) {
                continue;
            }
            String content = formatStateValue(stateValue);
            if (StringUtils.isBlank(content)) {
                continue;
            }
            log.info("子智能体产出: agent={}, length={}", agent, content.length());
            // 交给节点做意图反馈判定：子智能体产出就是「工具结果」，出现「找不到/不存在」时可能暗示意图走偏
            toolResults.add(content);
            AbstractAgentReActSupport.sendSubAgentEvent(emitter, agent, "done");
            promptService.detectAndRecordMilestone(ctx.getSessionId(), "sub_agent", content);
            chatContextService.pushToolResult(ctx.getSessionId(), agent, content);
        }
    }

    /** 把事件里的 assistant 内容记进消息历史（供下一轮 ADK 拼上下文） */
    private void recordAssistantContent(Event event, DefaultReActFactory.DynamicContext ctx) {
        if (event.content().isEmpty()) {
            return;
        }
        String role = event.content().get().role().orElse("assistant");
        if (!"assistant".equals(role)) {
            return;
        }
        String text = event.stringifyContent();
        if (!text.isBlank()) {
            ctx.appendAssistantMessage(text);
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  子智能体跟踪与工具事件转发
    // ═══════════════════════════════════════════════════════════════

    /**
     * 跟踪「谁在作答」：ADK 把子智能体的执行也表达成事件流，只是 {@code author()} 换成子 agent 名。
     * 据此上报派发与收尾：回到主 agent 视为子 agent 结束。
     */
    private void trackAgent(ResponseBodyEmitter emitter, String author, AdkStreamState state) {
        if (StringUtils.isBlank(author) || "user".equals(author)) {
            return;
        }
        if (state.markRootAgent(author)) {
            return;
        }
        if (author.equals(state.getCurrentAgent())) {
            return;
        }
        if (author.equals(state.getRootAgent())) {
            if (state.getCurrentAgent() != null && !state.getCurrentAgent().equals(state.getRootAgent())) {
                AbstractAgentReActSupport.sendSubAgentEvent(emitter, state.getCurrentAgent(), "done");
            }
            state.setCurrentAgent(author);
            return;
        }
        if (state.markDispatched(author)) {
            AbstractAgentReActSupport.sendSubAgentEvent(emitter, author, "dispatched");
        } else {
            AbstractAgentReActSupport.sendSubAgentEvent(emitter, author, "running");
        }
        state.setCurrentAgent(author);
    }

    /** 事件流结束时把仍在执行的子 agent 标成完成 */
    private void closeSubAgent(ResponseBodyEmitter emitter, AdkStreamState state) {
        if (state.getCurrentAgent() != null && !state.getCurrentAgent().equals(state.getRootAgent())) {
            AbstractAgentReActSupport.sendSubAgentEvent(emitter, state.getCurrentAgent(), "done");
            state.setCurrentAgent(state.getRootAgent());
        }
    }

    /**
     * 注册子智能体工具事件的转发接收方。
     *
     * <p>子 Agent 在 SubAgentDispatchTool 里另起 Runner 跑，它内部的 executeCommand 事件
     * 不会出现在父 Agent 的事件流里——不转发的话，前端「执行过程」就看不到真实命令执行。
     */
    private void registerSubAgentToolSink(DefaultReActFactory.DynamicContext ctx, ResponseBodyEmitter emitter) {
        ToolEventBus.register(ctx.getSessionId(), new ToolEventBus.Sink() {
            @Override
            public void onToolCall(String callId, String toolName, String args) {
                // 子 Agent 内部的工具入参同样要带给前端，否则「执行命令」右侧没有命令
                AbstractAgentReActSupport.sendToolCallEvent(emitter, callId, toolName, args, "executing");
            }

            @Override
            public void onToolResult(String callId, String toolName, String content, boolean success) {
                AbstractAgentReActSupport.sendToolResultEvent(emitter, callId, content, success ? "success" : "error");
                // 子 Agent 内部的工具执行也要进审计表，否则「执行过程」有、历史里没有
                longTermMemoryService.saveToolMessage(
                        ctx.getUserId(), ctx.getSessionId(), toolName, callId, content, success);
            }
        });
    }
    // ═══════════════════════════════════════════════════════════════
    //  值换算（只服务本消费者）
    // ═══════════════════════════════════════════════════════════════

    /**
     * 状态值统一成字符串：String 原样返回，其余走 JSON 序列化。
     *
     * <p>不能用 {@code String.valueOf(map)}：出来的是 {@code {command=...}} 这种
     * Java Map 打印格式，前端解析不了入参。
     */
    private String formatStateValue(Object stateValue) {
        if (stateValue == null) {
            return "";
        }
        if (stateValue instanceof String s) {
            return s;
        }
        try {
            return OBJECT_MAPPER.writeValueAsString(stateValue);
        } catch (Exception e) {
            return stateValue.toString();
        }
    }

    /** 值指纹：让「同一份结果被重复回放」可被识别（长度 + hashCode，不存全文） */
    private String fingerprintOf(String key, Object value) {
        String text = formatStateValue(value);
        return key + "::" + text.length() + "::" + text.hashCode();
    }
}

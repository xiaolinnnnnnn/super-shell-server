package com.xiaolin.domain.agent.service.armory.matter.tools;

import com.xiaolin.domain.agent.model.valobj.dynamic.AgentExecutionContext;
import com.xiaolin.domain.agent.model.valobj.dynamic.DynamicTask;
import com.xiaolin.domain.agent.model.valobj.enums.TaskStatus;
import com.xiaolin.domain.agent.service.armory.catalog.AgentCatalog;
import com.xiaolin.domain.agent.service.armory.matter.custom4adk.factory.CustomRunnerFactory;
import com.xiaolin.domain.agent.service.armory.matter.tools.dispatch.SubAgentDispatchTool;
import com.xiaolin.domain.agent.service.armory.utils.eventbus.ToolEventBus;
import com.xiaolin.domain.agent.service.armory.matter.tools.ssh.SshExecuteAdkTool;
import com.xiaolin.domain.agent.service.ITurnControlService;
import com.google.adk.agents.RunConfig;
import com.google.adk.agents.BaseAgent;
import com.google.adk.events.Event;
import com.google.adk.runner.Runner;
import com.google.genai.types.Content;
import com.google.genai.types.Part;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 子 Agent 派发服务 - 动态编排体系中实际执行单个任务的 Spring 服务。
 * <p>
 * 与 {@link SubAgentDispatchTool}（包装固定子 Agent 给 LLM 调用）不同，
 * 本服务面向运行期规划出的任务列表：从 AgentCatalog 查找任务指定的子 Agent，
 * 透传父会话绑定的 SSH 终端会话（ThreadLocal），带超时执行并回写任务状态。
 * 编排器（DynamicAgentOrchestrator）通过本服务完成每个 DynamicTask 的执行。
 */
@Slf4j
@Service
public class SubAgentDispatchService {

    private final AgentCatalog agentCatalog;
    private final CustomRunnerFactory runnerFactory;
    private final Executor executor;
    /** 轮次控制服务：父会话取消时子 Agent 不再启动、正在跑的那轮立刻停下 */
    private final ITurnControlService turnControlService;

    public SubAgentDispatchService(AgentCatalog agentCatalog,
                                   CustomRunnerFactory runnerFactory,
                                   Executor executor,
                                   ITurnControlService turnControlService) {
        this.agentCatalog = agentCatalog;
        this.runnerFactory = runnerFactory;
        this.executor = executor;
        this.turnControlService = turnControlService;
    }

    /**
     * 重试退避间隔上限（秒），指数退避 2^n 到此封顶
     */
    private static final long MAX_BACKOFF_SECONDS = 30;

    /**
     * 并发派发一批任务（无依赖编排的简单批量场景）。
     * 每个任务提交到线程池执行，全部完成后汇总：tasks（含状态/结果）与 allSucceeded。
     */
    public Map<String, Object> dispatch(AgentExecutionContext context, List<DynamicTask> tasks) {
        Map<String, Object> response = new LinkedHashMap<>();
        Semaphore concurrency = new Semaphore(Math.max(1, tasks.size()));

        List<CompletableFuture<Void>> futures = tasks.stream()
                .map(task -> CompletableFuture.runAsync(() -> {
                    try {
                        concurrency.acquire();
                        execute(context, task);
                    } catch (Exception exception) {
                        task.setStatus(TaskStatus.FAILED);
                        task.setError(exception.getMessage());
                    } finally {
                        concurrency.release();
                    }
                }, executor))
                .toList();

        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
        response.put("tasks", tasks);
        response.put("allSucceeded", tasks.stream().allMatch(task -> task.getStatus() == TaskStatus.COMPLETED));
        return response;
    }

    /**
     * 执行单个任务并原地更新任务状态（含失败重试）：
     * <ol>
     *   <li>置为 RUNNING，从 AgentCatalog 查找子 Agent（先按父 Agent 精确匹配，再全局兜底），找不到直接置 FAILED（确定性错误，不重试）</li>
     *   <li>按 maxRetries（默认 0）循环尝试：每次以独立会话运行子 Agent，按任务超时时间（默认 120 秒）阻塞等待</li>
     *   <li>成功则回写 result 并置 COMPLETED；执行期异常按 2^n 秒指数退避（上限 30 秒）后重试，重试耗尽置 FAILED</li>
     *   <li>回写 attempts（实际尝试次数），finally 中清理 ThreadLocal，避免线程池复用导致的会话串扰</li>
     * </ol>
     */
    public void execute(AgentExecutionContext context, DynamicTask task) {
        task.setStatus(TaskStatus.RUNNING);
        String invocationId = UUID.randomUUID().toString();
        BaseAgent agent = agentCatalog.find(context.getAgentId(), task.getAgentName())
                .or(() -> agentCatalog.findByName(task.getAgentName()))
                .orElse(null);

        if (agent == null) {
            task.setStatus(TaskStatus.FAILED);
            task.setError("agent not found: " + task.getAgentName());
            return;
        }

        // 最大尝试次数 = 首次执行 + 重试次数；maxRetries 做下限保护，避免 LLM 传负数
        int maxAttempts = 1 + Math.max(0, task.getMaxRetries() == null ? 0 : task.getMaxRetries());
        /** 本轮绑定的子会话 id，finally 里解绑，避免映射表无限增长 */
        String[] boundSubSession = new String[1];
        try {
            if (context.getTerminalSessionId() != null) {
                SshExecuteAdkTool.setCurrentTerminalSession(context.getTerminalSessionId());
            }
            for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                /*
                 * 父会话被取消：子 Agent 不再启动（下一轮重试也没意义）。
                 * 正在跑的那一轮由取消信号（ITurnControlService）的父子关联在工具层中断。
                 */
                if (turnControlService.isCancelled(context.getParentSessionId())) {
                    task.setStatus(TaskStatus.FAILED);
                    task.setError("cancelled by user");
                    log.info("父会话已取消，停止派发子Agent | agent={} | task={}", task.getAgentName(), task.getTaskId());
                    return;
                }
                task.setAttempts(attempt);
                try {
                    Runner runner = runnerFactory.create(agent, agent.name(), List.of());
                    Content content = Content.fromParts(Part.fromText(task.getRequest()));
                    RunConfig runConfig = RunConfig.builder().autoCreateSession(true).build();

                    /*
                     * 子 Agent 的 Runner 跑在线程池上，ThreadLocal 不可靠：
                     * 把父会话的终端会话绑到「子会话 id」上，子 Agent 内部的 executeCommand 才拿得到；
                     * 同时把它的 function_call / function_response 转发回父会话 SSE，
                     * 前端「执行过程」里才看得到真实工具调用。
                     */
                    /*
                     * 子会话继承父会话的终端绑定与取消信号：
                     * 父会话取消时，子 Agent 里正在执行的命令也会在 100ms 内停下。
                     */
                    String subSessionId = "subagent-" + invocationId + "-" + attempt;
                    turnControlService.linkChild(subSessionId, context.getParentSessionId());
                    if (context.getTerminalSessionId() != null) {
                        SshExecuteAdkTool.bindSession(subSessionId, context.getTerminalSessionId());
                        boundSubSession[0] = subSessionId;
                    }

                    boolean[] streamCancelled = new boolean[1];
                    List<Event> events = runner.runAsync("subagent-user", subSessionId, content, runConfig)
                            .doOnNext(event -> ToolEventBus.forwardEvent(context.getParentSessionId(), event))
                            /*
                             * 用户点「停止」时子 Agent 的模型流要立刻断：takeWhile 返回 false 会
                             * dispose 上游，ADK 不再产出新事件、不再发起下一次工具调用。
                             * 否则前端已显示「已终止」，服务器上子 Agent 还在逐字思考。
                             */
                            .takeWhile(event -> {
                                boolean cancelled = turnControlService.isCancelled(subSessionId);
                                if (cancelled) {
                                    streamCancelled[0] = true;
                                }
                                return !cancelled;
                            })
                            .timeout(Optional.ofNullable(task.getTimeoutSeconds()).orElse(120), TimeUnit.SECONDS)
                            .toList()
                            .blockingGet();

                    if (streamCancelled[0] || turnControlService.isCancelled(subSessionId)) {
                        task.setStatus(TaskStatus.FAILED);
                        task.setError("cancelled by user");
                        log.info("子Agent被用户中止 | agent={} | task={}", task.getAgentName(), task.getTaskId());
                        return;
                    }
                    task.setResult(toResult(events));
                    task.setStatus(TaskStatus.COMPLETED);
                    return;
                } catch (Exception e) {
                    if (attempt < maxAttempts) {
                        long backoff = Math.min(MAX_BACKOFF_SECONDS, 1L << Math.min(attempt, 5));
                        log.warn("子Agent执行失败，{}秒后重试 | agent={} | task={} | attempt={}/{} | error={}",
                                backoff, task.getAgentName(), task.getTaskId(), attempt, maxAttempts, e.getMessage());
                        sleepQuietly(backoff);
                    } else {
                        task.setStatus(TaskStatus.FAILED);
                        task.setError("attempts=" + attempt + " | " + e.getMessage());
                        log.error("子Agent执行失败（重试耗尽） | agent={} | task={} | attempts={}", task.getAgentName(), task.getTaskId(), attempt, e);
                    }
                }
            }
        } finally {
            if (boundSubSession[0] != null) {
                SshExecuteAdkTool.unbindSession(boundSubSession[0]);
                turnControlService.unlinkChild(boundSubSession[0]);
            }
            SshExecuteAdkTool.clearCurrentTerminalSession();
        }

    }

    /**
     * 退避等待：被中断时恢复中断标记并直接返回（任务让位给外层超时/取消语义）
     */
    private void sleepQuietly(long seconds) {
        try {
            Thread.sleep(seconds * 1000);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 拼接事件中全部文本片段作为任务执行结果（取空时返回空串）
     */
    private String toResult(List<Event> events) {
        /*
         * 从后往前找「最后一条纯文本事件」：
         * 子 Agent 的最后一帧可能是 function_response（结构化），直接取它的 text 会得到空串，
         * 甚至把 "Function Response: ..." 这种序列化文本带回父 Agent。
         */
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

}

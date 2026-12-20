package com.xiaolin.domain.agent.service.armory.matter.tools.dispatch;

import com.xiaolin.domain.agent.model.valobj.dynamic.AgentExecutionContext;
import com.xiaolin.domain.agent.model.valobj.dynamic.DynamicTaskPlan;
import com.google.adk.tools.BaseTool;
import com.google.adk.tools.ToolContext;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.genai.types.FunctionDeclaration;
import com.google.genai.types.Schema;
import com.xiaolin.domain.agent.service.armory.catalog.RuntimeAgentSessionCatalog;
import com.xiaolin.domain.agent.service.armory.matter.tools.orchestrator.DynamicAgentOrchestrator;
import com.xiaolin.domain.agent.service.armory.matter.tools.ssh.SshExecuteAdkTool;
import com.xiaolin.domain.agent.service.armory.matter.tools.utils.PlanParser;
import com.xiaolin.domain.agent.service.armory.matter.tools.utils.PlanValidator;
import com.xiaolin.domain.agent.service.armory.matter.tools.utils.PlannerAgentBuilder;
import io.reactivex.rxjava3.core.Single;
import lombok.extern.slf4j.Slf4j;
import com.xiaolin.domain.agent.model.valobj.LlmApiVO;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 动态规划派发工具 - "先规划、后派发"的全自动多 Agent 编排入口。
 * <p>
 * 主 Agent 感到任务复杂时调用本工具（只传用户请求），流程：
 * PlannerAgentBuilder 让独立规划器 LLM 输出 JSON 任务计划 →
 * PlanParser 解析、PlanValidator 校验 → 编排器按 DAG 并发执行 →
 * 返回汇总结果。与 BatchSubAgentDispatchTool 的区别在于：
 * 计划由专门的规划器生成，主 Agent 无需自行拆解任务列表。
 * <p>
 * 注：本工具在装配阶段创建（非 Spring 管理），构造时注入规划器与编排器等依赖。
 */
@Slf4j
public class DynamicPlanDispatchTool extends BaseTool {

    private final PlannerAgentBuilder plannerAgentBuilder;
    private final DynamicAgentOrchestrator orchestrator;
    private final PlanParser planParser;
    private final PlanValidator planValidator;
    private final LlmApiVO llmApi;
    private final String modelName;
    private final List<String> allowedAgents;
    /** 会话 → 运行时智能体 ID 映射（用于按运行时 ID 精确查找当前用户的子 Agent） */
    private final RuntimeAgentSessionCatalog runtimeAgentSessionCatalog;

    public DynamicPlanDispatchTool(PlannerAgentBuilder plannerAgentBuilder,
                                   DynamicAgentOrchestrator orchestrator,
                                   PlanParser planParser,
                                   PlanValidator planValidator,
                                   LlmApiVO llmApi,
                                   String modelName,
                                   List<String> allowedAgents,
                                   RuntimeAgentSessionCatalog runtimeAgentSessionCatalog) {
        super("planAndDispatchSubAgents", "根据用户任务复杂度规划并派发多个子Agent");
        this.plannerAgentBuilder = plannerAgentBuilder;
        this.orchestrator = orchestrator;
        this.planParser = planParser;
        this.planValidator = planValidator;
        this.llmApi = llmApi;
        this.modelName = modelName;
        this.allowedAgents = List.copyOf(allowedAgents);
        this.runtimeAgentSessionCatalog = runtimeAgentSessionCatalog;
    }

    /**
     * 声明工具的函数签名：入参仅一个必填字符串 request（用户原始任务描述）。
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
     * 规划 + 派发完整流程：规划器生成计划 JSON → 解析/校验 →
     * 构建执行上下文（透传终端会话）→ 编排器执行 → 返回 {success, tasks, allSucceeded}。
     * 任何环节失败都返回 {success:false, error:...}，不向上抛异常。
     */
    @Override
    public Single<Map<String, Object>> runAsync(Map<String, Object> args, ToolContext toolContext) {
        String request = String.valueOf(args.getOrDefault("request", ""));
        // 没有终端会话时直接挡回：规划出来的任务全都执行不了，只会无限重试
        if (!SshExecuteAdkTool.hasTerminalSession(toolContext)) {
            return Single.just(ImmutableMap.of("success", false,
                    "error", "当前没有已连接的 SSH 终端会话，无法执行任何命令。请直接告知用户先连接服务器终端，不要重复派发。"));
        }
        try {
            // 1. 由独立规划器 LLM 生成 JSON 任务计划
            String planJson = plannerAgentBuilder.plan(llmApi, modelName, request, allowedAgents);

            // 2. 解析（含白名单/非空校验）并做结构与依赖校验
            DynamicTaskPlan plan = planParser.parse(planJson, allowedAgents);

            planValidator.validate(plan, 10);

            // 3. 构建执行上下文：透传父会话绑定的 SSH 终端会话
            // toolContext 可能为 null（如 LLM 直接触发工具调用而未经过完整 Runner 会话），需兜底
            // 父 Agent 用运行时智能体 ID（会话 → 运行时 ID 映射），多用户下才能精确命中当前用户的子 Agent 分组
            String parentSessionId = toolContext != null ? toolContext.sessionId() : null;
            String runtimeAgentId = runtimeAgentSessionCatalog == null ? null : runtimeAgentSessionCatalog.get(parentSessionId);
            AgentExecutionContext context = AgentExecutionContext.builder()
                    .userId(toolContext != null ? toolContext.userId() : "unknown")
                    .agentId(runtimeAgentId != null ? runtimeAgentId
                            : (toolContext != null ? toolContext.agentName() : "unknown"))
                    .parentSessionId(toolContext != null ? toolContext.sessionId() : "unknown")
                    /*
                     * 注意：工具跑在 ADK 的响应式线程上，ThreadLocal 里没有终端会话，
                     * 必须走 resolveTerminalSessionId（ThreadLocal → sessionId 映射兜底）。
                     */
                    .terminalSessionId(SshExecuteAdkTool.resolveTerminalSessionId(toolContext))
                    .build();

            // 4. 交给编排器按 DAG 并发执行
            Map<String, Object> result = orchestrator.execute(context, plan);
            result.put("success", result.get("allSucceeded"));
            return Single.just(result);
        } catch (Exception exception) {
            log.error("动态规划派发失败", exception);
            return Single.just(ImmutableMap.of(
                    "success", false,
                    "error", String.valueOf(exception.getMessage())));
        }
    }
}

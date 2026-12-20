package com.xiaolin.domain.agent.service.armory.node;

import cn.bugstack.wrench.design.framework.tree.StrategyHandler;
import com.google.adk.agents.BaseAgent;
import com.google.adk.agents.LlmAgent;
import com.google.adk.models.springai.SpringAI;
import com.xiaolin.domain.agent.model.entity.ArmoryCommandEntity;
import com.xiaolin.domain.agent.model.valobj.properties.AiAgentConfigTableVO;
import com.xiaolin.domain.agent.model.valobj.AiAgentRegisterVO;
import com.xiaolin.domain.agent.service.ITurnControlService;
import com.xiaolin.domain.agent.service.armory.AbstractArmorySupport;
import com.xiaolin.domain.agent.service.armory.catalog.RuntimeAgentSessionCatalog;
import com.xiaolin.domain.agent.service.armory.factory.DefaultArmoryFactory;
import com.xiaolin.domain.agent.service.armory.matter.custom4adk.factory.CustomRunnerFactory;
import com.xiaolin.domain.agent.service.armory.matter.tools.dispatch.BatchSubAgentDispatchTool;
import com.xiaolin.domain.agent.service.armory.matter.tools.dispatch.DynamicPlanDispatchTool;
import com.xiaolin.domain.agent.service.armory.matter.tools.dispatch.SubAgentDispatchTool;
import com.xiaolin.domain.agent.service.armory.matter.tools.orchestrator.DynamicAgentOrchestrator;
import com.xiaolin.domain.agent.service.armory.matter.tools.utils.PlanParser;
import com.xiaolin.domain.agent.service.armory.matter.tools.utils.PlanValidator;
import com.xiaolin.domain.agent.service.armory.matter.tools.utils.PlannerAgentBuilder;
import jakarta.annotation.Resource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.stereotype.Service;

/**
 * @Author xiaolin
 * @description 子智能体装配节点
 * @create 2026/11/26 14:40
 */

@Slf4j
@Service
public class SubAgentNode extends AbstractArmorySupport {

    @Resource
    private AgentWorkflowNode agentWorkflowNode;

    @Resource
    private CustomRunnerFactory customRunnerFactory;

    @Resource
    private DynamicAgentOrchestrator dynamicAgentOrchestrator;

    @Resource
    private RuntimeAgentSessionCatalog runtimeAgentSessionCatalog;

    @Resource
    private PlannerAgentBuilder plannerAgentBuilder;

    @Resource
    private PlanParser planParser;

    @Resource
    private PlanValidator planValidator;

    @Resource
    private ITurnControlService turnControlService;

    @Override
    protected AiAgentRegisterVO doApply(ArmoryCommandEntity requestParameter, DefaultArmoryFactory.DynamicContext dynamicContext) throws Exception {
        log.info("Ai Agent 装配操作 - SubAgentNode");

        Map<String, BaseAgent> agentGroup = dynamicContext.getAgentGroup();
        ChatModel chatModel = dynamicContext.getChatModel();

        AiAgentConfigTableVO aiAgentConfigTableVO = requestParameter.getAiAgentConfigTableVO();
        List<AiAgentConfigTableVO.Module.Agent> agents = aiAgentConfigTableVO.getModule().getAgents();
        String modelName = aiAgentConfigTableVO.getModule().getChatModel().getModel();

        for (AiAgentConfigTableVO.Module.Agent agentConfig : agents) {
            // 未声明 subAgents 的 Agent 不需要派发能力，跳过重建
            List<String> subAgentNames = agentConfig.getSubAgents();
            if (subAgentNames == null || subAgentNames.isEmpty()) {
                continue;
            }

            List<Object> adkTools = new ArrayList<>();

            // 为每个声明的子 Agent 构建单独派发工具（工具名即子 Agent 名，LLM 可直接点名调用）
            for (String subAgentName : subAgentNames) {
                BaseAgent subAgent = agentGroup.get(subAgentName);
                if (subAgent == null) {
                    throw new IllegalArgumentException(
                            "子智能体配置不存在，请检查智能体配置");
                }
                adkTools.add(new SubAgentDispatchTool(subAgent, customRunnerFactory, turnControlService));
            }

            // 批量派发工具：主 Agent 自行拆解任务列表并发派发
            adkTools.add(new BatchSubAgentDispatchTool(
                    agents.stream().map(AiAgentConfigTableVO.Module.Agent::getName).toList(),
                    dynamicAgentOrchestrator,
                    runtimeAgentSessionCatalog));

            // 动态规划派发工具：由独立规划器 LLM 生成任务计划后派发
            adkTools.add(new DynamicPlanDispatchTool(
                    plannerAgentBuilder,
                    dynamicAgentOrchestrator,
                    planParser,
                    planValidator,
                    dynamicContext.getLlmApi(),
                    modelName,
                    agents.stream().map(AiAgentConfigTableVO.Module.Agent::getName).toList(),
                    runtimeAgentSessionCatalog));

            // 和前面node节点里一样，创建智能体
            LlmAgent parentAgent = LlmAgent.builder()
                    .name(agentConfig.getName())
                    .description(agentConfig.getDescription())
                    .model(new SpringAI(chatModel, modelName))
                    .instruction(agentConfig.getInstruction())
                    .outputKey(agentConfig.getOutputKey())
                    .tools(adkTools)
                    .build();

            // map键重覆盖，天然去掉父智能体的tool
            agentGroup.put(agentConfig.getName(), parentAgent);
        }
        return router(requestParameter, dynamicContext);
    }

    @Override
    public StrategyHandler<ArmoryCommandEntity, DefaultArmoryFactory.DynamicContext, AiAgentRegisterVO> get(ArmoryCommandEntity armoryCommandEntity, DefaultArmoryFactory.DynamicContext dynamicContext) throws Exception {
        return agentWorkflowNode;
    }
}

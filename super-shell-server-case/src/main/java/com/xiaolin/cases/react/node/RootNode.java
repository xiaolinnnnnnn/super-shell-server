package com.xiaolin.cases.react.node;

import cn.bugstack.wrench.design.framework.tree.StrategyHandler;
import com.xiaolin.api.dto.ChatRequestDTO;
import com.xiaolin.api.dto.ReActResultDTO;
import com.xiaolin.cases.react.AbstractAgentReActSupport;
import com.xiaolin.cases.react.factory.DefaultReActFactory;
import com.xiaolin.cases.react.utils.TerminalSessionBinder;
import com.xiaolin.domain.agent.model.entity.AgentConfigEntity;
import com.xiaolin.domain.agent.model.entity.ChatMessageEntity;
import com.xiaolin.domain.agent.model.valobj.AgentConstants;
import com.xiaolin.domain.agent.service.ILongTermMemoryService;
import com.xiaolin.domain.agent.service.armory.catalog.RuntimeAgentSessionCatalog;
import com.xiaolin.domain.agent.service.IAgentConfigService;
import com.xiaolin.domain.agent.service.IDynamicAgentRegistry;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import jakarta.annotation.Resource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

/**
 * ReAct Root Node（根节点）
 *
 * <p>职责：
 * 1. 从 ChatRequestDTO 提取会话参数
 * 2. 初始化 DynamicContext
 * 3. 绑定终端会话 ID（ThreadLocal 和 Session 映射双重绑定）
 * 4. 路由到 AiCallNode
 *
 * <p>节点链：
 * <pre>
 * RootNode → AiCallNode ─(有工具)→ ToolCallNode ─(有未执行工具)→ AiCallNode
 *                  |                     |
 *                  |                    └────（无未执行工具）→ LoopDecisionNode → UserFeedbackNode
 *                  ──（无工具，本轮结束）──→ LoopDecisionNode → UserFeedbackNode
 * </pre>
 * 回环只在「工具调用没有结果」时发生
 *
 * @author xiaolin
 */
@Slf4j
@Component("reactRootNode")
public class RootNode extends AbstractAgentReActSupport {

    @Resource
    private AICallNode aiCallNode;

    @Resource
    private ILongTermMemoryService longTermMemoryService;

    @Resource
    private TerminalSessionBinder terminalSessionBinder;

    @Resource
    private IAgentConfigService agentConfigService;

    @Resource
    private IDynamicAgentRegistry dynamicAgentRegistry;

    @Resource
    private RuntimeAgentSessionCatalog runtimeAgentSessionCatalog;

    /**
     * 默认最大步数。
     *
     * <p>护栏而非目标值：ADK 一次 {@code runAsync} 已是完整 ReAct 循环，外侧ReAct正常轮次只有 1 步；
     * 只有「工具调用没有结果」才会回环。这里留 50 是为了极端情况（ADK 触顶 maxLlmCalls)
     */
    private static final int DEFAULT_MAX_STEPS = 50;

    /** 整轮工具调用总上限 */
    private static final int DEFAULT_MAX_TOOL_CALLS = 200;

    /** 单步工具调用上限：一个模型回合狂刷工具时立刻停止回环 */
    private static final int DEFAULT_MAX_TOOL_CALLS_PER_STEP = 10;

    @Override
    protected ReActResultDTO doApply(ChatRequestDTO requestParameter, DefaultReActFactory.DynamicContext dynamicContext) throws Exception {
        log.info("ReAct RootNode - 初始化上下文");

        // 1. 提取会话参数（userId 来自登录态，由用例层写入动态上下文）
        String sessionId = requestParameter.getSessionId();
        String userId = dynamicContext.getUserId();
        String sourceAgentId = StringUtils.defaultIfBlank(requestParameter.getAgentId(), AgentConstants.BUILTIN_AGENT_ID);
        String terminalSessionId = requestParameter.getTerminalSessionId();
        String message = requestParameter.getMessage();

        // 1.1 解析当前用户绑定的模型并取得运行时智能体（未配置模型抛 E0004）
        AgentConfigEntity agentConfig = agentConfigService.getConfig(userId, sourceAgentId);
        if (agentConfig.getModelConfigId() == null) {
            throw new AppException(ResponseCode.E0004.getCode(), ResponseCode.E0004.getInfo());
        }
        String runtimeAgentId = dynamicAgentRegistry.registerAgentForUserModel(
                userId, sourceAgentId, agentConfig.getModelConfigId());
        // 记录本轮会话对应的运行时智能体，供派发类工具按运行时 ID 精确查找子 Agent
        runtimeAgentSessionCatalog.bind(sessionId, runtimeAgentId);

        // 2. 解析终端会话：优先取入参，缺省时回退到会话绑定（支持同会话多轮复用）。
        // 三处绑定（ReAct 映射 / ThreadLocal / ADK 工具侧）由 Binder 统一完成。
        String effectiveTerminalSessionId = terminalSessionBinder.bindInitial(userId, sessionId, terminalSessionId);

        // 3. 初始化上下文：agentId 用运行时 ID（取装配产物），sourceAgentId 用模板 ID（会话元数据 / 事件 author）
        dynamicContext.setSessionId(sessionId);
        dynamicContext.setUserId(userId);
        dynamicContext.setSourceAgentId(sourceAgentId);
        dynamicContext.setAgentId(runtimeAgentId);
        dynamicContext.setModelConfigId(agentConfig.getModelConfigId());
        dynamicContext.setTerminalSessionId(effectiveTerminalSessionId);
        
        // 记录首轮最干净的原始任务，防止在长对话或前缀注入后被污染
        dynamicContext.setOriginalUserTask(message);

        // 从 DB 加载最近 50 条历史消息，恢复对话上下文。
        List<Map<String, Object>> history = new ArrayList<>();

        List<ChatMessageEntity> recentMessages = longTermMemoryService.getRecentMessages(sessionId, 50);
        for (ChatMessageEntity msg : recentMessages) {
            Map<String, Object> map = new HashMap<>();
            map.put("role", msg.getRole());
            map.put("content", msg.getContent() != null ? msg.getContent() : "");
            // tool 消息需要补全 tool_call_id 和 name，供 ADK 框架正确关联
            if ("tool".equals(msg.getRole()) && msg.getToolCallId() != null) {
                map.put("tool_call_id", msg.getToolCallId());
                map.put("name", msg.getToolName());
            }
            history.add(map);
        }
        dynamicContext.setMessageHistory(history);
        dynamicContext.setCurrentToolCalls(new ArrayList<>());
        dynamicContext.setCurrentToolResults(new ArrayList<>());
        dynamicContext.setCurrentStep(new AtomicInteger(0));
        dynamicContext.setMaxSteps(DEFAULT_MAX_STEPS);
        dynamicContext.setMaxToolCalls(DEFAULT_MAX_TOOL_CALLS);
        dynamicContext.setMaxToolCallsPerStep(DEFAULT_MAX_TOOL_CALLS_PER_STEP);
        // 终止原因只在每轮开始时归零
        dynamicContext.setStopReason(null);
        dynamicContext.setErrorMessage(null);

        // 4. 初始化结果 DTO
        ReActResultDTO result = ReActResultDTO.builder()
                .totalSteps(0)
                .totalToolCalls(0)
                .maxStepsReached(false)
                .userStopped(false)
                .idleTimeout(false)
                .build();
        dynamicContext.setResult(result);

        // 5. 追加用户消息到历史
        dynamicContext.appendUserMessage(message);

        log.info("ReAct RootNode - 初始化完成 sessionId={}, userId={}, agentId={}, terminalSessionId={}",
                sessionId, userId, runtimeAgentId, dynamicContext.getTerminalSessionId());

        // 6. 路由到 AI 调用节点
        return router(requestParameter, dynamicContext);
    }

    @Override
    public StrategyHandler<ChatRequestDTO, DefaultReActFactory.DynamicContext, ReActResultDTO> get(
            ChatRequestDTO requestParameter,
            DefaultReActFactory.DynamicContext dynamicContext) throws Exception {
        return aiCallNode;
    }

}

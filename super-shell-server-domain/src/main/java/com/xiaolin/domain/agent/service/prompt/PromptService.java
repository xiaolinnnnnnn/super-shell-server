package com.xiaolin.domain.agent.service.prompt;

import com.xiaolin.domain.agent.adapter.repository.IChatHistoryRepository;
import com.xiaolin.domain.agent.model.entity.AgentConfigEntity;
import com.xiaolin.domain.agent.model.entity.ChatMessageEntity;
import com.xiaolin.domain.agent.model.entity.ChatSessionEntity;
import com.xiaolin.domain.agent.model.valobj.AgentConstants;
import com.xiaolin.domain.agent.model.valobj.AiAgentRegisterVO;
import com.xiaolin.domain.agent.model.valobj.intent.IntentResultVO;
import com.xiaolin.domain.agent.model.valobj.prompt.PromptContextVO;
import com.xiaolin.domain.agent.service.IAgentConfigService;
import com.xiaolin.domain.agent.service.IChatContextService;
import com.xiaolin.domain.agent.service.IChatService;
import com.xiaolin.domain.agent.service.IDynamicAgentRegistry;
import com.xiaolin.domain.agent.service.IIntentService;
import com.xiaolin.domain.agent.service.ILongTermMemoryService;
import com.xiaolin.domain.agent.service.IPromptService;
import com.xiaolin.domain.agent.service.armory.factory.DefaultArmoryFactory;
import com.xiaolin.domain.agent.service.prompt.dynamic.DynamicPromptBuilder;
import com.xiaolin.domain.agent.service.prompt.dynamic.MilestoneTracker;
import com.xiaolin.domain.shell.service.ISshTerminalService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import org.apache.commons.lang3.StringUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 提示词服务
 * <p>
 * 组合 DynamicPromptBuilder、MilestoneTracker、IChatContextService，
 * 向 case 层提供统一的提示词领域能力。
 * <p>
 * 上下文采集（环境/任务/里程碑/工具摘要）已下沉到 IChatContextService 的
 * Provider 体系，本类只负责组装前缀并拼接到用户消息。
 *
 * @author xiaolin
 */
@Slf4j
@Service
public class PromptService implements IPromptService {

    /** 参与上下文构建的最近历史消息条数（与 RootNode 保持一致） */
    private static final int HISTORY_LIMIT = 50;
    /** 消息历史 token 预算（与 AICallNode 保持一致） */
    private static final int HISTORY_TOKEN_BUDGET = 8000;

    /** 动态提示词构建器——负责组装结构化消息前缀（环境/命令/里程碑/工具摘要/任务） */
    @Resource
    private DynamicPromptBuilder dynamicPromptBuilder;

    /** 里程碑追踪器——检测并缓存用户纠偏、任务切换等关键事件，供动态 Prompt 引用 */
    @Resource
    private MilestoneTracker milestoneTracker;

    /** 上下文管理服务——聚合各 ContextProvider 输出，组装 PromptContextVO */
    @Resource
    private IChatContextService chatContextService;

    /** 提示词优化 Agent 执行服务 */
    @Resource
    private PromptEnhanceService promptEnhanceService;

    /** 意图识别服务——为增强后的提示词补充当前用户意图标签 */
    @Resource
    private IIntentService intentService;

    /** 长期记忆服务——读取会话最近消息作为提示词增强上下文 */
    @Resource
    private ILongTermMemoryService longTermMemoryService;

    /** 对话会话仓储——校验会话归属并读取智能体模板 ID */
    @Resource
    private IChatHistoryRepository chatHistoryRepository;

    /** 用户智能体配置服务——解析当前用户绑定的模型配置 */
    @Resource
    private IAgentConfigService agentConfigService;

    /** 动态智能体注册中心——按用户模型装配运行时智能体 */
    @Resource
    private IDynamicAgentRegistry dynamicAgentRegistry;

    /** 智能体装配工厂——获取已装配的运行时智能体 */
    @Resource
    private DefaultArmoryFactory defaultArmoryFactory;

    /** 会话管理服务——查询业务会话绑定的 SSH 终端会话 */
    @Resource
    private IChatService chatService;

    /** SSH 终端服务——校验终端会话归属当前用户 */
    @Resource
    private ISshTerminalService sshTerminalService;

    @Override
    public void detectAndRecordMilestone(String sessionId, String role, String content) {
        milestoneTracker.detectAndRecord(sessionId, role, content);
    }

    @Override
    public String buildEnrichedMessage(String userMessage, String sessionId, String userId, String terminalSessionId, List<String> recentCommands, List<Map<String, Object>> messageHistory) {
        // 向后兼容：无意图标签的重载，委托给带 intentLabel 的版本（传 null）
        return buildEnrichedMessage(userMessage, sessionId, userId, terminalSessionId, recentCommands, messageHistory, null);
    }

    @Override
    public String buildEnrichedMessage(String userMessage, String sessionId, String userId, String terminalSessionId, List<String> recentCommands, List<Map<String, Object>> messageHistory, String intentLabel) {
        // 意图标签流转：intentLabel → PromptContextVO.intentLabel → DynamicPromptBuilder 后缀
        PromptContextVO promptContextVO = chatContextService.buildPromptContext(sessionId, userId, terminalSessionId, messageHistory);
        promptContextVO.setRecentCommands(recentCommands);
        promptContextVO.setIntentLabel(intentLabel);

        String suffix = dynamicPromptBuilder.buildMessageSuffix(promptContextVO);
        if (suffix.isEmpty()) {
            return userMessage;
        }

        // 动态上下文放到用户消息后面，保证 system + 历史消息 + 用户原始消息这个前缀序列稳定，
        // 使 LLM Prompt Cache 能命中前面的稳定部分。动态后缀只影响末尾，不影响前缀 hash。
        return userMessage + "\n---\n" + suffix;
    }

    @Override
    public void clearMilestones(String sessionId) {
        milestoneTracker.clear(sessionId);
    }

    /**
     * AI增强用户原始提示词
     *
     * <p>复用当前用户智能体绑定的模型，结合会话历史、意图识别与 ContextProvider 上下文
     * 对原始提示词进行富化，再交给最小智能体输出优化后的提示词。
     */
    @Override
    public String enhancePrompt(String userId, String agentId, String sessionId, String prompt, String terminalSessionId) {
        if (StringUtils.isBlank(userId)) {
            throw new AppException(ResponseCode.E0401.getCode(), ResponseCode.E0401.getInfo());
        }
        String originalPrompt = StringUtils.trimToEmpty(prompt);
        if (StringUtils.isBlank(originalPrompt)) {
            throw new IllegalArgumentException("请先输入要优化的提示词");
        }

        /* 会话上下文容错：会话不存在或不属于当前用户时忽略会话上下文继续优化 */
        String effectiveSessionId = null;
        String sessionAgentId = null;
        if (StringUtils.isNotBlank(sessionId)) {
            ChatSessionEntity session = chatHistoryRepository.querySessionByIdAndUserId(sessionId, userId);
            if (session != null) {
                effectiveSessionId = session.getId();
                sessionAgentId = session.getAgentId();
            } else {
                log.warn("提示词增强忽略无效会话上下文 sessionId={} userId={}", sessionId, userId);
            }
        }

        String sourceAgentId = StringUtils.defaultIfBlank(agentId, sessionAgentId);
        AiAgentRegisterVO register = resolveRegister(userId, sourceAgentId);

        /* 终端上下文：优先使用请求参数，缺省回退会话绑定关系，并校验归属当前用户 */
        String candidateTerminalId = terminalSessionId;
        if (StringUtils.isBlank(candidateTerminalId) && StringUtils.isNotBlank(effectiveSessionId)) {
            candidateTerminalId = chatService.getTerminalSession(effectiveSessionId).orElse(null);
        }
        String effectiveTerminalId = resolveTerminalSessionId(userId, candidateTerminalId);

        String enrichedPrompt = enrichPrompt(
                register, userId, effectiveSessionId, effectiveTerminalId, originalPrompt);
        return promptEnhanceService.enhance(register, userId, effectiveSessionId, enrichedPrompt);
    }

    /** 按用户选择的模板解析已装配的运行时智能体；未配置模型抛 E0004 */
    private AiAgentRegisterVO resolveRegister(String userId, String agentId) {
        String sourceAgentId = StringUtils.defaultIfBlank(agentId, AgentConstants.BUILTIN_AGENT_ID);
        AgentConfigEntity config = agentConfigService.getConfig(userId, sourceAgentId);
        if (config.getModelConfigId() == null) {
            throw new AppException(ResponseCode.E0004.getCode(), ResponseCode.E0004.getInfo());
        }
        String runtimeAgentId = dynamicAgentRegistry.registerAgentForUserModel(
                userId, sourceAgentId, config.getModelConfigId());
        return defaultArmoryFactory.getAiAgentRegisterVO(runtimeAgentId);
    }

    /**
     * 富化原始提示词：复用主对话同一套上下文链路，通过 {@link #buildEnrichedMessage} 与
     * {@link DynamicPromptBuilder} 组装环境、任务、里程碑、工具摘要、长期记忆与意图标签。
     *
     * <p>上下文构建失败时降级为仅优化原始提示词，避免因非核心上下文异常导致能力不可用。
     */
    private String enrichPrompt(AiAgentRegisterVO register, String userId, String sessionId,
                                String terminalSessionId, String originalPrompt) {
        /* 无真实会话时使用临时会话 ID，仍可复用意图识别与无历史依赖的上下文提供者 */
        String contextSessionId = StringUtils.defaultIfBlank(
                sessionId, "prompt-enhance-" + UUID.randomUUID());

        List<Map<String, Object>> history = new ArrayList<>();
        if (StringUtils.isNotBlank(sessionId)) {
            List<ChatMessageEntity> recent = longTermMemoryService.getRecentMessages(sessionId, HISTORY_LIMIT);
            if (recent != null) {
                for (ChatMessageEntity message : recent) {
                    Map<String, Object> item = new HashMap<>();
                    item.put("role", message.getRole());
                    item.put("content", message.getContent() != null ? message.getContent() : "");
                    if ("tool".equals(message.getRole()) && message.getToolCallId() != null) {
                        item.put("tool_call_id", message.getToolCallId());
                        item.put("name", message.getToolName());
                    }
                    history.add(item);
                }
            }
        }
        /* 与 RootNode 一致：当前待优化提示词也作为本轮 user 消息参与上下文采集 */
        Map<String, Object> current = new HashMap<>();
        current.put("role", "user");
        current.put("content", originalPrompt);
        history.add(current);

        String intentLabel = classifyIntentLabel(register, contextSessionId, userId, originalPrompt);

        try {
            List<Map<String, Object>> trimmed = chatContextService.trimHistory(history, HISTORY_TOKEN_BUDGET);
            return buildEnrichedMessage(
                    originalPrompt,
                    contextSessionId,
                    userId,
                    terminalSessionId,
                    List.of(),
                    trimmed,
                    intentLabel);
        } catch (Exception e) {
            log.warn("构建提示词上下文失败，降级为仅优化原始提示词 sessionId={} error={}",
                    sessionId, e.getMessage());
            return originalPrompt;
        }
    }

    /** 复用现有意图识别链路；识别失败不影响提示词优化 */
    private String classifyIntentLabel(AiAgentRegisterVO register, String contextSessionId,
                                       String userId, String originalPrompt) {
        try {
            IntentResultVO intentResult = intentService.classify(
                    contextSessionId,
                    userId,
                    originalPrompt,
                    register.getLlmApi(),
                    register.getChatModelName());
            if (intentResult != null && intentResult.getIntent() != null) {
                return intentResult.getIntent().name();
            }
        } catch (Exception e) {
            log.warn("提示词优化前意图识别失败，跳过意图标签 error={}", e.getMessage());
        }
        return null;
    }

    /** 校验终端会话归属当前用户；不可用或不归属时忽略终端上下文 */
    private String resolveTerminalSessionId(String userId, String terminalSessionId) {
        if (StringUtils.isBlank(terminalSessionId) || StringUtils.isBlank(userId)) {
            return null;
        }
        try {
            sshTerminalService.getTerminalSession(userId, terminalSessionId);
            return terminalSessionId;
        } catch (Exception e) {
            log.warn("提示词优化忽略不可用终端上下文 userId={} terminalSessionId={} error={}",
                    userId, terminalSessionId, e.getMessage());
            return null;
        }
    }

}

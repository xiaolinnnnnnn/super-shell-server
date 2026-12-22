package com.xiaolin.domain.agent.service.chat;

import com.google.adk.events.Event;
import com.google.adk.runner.Runner;
import com.google.adk.sessions.BaseSessionService;
import com.google.adk.sessions.Session;
import com.google.genai.types.Content;
import com.google.genai.types.Part;
import com.xiaolin.domain.agent.adapter.repository.IChatHistoryRepository;
import com.xiaolin.domain.agent.model.entity.AgentConfigEntity;
import com.xiaolin.domain.agent.model.entity.ChatCommandEntity;
import com.xiaolin.domain.agent.model.entity.ChatMessageEntity;
import com.xiaolin.domain.agent.model.entity.ChatSessionEntity;
import com.xiaolin.domain.agent.model.valobj.AgentConstants;
import com.xiaolin.domain.agent.model.valobj.properties.AiAgentConfigTableVO;
import com.xiaolin.domain.agent.model.valobj.AiAgentRegisterVO;
import com.xiaolin.domain.agent.model.valobj.dynamic.AgentExecutionContext;
import com.xiaolin.domain.agent.model.valobj.properties.AiAgentAutoConfigProperties;
import com.xiaolin.domain.agent.service.IChatService;
import com.xiaolin.domain.agent.service.ITurnControlService;
import com.xiaolin.domain.agent.service.armory.factory.DefaultArmoryFactory;
import com.xiaolin.domain.agent.service.armory.catalog.RuntimeAgentSessionCatalog;
import com.xiaolin.domain.agent.service.armory.matter.tools.ssh.SshExecuteAdkTool;
import com.xiaolin.domain.agent.service.armory.utils.eventbus.ToolEventBus;
import com.xiaolin.domain.agent.service.context.provider.impl.ToolResultProvider;
import com.xiaolin.domain.agent.service.IAgentConfigService;
import com.xiaolin.domain.agent.service.IDynamicAgentRegistry;
import com.xiaolin.domain.agent.service.intent.ContextTracker;
import com.xiaolin.domain.agent.service.prompt.dynamic.MilestoneTracker;
import com.xiaolin.domain.agent.service.turn.TurnSessionService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import io.reactivex.rxjava3.core.Flowable;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 对话与会话管理领域服务实现
 *
 * @author xiaolin
 */
@Slf4j
@Service
public class ChatService implements IChatService {

    @Resource
    private DefaultArmoryFactory defaultArmoryFactory;

    @Resource
    private AiAgentAutoConfigProperties aiAgentAutoConfigProperties;

    @Resource
    private IChatHistoryRepository chatHistoryRepository;

    @Resource
    private IAgentConfigService agentConfigService;

    @Resource
    private IDynamicAgentRegistry dynamicAgentRegistry;

    @Resource
    private BaseSessionService adkSessionService;

    @Resource
    private RuntimeAgentSessionCatalog runtimeAgentSessionCatalog;

    @Resource
    private TurnSessionService turnSessionService;

    @Resource
    private ITurnControlService turnControlService;

    @Resource
    private ContextTracker contextTracker;

    @Resource
    private MilestoneTracker milestoneTracker;

    @Resource
    private ToolResultProvider toolResultProvider;

    /** 业务会话 ID -> SSH 终端会话 ID 绑定关系，用于派发子 Agent 时透传终端上下文 */
    private final Map<String, String> sessionTerminalContext = new ConcurrentHashMap<>();

    @Override
    public List<AiAgentConfigTableVO.Agent> queryAiAgentConfigList() {
        Map<String, AiAgentConfigTableVO> tables = aiAgentAutoConfigProperties.getTables();

        List<AiAgentConfigTableVO.Agent> agentList = new ArrayList<>();
        if (null != tables) {
            for (AiAgentConfigTableVO vo : tables.values()) {
                if (null != vo.getAgent()) {
                    agentList.add(vo.getAgent());
                }
            }
        }

        return agentList;
    }

    @Override
    public String createSession(String userId, String agentId) {
        if (StringUtils.isBlank(userId)) {
            throw new AppException(ResponseCode.E0401.getCode(), ResponseCode.E0401.getInfo());
        }
        String sourceAgentId = StringUtils.defaultIfBlank(agentId, AgentConstants.BUILTIN_AGENT_ID);
        String runtimeAgentId = resolveRuntimeAgentId(userId, sourceAgentId);
        AiAgentRegisterVO register = defaultArmoryFactory.getAiAgentRegisterVO(runtimeAgentId);

        /*
         * 每次调用都必须新建一个会话：一次 create_session = 一个独立 ADK Session + 一条 chat_session 记录。
         * chat_session.agent_id 始终存模板 ID（100000），运行时 ID 只用于取装配产物。
         */
        Session session = register.getRunner().sessionService()
                .createSession(register.getAppName(), userId)
                .blockingGet();
        String sessionId = session.id();

        // 会话元数据落库：DB 异常只影响历史列表，不影响 Agent 运行
        try {
            chatHistoryRepository.saveSession(ChatSessionEntity.builder()
                    .id(sessionId)
                    .agentId(sourceAgentId)
                    .userId(userId)
                    .title("新会话")
                    .messageCount(0)
                    .build());
        } catch (Exception e) {
            log.error("保存会话元数据失败 sessionId={}", sessionId, e);
        }

        return sessionId;
    }

    /** 建立/更新业务会话与 SSH 终端会话的绑定关系（供后续消息流式处理时回填） */
    @Override
    public void bindTerminalSession(String sessionId, String terminalSessionId) {
        if (sessionId != null && !sessionId.isBlank() && terminalSessionId != null && !terminalSessionId.isBlank()) {
            sessionTerminalContext.put(sessionId, terminalSessionId);
        }
    }

    /** 查询业务会话绑定的 SSH 终端会话 ID，未绑定时返回 Optional.empty() */
    @Override
    public Optional<String> getTerminalSession(String sessionId) {
        return Optional.ofNullable(sessionTerminalContext.get(sessionId));
    }

    @Override
    public List<String> handleMessage(String userId, String agentId, String message) {
        String sessionId = createSession(userId, agentId);
        return handleMessage(userId, agentId, sessionId, message);
    }

    @Override
    public List<String> handleMessage(String userId, String agentId, String sessionId, String message) {
        AiAgentRegisterVO aiAgentRegisterVO = resolveRegister(userId, agentId);
        Runner runner = aiAgentRegisterVO.getRunner();

        Content userMsg = Content.fromParts(Part.fromText(message));
        Flowable<Event> events = runner.runAsync(userId, sessionId, userMsg);

        List<String> outputs = new ArrayList<>();
        events.blockingForEach(event -> outputs.add(event.stringifyContent()));

        return outputs;
    }

    /**
     * 带执行上下文的消息处理：先把上下文中的 SSH 终端会话写入 ThreadLocal，
     * 使本轮对话（含子 Agent 派发）内的 SSH 工具复用该终端，再走标准消息处理。
     */
    public List<String> handleMessage(String userId, String agentId, String sessionId, String message,
                                      AgentExecutionContext context) {
        if (context != null && context.getTerminalSessionId() != null) {
            SshExecuteAdkTool.setCurrentTerminalSession(context.getTerminalSessionId());
        }
        return handleMessage(userId, agentId, sessionId, message);
    }

    @Override
    public Flowable<Event> handleMessageStream(String userId, String agentId, String sessionId, String message) {
        AiAgentRegisterVO aiAgentRegisterVO = resolveRegister(userId, agentId);
        Runner runner = aiAgentRegisterVO.getRunner();

        Content userMsg = Content.fromParts(Part.fromText(message));
        return runner.runAsync(userId, sessionId, userMsg);
    }

    @Override
    public Flowable<Event> handleMessageStream(String userId, String agentId, String sessionId, String message, String terminalSessionId) {
        AiAgentRegisterVO aiAgentRegisterVO = resolveRegister(userId, agentId);
        Runner runner = aiAgentRegisterVO.getRunner();

        // 设置终端会话ID到ThreadLocal，供 MCP 工具使用
        if (terminalSessionId != null && !terminalSessionId.isEmpty()) {
            log.info("设置终端会话ID: {}", terminalSessionId);
            SshExecuteAdkTool.setCurrentTerminalSession(terminalSessionId);
        } else {
            // 本次请求未显式携带终端会话时，回退到该业务会话的绑定关系
            getTerminalSession(sessionId).ifPresent(SshExecuteAdkTool::setCurrentTerminalSession);
        }

        Content userMsg = Content.fromParts(Part.fromText(message));

        return runner.runAsync(userId, sessionId, userMsg);
    }

    @Override
    public List<ChatSessionEntity> querySessionList(String agentId, String userId, int limit) {
        return chatHistoryRepository.querySessionList(agentId, userId, limit > 0 ? limit : 20);
    }

    @Override
    public List<ChatMessageEntity> queryMessageList(String userId, String sessionId, int limit) {
        getOwnedSession(userId, sessionId);
        return chatHistoryRepository.queryMessageList(sessionId, limit > 0 ? limit : 100);
    }

    @Override
    public List<ChatMessageEntity> queryMessagesBefore(String userId, String sessionId, Long beforeId, int limit) {
        getOwnedSession(userId, sessionId);
        return chatHistoryRepository.queryMessagesBefore(sessionId, beforeId, limit > 0 ? limit : 30);
    }

    /**
     * 删除会话：先校验归属，再清业务侧数据，最后清 ADK 运行时会话与终端绑定。
     */
    @Override
    public void deleteSession(String userId, String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("会话已失效，请刷新后重试");
        }
        ChatSessionEntity session = getOwnedSession(userId, sessionId);
        chatHistoryRepository.deleteSessionCascade(sessionId);

        // 清理 ADK 会话：直接走 SessionService，不再依赖启动装配的 Runner Bean
        String appName = resolveAppName(session.getAgentId());
        if (StringUtils.isNotBlank(appName)) {
            try {
                adkSessionService.deleteSession(appName, userId, sessionId).blockingAwait();
            } catch (Exception e) {
                log.warn("清理 ADK 会话失败 sessionId={} error={}", sessionId, e.getMessage());
            }
        }

        sessionTerminalContext.remove(sessionId);
        SshExecuteAdkTool.unbindSession(sessionId);
        runtimeAgentSessionCatalog.unbind(sessionId);
        log.info("会话已删除 sessionId={}", sessionId);
    }

    @Override
    public void releaseUserRuntimeState(String userId) {
        if (StringUtils.isBlank(userId)) {
            return;
        }
        // 1. 清掉该用户在全部应用下的 ADK 内存会话与用户级 state（库里的会话与消息保留）
        turnSessionService.clearUserSessions(userId);

        // 2. 逐个会话清理内存运行态：轮次控制、意图上下文、里程碑、工具结果、事件订阅、终端与会话绑定
        List<String> sessionIds = chatHistoryRepository.querySessionIdsByUserId(userId);
        int count = 0;
        if (sessionIds != null) {
            for (String sessionId : sessionIds) {
                try {
                    turnControlService.releaseSession(sessionId);
                    contextTracker.clear(sessionId);
                    milestoneTracker.clear(sessionId);
                    toolResultProvider.clear(sessionId);
                    ToolEventBus.unregister(sessionId);
                    SshExecuteAdkTool.unbindSession(sessionId);
                    runtimeAgentSessionCatalog.unbind(sessionId);
                    sessionTerminalContext.remove(sessionId);
                    count++;
                } catch (Exception e) {
                    log.warn("回收会话运行态失败 sessionId={} error={}", sessionId, e.getMessage());
                }
            }
        }
        log.info("用户对话运行态已回收 userId={} sessions={}", userId, count);
    }

    @Override
    public void renameSession(String userId, String sessionId, String title) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("会话已失效，请刷新后重试");
        }
        getOwnedSession(userId, sessionId);
        chatHistoryRepository.renameSession(sessionId, title);
        log.info("会话已重命名 sessionId={} title={}", sessionId, title);
    }

    @Override
    public ChatSessionEntity getOwnedSession(String userId, String sessionId) {
        if (StringUtils.isBlank(sessionId) || StringUtils.isBlank(userId)) {
            throw new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo());
        }
        ChatSessionEntity session = chatHistoryRepository.querySessionByIdAndUserId(sessionId, userId);
        if (session == null) {
            throw new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo());
        }
        return session;
    }

    @Override
    public List<String> handleMessage(ChatCommandEntity chatCommandEntity) {
        AiAgentRegisterVO aiAgentRegisterVO = resolveRegister(chatCommandEntity.getUserId(), chatCommandEntity.getAgentId());
        List<Part> parts = new ArrayList<>();

        List<ChatCommandEntity.Content.Text> texts = chatCommandEntity.getTexts();
        if (null != texts && !texts.isEmpty()) {
            for (ChatCommandEntity.Content.Text text : texts) {
                parts.add(Part.fromText(text.getMessage()));
            }
        }

        List<ChatCommandEntity.Content.File> files = chatCommandEntity.getFiles();
        if (null != files && !files.isEmpty()) {
            for (ChatCommandEntity.Content.File file : files) {
                parts.add(Part.fromUri(file.getFileUri(), file.getMimeType()));
            }
        }

        List<ChatCommandEntity.Content.InlineData> inlineDatas = chatCommandEntity.getInlineDatas();
        if (null != inlineDatas && !inlineDatas.isEmpty()) {
            for (ChatCommandEntity.Content.InlineData inlineData : inlineDatas) {
                parts.add(Part.fromBytes(inlineData.getBytes(), inlineData.getMimeType()));
            }
        }

        Content content = Content.builder().role("user").parts(parts).build();

        // 获取运行体
        Runner runner = aiAgentRegisterVO.getRunner();

        Flowable<Event> events = runner.runAsync(chatCommandEntity.getUserId(), chatCommandEntity.getSessionId(), content);

        List<String> outputs = new ArrayList<>();
        events.blockingForEach(event -> outputs.add(event.stringifyContent()));

        return outputs;
    }

    /** 解析当前用户智能体绑定的模型并取得运行时装配产物 */
    private AiAgentRegisterVO resolveRegister(String userId, String agentId) {
        String sourceAgentId = StringUtils.defaultIfBlank(agentId, AgentConstants.BUILTIN_AGENT_ID);
        String runtimeAgentId = resolveRuntimeAgentId(userId, sourceAgentId);
        return defaultArmoryFactory.getAiAgentRegisterVO(runtimeAgentId);
    }

    /** 按当前用户绑定的模型装配（或复用）运行时智能体；未配置模型抛 E0004 */
    private String resolveRuntimeAgentId(String userId, String sourceAgentId) {
        AgentConfigEntity config = agentConfigService.getConfig(userId, sourceAgentId);
        if (config.getModelConfigId() == null) {
            throw new AppException(ResponseCode.E0004.getCode(), ResponseCode.E0004.getInfo());
        }
        return dynamicAgentRegistry.registerAgentForUserModel(userId, sourceAgentId, config.getModelConfigId());
    }

    /** 按模板 agentId 取 appName（ADK 会话按 appName 分区） */
    private String resolveAppName(String sourceAgentId) {
        Map<String, AiAgentConfigTableVO> tables = aiAgentAutoConfigProperties.getTables();
        if (tables == null) {
            return null;
        }
        for (AiAgentConfigTableVO table : tables.values()) {
            if (table != null && table.getAgent() != null
                    && sourceAgentId != null && sourceAgentId.equals(table.getAgent().getAgentId())) {
                return table.getAppName();
            }
        }
        return null;
    }

}

package com.xiaolin.domain.agent.service.chat;

import com.xiaolin.domain.agent.adapter.repository.IChatHistoryRepository;
import com.xiaolin.domain.agent.model.entity.ChatCommandEntity;
import com.xiaolin.domain.agent.model.entity.ChatMessageEntity;
import com.xiaolin.domain.agent.model.entity.ChatSessionEntity;
import com.xiaolin.domain.agent.model.valobj.AiAgentConfigTableVO;
import com.xiaolin.domain.agent.model.valobj.AiAgentRegisterVO;
import com.xiaolin.domain.agent.model.valobj.properties.AiAgentAutoConfigProperties;
import com.xiaolin.domain.agent.model.valobj.dynamic.AgentExecutionContext;
import com.xiaolin.domain.agent.service.IChatService;
import com.xiaolin.domain.agent.service.armory.factory.DefaultArmoryFactory;
import com.xiaolin.domain.agent.service.armory.matter.tools.ssh.SshExecuteAdkTool;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import com.google.adk.events.Event;
import com.google.adk.runner.Runner;
import com.google.adk.sessions.Session;
import com.google.genai.types.Content;
import com.google.genai.types.Part;
import io.reactivex.rxjava3.core.Flowable;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
public class ChatService implements IChatService {

    @Resource
    private DefaultArmoryFactory defaultArmoryFactory;

    @Resource
    private AiAgentAutoConfigProperties aiAgentAutoConfigProperties;

    @Resource
    private IChatHistoryRepository chatHistoryRepository;

    private final Map<String, String> userSessions = new ConcurrentHashMap<>();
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
    public String createSession(String agentId, String userId) {
        AiAgentRegisterVO aiAgentRegisterVO = defaultArmoryFactory.getAiAgentRegisterVO(agentId);

        if (null == aiAgentRegisterVO) {
            throw new AppException(ResponseCode.E0001.getCode());
        }

        String appName = aiAgentRegisterVO.getAppName();
        Runner runner = aiAgentRegisterVO.getRunner();

        /*
         * 每次调用都必须新建一个会话。
         *
         * 历史实现用 userSessions.computeIfAbsent(agentId + ":" + userId) 做了「一个用户一个会话」的缓存，
         * 结果是前端的每个新对话都指向同一个 ADK Session：
         *   - 模型永远带着前面所有轮次的历史，问第二句时会「答上一句」；
         *   - chat_session 只在 JVM 首次调用时落一条，后面的新会话完全没有记录。
         * 因此这里改成无缓存：一次 create_session = 一个独立 ADK Session + 一条 chat_session 记录。
         */
        Session session = runner.sessionService().createSession(appName, userId).blockingGet();
        String sessionId = session.id();
        userSessions.put(agentId + ":" + userId, sessionId);

        // 会话元数据落库：DB 异常只影响历史列表，不影响 Agent 运行
        try {
            chatHistoryRepository.saveSession(ChatSessionEntity.builder()
                    .id(sessionId)
                    .agentId(agentId)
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
    public void bindTerminalSession(String sessionId, String terminalSessionId) {
        if (sessionId != null && !sessionId.isBlank() && terminalSessionId != null && !terminalSessionId.isBlank()) {
            sessionTerminalContext.put(sessionId, terminalSessionId);
        }
    }

    /** 查询业务会话绑定的 SSH 终端会话 ID，未绑定时返回 Optional.empty() */
    public Optional<String> getTerminalSession(String sessionId) {
        return Optional.ofNullable(sessionTerminalContext.get(sessionId));
    }

    @Override
    public List<String> handleMessage(String agentId, String userId, String message) {

        AiAgentRegisterVO aiAgentRegisterVO = defaultArmoryFactory.getAiAgentRegisterVO(agentId);

        if (null == aiAgentRegisterVO) {
            throw new AppException(ResponseCode.E0001.getCode());
        }

        String sessionId = createSession(agentId, userId);

        return handleMessage(agentId, userId, sessionId, message);
    }

    @Override
    public List<String> handleMessage(String agentId, String userId, String sessionId, String message) {

        AiAgentRegisterVO aiAgentRegisterVO = defaultArmoryFactory.getAiAgentRegisterVO(agentId);

        if (null == aiAgentRegisterVO) {
            throw new AppException(ResponseCode.E0001.getCode());
        }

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
    public List<String> handleMessage(String agentId, String userId, String sessionId, String message,
                                      AgentExecutionContext context) {
        if (context != null && context.getTerminalSessionId() != null) {
            SshExecuteAdkTool.setCurrentTerminalSession(context.getTerminalSessionId());
        }
        return handleMessage(agentId, userId, sessionId, message);
    }

    @Override
    public Flowable<Event> handleMessageStream(String agentId, String userId, String sessionId, String message) {
        AiAgentRegisterVO aiAgentRegisterVO = defaultArmoryFactory.getAiAgentRegisterVO(agentId);

        if (null == aiAgentRegisterVO) {
            throw new AppException(ResponseCode.E0001.getCode());
        }

        Runner runner = aiAgentRegisterVO.getRunner();

        Content userMsg = Content.fromParts(Part.fromText(message));
        return runner.runAsync(userId, sessionId, userMsg);
    }

    @Override
    public Flowable<Event> handleMessageStream(String agentId, String userId, String sessionId, String message, String terminalSessionId) {
        AiAgentRegisterVO aiAgentRegisterVO = defaultArmoryFactory.getAiAgentRegisterVO(agentId);

        if (null == aiAgentRegisterVO) {
            throw new AppException(ResponseCode.E0001.getCode());
        }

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

    /**
     * 查询用户会话列表（2-8 新增）。
     * <p>
     * 为前端历史记录功能提供后端支撑，默认返回最多 20 条。
     *
     * @param agentId 智能体 ID
     * @param userId  用户 ID
     * @param limit   最大返回条数，≤0 时默认 20
     * @return 会话列表
     */
    @Override
    public List<ChatSessionEntity> querySessionList(String agentId, String userId, int limit) {
        return chatHistoryRepository.querySessionList(agentId, userId, limit > 0 ? limit : 20);
    }

    /**
     * 查询会话消息列表（2-8 新增）。
     * <p>
     * 为前端历史消息展示提供后端支撑，默认返回最多 100 条。
     *
     * @param sessionId 会话 ID
     * @param limit     最大返回条数，≤0 时默认 100
     * @return 消息列表（时间正序）
     */
    @Override
    public List<ChatMessageEntity> queryMessageList(String sessionId, int limit) {
        return chatHistoryRepository.queryMessageList(sessionId, limit > 0 ? limit : 100);
    }

    @Override
    public List<ChatMessageEntity> queryMessagesBefore(String sessionId, Long beforeId, int limit) {
        return chatHistoryRepository.queryMessagesBefore(sessionId, beforeId, limit > 0 ? limit : 30);
    }

    /**
     * 删除会话：先清业务侧数据，再清 ADK 运行时会话与终端绑定。
     *
     * <p>顺序很重要——ADK Session 是内存态，若先删库再删 ADK，
     * 中途异常最多留下一个「没有历史记录的内存会话」，不会出现有库无会话的脏状态。
     */
    @Override
    public void deleteSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("会话 ID 不能为空");
        }
        ChatSessionEntity session = chatHistoryRepository.querySessionById(sessionId);
        chatHistoryRepository.deleteSessionCascade(sessionId);

        if (session != null) {
            AiAgentRegisterVO agent = defaultArmoryFactory.getAiAgentRegisterVO(session.getAgentId());
            if (agent != null && agent.getRunner() != null) {
                try {
                    agent.getRunner().sessionService()
                            .deleteSession(agent.getAppName(), session.getUserId(), sessionId)
                            .blockingAwait();
                } catch (Exception e) {
                    log.warn("清理 ADK 会话失败 sessionId={} error={}", sessionId, e.getMessage());
                }
            }
        }
        sessionTerminalContext.remove(sessionId);
        SshExecuteAdkTool.unbindSession(sessionId);
        log.info("会话已删除 sessionId={}", sessionId);
    }

    @Override
    public void renameSession(String sessionId, String title) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("会话 ID 不能为空");
        }
        chatHistoryRepository.renameSession(sessionId, title);
        log.info("会话已重命名 sessionId={} title={}", sessionId, title);
    }

    @Override
    public List<String> handleMessage(ChatCommandEntity chatCommandEntity) {
        AiAgentRegisterVO aiAgentRegisterVO = defaultArmoryFactory.getAiAgentRegisterVO(chatCommandEntity.getAgentId());

        if (null == aiAgentRegisterVO) {
            throw new AppException(ResponseCode.E0001.getCode());
        }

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

}

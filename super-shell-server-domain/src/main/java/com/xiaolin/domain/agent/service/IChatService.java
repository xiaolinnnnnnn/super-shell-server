package com.xiaolin.domain.agent.service;

import com.xiaolin.domain.agent.model.entity.ChatCommandEntity;
import com.xiaolin.domain.agent.model.entity.ChatMessageEntity;
import com.xiaolin.domain.agent.model.entity.ChatSessionEntity;
import com.xiaolin.domain.agent.model.valobj.AiAgentConfigTableVO;
import com.google.adk.events.Event;
import io.reactivex.rxjava3.core.Flowable;

import java.util.List;

/**
 * 智能体聊天服务接口
 *
 * @author xiaolin
 */
public interface IChatService {

    /**
     * 查询智能体配置列表
     */
    List<AiAgentConfigTableVO.Agent> queryAiAgentConfigList();

    /**
     * 创建会话
     * @param agentId 智能体ID
     * @param userId 用户ID
     * @return sessionId 会话ID
     */
    String createSession(String agentId, String userId);

    /**
     * 绑定业务会话与 SSH 终端会话
     */
    void bindTerminalSession(String sessionId, String terminalSessionId);

    /**
     * 处理消息
     * @param agentId 智能体ID
     * @param userId 用户ID
     * @param message 消息内容
     */
    List<String> handleMessage(String agentId, String userId, String message);

    /**
     * 处理消息（指定会话ID）
     * @param agentId 智能体ID
     * @param userId 用户ID
     * @param sessionId 会话ID
     * @param message 消息内容
     */
    List<String> handleMessage(String agentId, String userId, String sessionId, String message);

    /**
     * 处理消息（流式）
     * @param agentId 智能体ID
     * @param userId 用户ID
     * @param sessionId 会话ID
     * @param message 消息内容
     * @return 事件流
     */
    Flowable<Event> handleMessageStream(String agentId, String userId, String sessionId, String message);

    /**
     * 处理消息（流式）
     * @param agentId 智能体ID
     * @param userId 用户ID
     * @param sessionId 会话ID
     * @param message 消息内容
     * @param terminalSessionId SSH终端会话ID（用于MCP工具调用）
     * @return 事件流
     */
    Flowable<Event> handleMessageStream(String agentId, String userId, String sessionId, String message, String terminalSessionId);

    /**
     * 查询用户会话列表
     */
    List<ChatSessionEntity> querySessionList(String agentId, String userId, int limit);

    /**
     * 查询会话消息列表
     */
    List<ChatMessageEntity> queryMessageList(String sessionId, int limit);

    /**
     * 按游标分页查询消息（beforeId 为空表示取最新一页）
     */
    List<ChatMessageEntity> queryMessagesBefore(String sessionId, Long beforeId, int limit);

    /**
     * 删除会话：级联清理消息 / 里程碑 / ADK Session / 终端绑定
     */
    void deleteSession(String sessionId);

    /**
     * 重命名会话
     */
    void renameSession(String sessionId, String title);

    /**
     * 处理消息（流式）
     * @param chatCommandEntity 对话命令对象
     * @return 事件流
     */
    List<String> handleMessage(ChatCommandEntity chatCommandEntity);

}

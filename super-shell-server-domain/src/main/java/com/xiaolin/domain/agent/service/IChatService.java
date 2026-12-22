package com.xiaolin.domain.agent.service;

import com.xiaolin.domain.agent.model.entity.ChatCommandEntity;
import com.xiaolin.domain.agent.model.entity.ChatMessageEntity;
import com.xiaolin.domain.agent.model.entity.ChatSessionEntity;
import com.xiaolin.domain.agent.model.valobj.properties.AiAgentConfigTableVO;
import com.google.adk.events.Event;
import io.reactivex.rxjava3.core.Flowable;

import java.util.List;
import java.util.Optional;

/**
 * 对话与会话管理领域服务接口
 *
 * <p>按会话 id 操作的方法均带 userId，服务内校验会话归属（非本人按不存在处理）。
 *
 * @author xiaolin
 */
public interface IChatService {

    /**
     * 查询已装配的智能体模板列表
     */
    List<AiAgentConfigTableVO.Agent> queryAiAgentConfigList();

    /**
     * 创建会话（需要当前用户已绑定可用模型，否则抛 E0004）
     */
    String createSession(String userId, String agentId);

    /**
     * 建立/更新业务会话与 SSH 终端会话的绑定关系
     */
    void bindTerminalSession(String sessionId, String terminalSessionId);

    List<String> handleMessage(String userId, String agentId, String message);

    List<String> handleMessage(String userId, String agentId, String sessionId, String message);

    List<String> handleMessage(ChatCommandEntity chatCommandEntity);

    Flowable<Event> handleMessageStream(String userId, String agentId, String sessionId, String message);

    Flowable<Event> handleMessageStream(String userId, String agentId, String sessionId, String message, String terminalSessionId);

    List<ChatSessionEntity> querySessionList(String agentId, String userId, int limit);

    List<ChatMessageEntity> queryMessageList(String userId, String sessionId, int limit);

    List<ChatMessageEntity> queryMessagesBefore(String userId, String sessionId, Long beforeId, int limit);

    /**
     * 删除会话（校验归属；级联清理消息、里程碑、ADK 会话与终端绑定）
     */
    void deleteSession(String userId, String sessionId);

    /**
     * 回收某用户全部对话运行态（登出 / 切换账号时调用）：
     * 清理 ADK 内存会话、轮次控制状态、意图上下文、里程碑缓存、工具结果缓存、工具事件订阅、终端与会话绑定；
     * <b>不删除</b>已落库的会话与消息。
     */
    void releaseUserRuntimeState(String userId);

    /**
     * 重命名会话（校验归属）
     */
    void renameSession(String userId, String sessionId, String title);

    /**
     * 获取归属当前用户的会话（不存在或非本人抛 E0404）
     */
    ChatSessionEntity getOwnedSession(String userId, String sessionId);

    /**
     * 查询业务会话绑定的 SSH 终端会话 ID。
     *
     * @param sessionId 业务会话 ID
     * @return 绑定的终端会话 ID，未绑定返回空
     */
    Optional<String> getTerminalSession(String sessionId);



}

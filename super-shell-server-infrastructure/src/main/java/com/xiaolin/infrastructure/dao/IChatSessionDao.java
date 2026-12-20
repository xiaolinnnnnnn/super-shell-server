package com.xiaolin.infrastructure.dao;

import com.xiaolin.infrastructure.dao.po.ChatSessionPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 对话会话 MyBatis DAO 接口
 * <p>
 * 对应 chat_session 表，提供会话元数据插入、消息计数更新和会话列表查询能力。
 */
@Mapper
public interface IChatSessionDao {

    /**
     * 插入会话元数据记录
     *
     * @param po 会话持久化对象
     */
    void insert(ChatSessionPO po);

    /**
     * 更新会话消息计数（message_count = message_count + 1，保证并发安全）
     *
     * @param sessionId 会话 ID
     */
    void updateMessageCount(@Param("sessionId") String sessionId);

    /**
     * 更新会话标题（仅当还是默认标题「新会话」时生效，避免覆盖用户重命名）
     *
     * @param sessionId 会话 ID
     * @param title     新标题
     */
    void updateTitle(@Param("sessionId") String sessionId, @Param("title") String title);

    /**
     * 强制更新会话标题（用户手动重命名时使用，不受默认标题限制）
     *
     * @param sessionId 会话 ID
     * @param title     新标题
     */
    void updateTitleForced(@Param("sessionId") String sessionId, @Param("title") String title);

    /**
     * 按主键查询会话（删除会话时需要拿 agentId / userId 去清理 ADK Session）
     *
     * @param sessionId 会话 ID
     * @return 会话记录，不存在返回 null
     */
    ChatSessionPO queryById(@Param("sessionId") String sessionId);

    /**
     * 删除会话元数据
     *
     * @param sessionId 会话 ID
     * @return 影响行数
     */
    int deleteById(@Param("sessionId") String sessionId);

    /**
     * 查询用户在某 Agent 下的会话列表（用于前端历史会话列表展示）
     *
     * @param agentId 智能体 ID
     * @param userId  用户 ID
     * @param limit   最大返回条数
     * @return 会话列表
     */
    List<ChatSessionPO> querySessionList(@Param("agentId") String agentId, @Param("userId") String userId, @Param("limit") int limit);

    /**
     * 按会话 ID + 归属用户查询（归属校验用）
     */
    ChatSessionPO queryByIdAndUserId(@Param("sessionId") String sessionId, @Param("userId") String userId);

    /**
     * 查询某用户全部会话 ID（删除用户时逐个清理）
     */
    List<String> queryIdsByUserId(@Param("userId") String userId);
}

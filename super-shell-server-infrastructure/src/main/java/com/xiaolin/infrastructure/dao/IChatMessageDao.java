package com.xiaolin.infrastructure.dao;

import com.xiaolin.infrastructure.dao.po.ChatMessagePO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 对话消息 MyBatis DAO 接口
 * <p>
 * 对应 chat_message 表，提供消息插入和按会话查询最近消息的能力。
 */
@Mapper
public interface IChatMessageDao {

    /**
     * 插入一条对话消息
     *
     * @param po 消息持久化对象
     */
    void insert(ChatMessagePO po);

    /**
     * 按会话 ID 查询最近的消息（倒序，用于冷启动恢复和消息列表展示）
     *
     * @param sessionId 会话 ID
     * @param limit     最大返回条数
     * @return 消息列表（按 id DESC 排序）
     */
    List<ChatMessagePO> queryRecentBySessionId(@Param("sessionId") String sessionId, @Param("limit") int limit);

    /**
     * 按会话 ID 分页查询：「比 beforeId 更早」的消息（倒序）
     *
     * @param sessionId 会话 ID
     * @param beforeId  游标（消息主键），为空时等价于取最新一页
     * @param limit     最大返回条数
     * @return 消息列表（按 id DESC 排序）
     */
    List<ChatMessagePO> queryBySessionIdBefore(@Param("sessionId") String sessionId,
                                               @Param("beforeId") Long beforeId,
                                               @Param("limit") int limit);

    /**
     * 删除某会话的全部消息（删除会话时级联清理）
     *
     * @param sessionId 会话 ID
     * @return 影响行数
     */
    int deleteBySessionId(@Param("sessionId") String sessionId);
}

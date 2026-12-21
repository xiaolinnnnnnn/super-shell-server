package com.xiaolin.infrastructure.dao;

import com.xiaolin.infrastructure.dao.po.SyncAgentConfigPO;
import com.xiaolin.infrastructure.dao.po.SyncChatMessageSummaryPO;
import com.xiaolin.infrastructure.dao.po.SyncChatSessionPO;
import com.xiaolin.infrastructure.dao.po.SyncModelConfigPO;
import com.xiaolin.infrastructure.dao.po.SyncSshConnectionPO;
import com.xiaolin.infrastructure.dao.po.SyncUserPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 用户数据版本（热更新指纹）查询 DAO
 *
 * <p>只读聚合查询：按数据域返回参与指纹计算的最小字段集，
 * 不读取密码 / 私钥 / API Key 原文（仅返回是否存在标记）。
 *
 * @author xiaolin
 */
@Mapper
public interface ISyncVersionDao {

    /**
     * 查询用户资料投影
     *
     * @param userId 用户ID
     * @return 用户资料列表
     */
    List<SyncUserPO> queryUserList(@Param("userId") String userId);

    /**
     * 查询用户 SSH 连接及其高级配置投影
     *
     * @param userId 用户ID
     * @return SSH 连接列表
     */
    List<SyncSshConnectionPO> querySshConnectionList(@Param("userId") String userId);

    /**
     * 查询用户模型配置投影
     *
     * @param userId 用户ID
     * @return 模型配置列表
     */
    List<SyncModelConfigPO> queryModelConfigList(@Param("userId") String userId);

    /**
     * 查询用户智能体配置投影
     *
     * @param userId 用户ID
     * @return 智能体配置列表
     */
    List<SyncAgentConfigPO> queryAgentConfigList(@Param("userId") String userId);

    /**
     * 查询用户历史会话投影
     *
     * @param userId 用户ID
     * @return 会话列表
     */
    List<SyncChatSessionPO> queryChatSessionList(@Param("userId") String userId);

    /**
     * 查询用户全部会话消息的聚合摘要
     *
     * @param userId 用户ID
     * @return 消息条数 / 最大ID / 内容总长度
     */
    SyncChatMessageSummaryPO queryChatMessageSummary(@Param("userId") String userId);

}

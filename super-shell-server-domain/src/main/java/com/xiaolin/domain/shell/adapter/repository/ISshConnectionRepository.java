package com.xiaolin.domain.shell.adapter.repository;

import com.xiaolin.domain.shell.model.entity.SshConnectionConfigEntity;
import com.xiaolin.domain.shell.model.entity.SshConnectionEntity;

import java.util.List;

/**
 * SSH连接仓储接口（领域层定义，基础设施层实现）
 *
 * @author xiaolin
 */
public interface ISshConnectionRepository {

    /**
     * 保存SSH连接配置
     */
    void saveConnection(SshConnectionEntity entity);

    /**
     * 更新SSH连接配置
     */
    void updateConnection(SshConnectionEntity entity);

    /**
     * 删除SSH连接配置
     */
    void deleteConnection(String connectionId);

    /**
     * 根据连接ID查询
     */
    SshConnectionEntity queryConnectionById(String connectionId);

    /**
     * 根据连接ID + 归属用户查询（归属校验用，非本人或不存在返回 null）
     */
    SshConnectionEntity queryConnectionByIdAndUserId(String connectionId, String userId);

    /**
     * 查询用户的所有连接
     */
    List<SshConnectionEntity> queryConnectionListByUserId(String userId);

    /**
     * 保存/更新高级配置
     */
    void saveConnectionConfig(SshConnectionConfigEntity entity);

    /**
     * 根据连接ID查询高级配置
     */
    SshConnectionConfigEntity queryConnectionConfigById(String connectionId);

}

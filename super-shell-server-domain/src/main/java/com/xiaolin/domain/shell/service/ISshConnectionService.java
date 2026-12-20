package com.xiaolin.domain.shell.service;

import com.xiaolin.domain.shell.model.entity.SshConnectionConfigEntity;
import com.xiaolin.domain.shell.model.entity.SshConnectionEntity;
import com.xiaolin.domain.shell.model.valobj.SshConnectionProbeVO;

import java.util.List;

/**
 * SSH连接领域服务接口
 *
 * <p>按 id 操作的方法均带 userId，服务内校验归属（非本人按不存在处理）。
 *
 * @author xiaolin
 */
public interface ISshConnectionService {

    /**
     * 创建SSH连接（entity.userId 由调用方写入当前登录用户）
     */
    void createConnection(SshConnectionEntity entity, SshConnectionConfigEntity configEntity);

    /**
     * 更新SSH连接
     */
    void updateConnection(String userId, SshConnectionEntity entity, SshConnectionConfigEntity configEntity);

    /**
     * 删除SSH连接
     */
    void deleteConnection(String userId, String connectionId);

    /**
     * 查询单个连接
     */
    SshConnectionEntity getConnection(String userId, String connectionId);

    /**
     * 查询用户的所有连接
     */
    List<SshConnectionEntity> getConnectionList(String userId);

    /**
     * 获取连接的高级配置
     */
    SshConnectionConfigEntity getConnectionConfig(String userId, String connectionId);

    /**
     * 建立SSH连接
     * @param connectionId 连接ID
     * @return 是否连接成功
     */
    boolean connect(String userId, String connectionId);

    /**
     * 断开SSH连接
     * @param connectionId 连接ID
     */
    void disconnect(String userId, String connectionId);

    /**
     * 检查连接是否活跃
     * @param connectionId 连接ID
     * @return 是否已连接
     */
    boolean isConnected(String connectionId);

    /**
     * 用已保存的连接探活（不建立常驻会话、不改连接状态）
     */
    SshConnectionProbeVO testConnection(String userId, String connectionId);

    /**
     * 用表单里的参数探活（新建连接前先验证，不必先落库）
     *
     * @param entity       连接信息（host / port / username / 认证信息）
     * @param configEntity 高级配置（connectTimeout / strictHostKeyCheck），可为空
     * @return 探测结果
     */
    SshConnectionProbeVO testConnection(SshConnectionEntity entity, SshConnectionConfigEntity configEntity);

}

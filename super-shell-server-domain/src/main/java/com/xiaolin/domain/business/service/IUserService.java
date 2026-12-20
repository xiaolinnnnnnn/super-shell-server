package com.xiaolin.domain.business.service;

import com.xiaolin.domain.business.model.entity.SysUserEntity;

/**
 * 用户领域服务接口（账号生命周期由官网管理，本地仅保留引导与运行期回收）
 *
 * @author xiaolin
 */
public interface IUserService {

    /**
     * 启动引导：迁移存量 default 数据、补建缺失的智能体配置（幂等，不再自动创建本地管理员）
     */
    void bootstrap();

    SysUserEntity getUser(String userId);

    /**
     * 回收用户运行期资源（登出 / 切换账号 / 被踢下线时调用）：
     * 关闭该用户全部终端会话、断开其 SSH 连接、清理对话内存运行态、回收运行时智能体 Bean；
     * <b>不删除</b>任何已落库的数据。
     */
    void releaseRuntimeResources(String userId);

}

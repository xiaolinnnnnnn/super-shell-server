package com.xiaolin.domain.agent.service;

import com.xiaolin.domain.agent.model.valobj.AiAgentRegisterVO;

/**
 * 运行时智能体注册表接口
 *
 * <p>把「yml 模板 + 用户模型配置」组合成可用的运行时智能体，按
 * {@code sourceAgentId::model::modelConfigId} 注册为 Spring Bean，供对话链路按需取用；
 * 模型配置变更 / 绑定切换 / 用户删除时回收。
 *
 * @author xiaolin
 */
public interface IDynamicAgentRegistry {

    /**
     * 按用户模型配置装配运行时智能体，返回运行时智能体 ID
     */
    String registerAgentForUserModel(String userId, String sourceAgentId, Long modelConfigId);

    /**
     * 按运行时 ID 取装配好的智能体
     */
    AiAgentRegisterVO getRuntimeAgent(String runtimeAgentId);

    /**
     * 模型配置变更 / 删除时移除对应运行时智能体
     */
    void evictByModelId(Long modelConfigId);

    /**
     * 用户被删除 / 禁用时移除其全部运行时智能体
     */
    void evictByUser(String userId);

}

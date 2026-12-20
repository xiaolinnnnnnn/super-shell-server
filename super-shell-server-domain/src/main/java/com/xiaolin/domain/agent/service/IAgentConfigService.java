package com.xiaolin.domain.agent.service;

import com.xiaolin.domain.agent.model.entity.AgentConfigEntity;

/**
 * 用户智能体配置领域服务接口（本期只维护内置智能体 100000 的模型绑定）
 *
 * @author xiaolin
 */
public interface IAgentConfigService {

    /**
     * 查询当前用户的智能体配置（不存在时按内置模板补建）
     */
    AgentConfigEntity getConfig(String userId, String agentId);

    /**
     * 切换智能体绑定的模型
     *
     * @return 旧的模型配置 ID（未绑定或与原来一致时为 null / 原值）
     */
    Long bindModel(String userId, String agentId, Long modelConfigId);

    /**
     * 当前用户的该智能体是否已绑定可用模型
     */
    boolean isModelReady(String userId, String agentId);

    /**
     * 确保用户存在一条内置智能体配置（已存在则跳过）
     */
    void ensureDefault(String userId);

}

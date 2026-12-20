package com.xiaolin.domain.agent.adapter.repository;

import com.xiaolin.domain.agent.model.entity.AgentConfigEntity;

import java.util.List;

/**
 * 用户智能体配置仓储接口（领域层定义，基础设施层实现）
 *
 * @author xiaolin
 */
public interface IAgentConfigRepository {

    void insert(AgentConfigEntity entity);

    AgentConfigEntity queryByUserIdAndAgentId(String userId, String agentId);

    List<AgentConfigEntity> queryByUserId(String userId);

    void updateModelConfigId(String userId, String agentId, Long modelConfigId);

}

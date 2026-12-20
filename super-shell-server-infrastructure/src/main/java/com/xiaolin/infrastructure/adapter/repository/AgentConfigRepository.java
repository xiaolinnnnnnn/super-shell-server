package com.xiaolin.infrastructure.adapter.repository;

import com.xiaolin.domain.agent.adapter.repository.IAgentConfigRepository;
import com.xiaolin.domain.agent.model.entity.AgentConfigEntity;
import com.xiaolin.infrastructure.dao.IAgentConfigDao;
import com.xiaolin.infrastructure.dao.po.AgentConfigPO;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 用户智能体配置仓储实现
 *
 * @author xiaolin
 */
@Repository
public class AgentConfigRepository implements IAgentConfigRepository {

    @Resource
    private IAgentConfigDao agentConfigDao;

    @Override
    public void insert(AgentConfigEntity entity) {
        agentConfigDao.insert(AgentConfigPO.builder()
                .userId(entity.getUserId())
                .agentId(entity.getAgentId())
                .name(entity.getName())
                .description(entity.getDescription())
                .modelConfigId(entity.getModelConfigId())
                .enabled(entity.getEnabled() == null ? 1 : entity.getEnabled())
                .build());
    }

    @Override
    public AgentConfigEntity queryByUserIdAndAgentId(String userId, String agentId) {
        if (userId == null || agentId == null) {
            return null;
        }
        AgentConfigPO po = agentConfigDao.queryByUserIdAndAgentId(userId, agentId);
        return po == null ? null : toEntity(po);
    }

    @Override
    public List<AgentConfigEntity> queryByUserId(String userId) {
        List<AgentConfigPO> list = agentConfigDao.queryByUserId(userId);
        return list == null ? List.of() : list.stream().map(this::toEntity).collect(Collectors.toList());
    }

    @Override
    public void updateModelConfigId(String userId, String agentId, Long modelConfigId) {
        agentConfigDao.updateModelConfigId(userId, agentId, modelConfigId);
    }

    private AgentConfigEntity toEntity(AgentConfigPO po) {
        return AgentConfigEntity.builder()
                .id(po.getId())
                .userId(po.getUserId())
                .agentId(po.getAgentId())
                .name(po.getName())
                .description(po.getDescription())
                .modelConfigId(po.getModelConfigId())
                .enabled(po.getEnabled())
                .createdAt(po.getCreatedAt())
                .updatedAt(po.getUpdatedAt())
                .build();
    }

}

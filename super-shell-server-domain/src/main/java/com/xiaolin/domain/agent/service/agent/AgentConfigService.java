package com.xiaolin.domain.agent.service.agent;

import com.xiaolin.domain.agent.adapter.repository.IAgentConfigRepository;
import com.xiaolin.domain.agent.adapter.repository.IModelConfigRepository;
import com.xiaolin.domain.agent.model.entity.AgentConfigEntity;
import com.xiaolin.domain.agent.model.entity.ModelConfigEntity;
import com.xiaolin.domain.agent.model.valobj.AgentConstants;
import com.xiaolin.domain.agent.model.valobj.properties.AiAgentConfigTableVO;
import com.xiaolin.domain.agent.model.valobj.properties.AiAgentAutoConfigProperties;
import com.xiaolin.domain.agent.service.IAgentConfigService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 用户智能体配置领域服务实现
 *
 * <p>本期只维护内置智能体 100000 的模型绑定：每个用户一条记录，
 * {@code model_config_id} 是「当前用户使用哪个模型」的唯一事实来源。
 *
 * @author xiaolin
 */
@Slf4j
@Service
public class AgentConfigService implements IAgentConfigService {

    private static final String DEFAULT_AGENT_NAME = "SSH AI Agent";
    private static final String DEFAULT_AGENT_DESC = "SSH 智能运维助手，可执行远程命令并智能分析结果";

    @Resource
    private IAgentConfigRepository agentConfigRepository;

    @Resource
    private IModelConfigRepository modelConfigRepository;

    @Resource
    private AiAgentAutoConfigProperties aiAgentAutoConfigProperties;

    @Override
    public AgentConfigEntity getConfig(String userId, String agentId) {
        String id = StringUtils.defaultIfBlank(agentId, AgentConstants.BUILTIN_AGENT_ID);
        AgentConfigEntity config = agentConfigRepository.queryByUserIdAndAgentId(userId, id);
        if (config == null) {
            ensureDefault(userId);
            config = agentConfigRepository.queryByUserIdAndAgentId(userId, id);
        }
        if (config == null) {
            throw new AppException(ResponseCode.E0001.getCode(), ResponseCode.E0001.getInfo());
        }
        return config;
    }

    @Override
    public Long bindModel(String userId, String agentId, Long modelConfigId) {
        if (modelConfigId == null) {
            throw new IllegalArgumentException("请选择要绑定的模型配置");
        }
        ModelConfigEntity modelConfig = modelConfigRepository.queryByIdAndUserId(modelConfigId, userId);
        if (modelConfig == null) {
            throw new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo());
        }
        String id = StringUtils.defaultIfBlank(agentId, AgentConstants.BUILTIN_AGENT_ID);
        AgentConfigEntity config = getConfig(userId, id);
        Long previous = config.getModelConfigId();
        agentConfigRepository.updateModelConfigId(userId, id, modelConfigId);
        log.info("切换智能体绑定模型 userId={} agentId={} {} -> {}", userId, id, previous, modelConfigId);
        return previous;
    }

    @Override
    public boolean isModelReady(String userId, String agentId) {
        String id = StringUtils.defaultIfBlank(agentId, AgentConstants.BUILTIN_AGENT_ID);
        AgentConfigEntity config = agentConfigRepository.queryByUserIdAndAgentId(userId, id);
        if (config == null || config.getModelConfigId() == null) {
            return false;
        }
        return modelConfigRepository.queryByIdAndUserId(config.getModelConfigId(), userId) != null;
    }

    @Override
    public void ensureDefault(String userId) {
        if (StringUtils.isBlank(userId)) {
            return;
        }
        if (agentConfigRepository.queryByUserIdAndAgentId(userId, AgentConstants.BUILTIN_AGENT_ID) != null) {
            return;
        }
        String name = DEFAULT_AGENT_NAME;
        String description = DEFAULT_AGENT_DESC;
        AiAgentConfigTableVO.Agent template = findBuiltinTemplate();
        if (template != null) {
            if (StringUtils.isNotBlank(template.getAgentName())) {
                name = template.getAgentName();
            }
            if (StringUtils.isNotBlank(template.getAgentDesc())) {
                description = template.getAgentDesc();
            }
        }
        agentConfigRepository.insert(AgentConfigEntity.builder()
                .userId(userId)
                .agentId(AgentConstants.BUILTIN_AGENT_ID)
                .name(name)
                .description(description)
                .modelConfigId(null)
                .enabled(1)
                .build());
    }

    private AiAgentConfigTableVO.Agent findBuiltinTemplate() {
        Map<String, AiAgentConfigTableVO> tables = aiAgentAutoConfigProperties.getTables();
        if (tables == null) {
            return null;
        }
        for (AiAgentConfigTableVO table : tables.values()) {
            if (table != null && table.getAgent() != null
                    && AgentConstants.BUILTIN_AGENT_ID.equals(table.getAgent().getAgentId())) {
                return table.getAgent();
            }
        }
        return null;
    }

}

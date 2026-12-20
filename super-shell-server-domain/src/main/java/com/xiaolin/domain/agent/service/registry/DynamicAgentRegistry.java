package com.xiaolin.domain.agent.service.registry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaolin.domain.agent.adapter.repository.IModelConfigRepository;
import com.xiaolin.domain.agent.model.entity.ModelConfigEntity;
import com.xiaolin.domain.agent.model.valobj.properties.AiAgentConfigTableVO;
import com.xiaolin.domain.agent.model.valobj.AiAgentRegisterVO;
import com.xiaolin.domain.agent.model.valobj.properties.AiAgentAutoConfigProperties;
import com.xiaolin.domain.agent.service.IArmoryService;
import com.xiaolin.domain.agent.service.IDynamicAgentRegistry;
import com.xiaolin.domain.agent.service.armory.catalog.AgentCatalog;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 运行时智能体注册表实现
 *
 * 用户模型配置填好 {@code aiApi} / {@code chatModel.model} / {@code reasoningEffort}，
 * 再走一遍装配链（AiApiNode → ChatModelNode → AgentNode → RunnerNode），
 * 以 {@code 模板agentId::model::模型配置ID} 为 Bean 名注册进 Spring 容器。
 *
 * @author xiaolin
 */
@Slf4j
@Service
public class DynamicAgentRegistry implements IDynamicAgentRegistry {

    /** 运行时智能体命名规则：模板 agentId::model::模型配置ID */
    private static final String RUNTIME_AGENT_ID_FORMAT = "%s::model::%d";

    private static final String DEFAULT_COMPLETIONS_PATH = "v1/chat/completions";

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** runtimeAgentId -> 归属信息 */
    private final Map<String, RuntimeRef> runtimeAgents = new ConcurrentHashMap<>();

    @Resource
    private AiAgentAutoConfigProperties aiAgentAutoConfigProperties;

    @Resource
    private IArmoryService armoryService;

    @Resource
    private IModelConfigRepository modelConfigRepository;

    @Resource
    private ApplicationContext applicationContext;

    @Resource
    private AgentCatalog agentCatalog;

    @Override
    public synchronized String registerAgentForUserModel(String userId, String sourceAgentId, Long modelConfigId) {
        if (modelConfigId == null) {
            throw new AppException(ResponseCode.E0004.getCode(), ResponseCode.E0004.getInfo());
        }
        // 先校验模型配置归属当前用户，再判断运行时缓存，避免复用前绕过归属校验
        ModelConfigEntity modelConfig = modelConfigRepository.queryByIdAndUserId(modelConfigId, userId);
        if (modelConfig == null) {
            throw new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo());
        }

        String runtimeAgentId = String.format(RUNTIME_AGENT_ID_FORMAT, sourceAgentId, modelConfigId);
        if (runtimeAgents.containsKey(runtimeAgentId) && applicationContext.containsBean(runtimeAgentId)) {
            return runtimeAgentId;
        }

        buildRuntimeAgent(sourceAgentId, runtimeAgentId, modelConfig);
        runtimeAgents.put(runtimeAgentId, new RuntimeRef(userId, modelConfigId));
        return runtimeAgentId;
    }

    @Override
    public AiAgentRegisterVO getRuntimeAgent(String runtimeAgentId) {
        return applicationContext.getBean(runtimeAgentId, AiAgentRegisterVO.class);
    }

    @Override
    public synchronized void evictByModelId(Long modelConfigId) {
        if (modelConfigId == null) {
            return;
        }
        for (Map.Entry<String, RuntimeRef> entry : runtimeAgents.entrySet()) {
            if (modelConfigId.equals(entry.getValue().modelConfigId)) {
                evict(entry.getKey());
            }
        }
    }

    @Override
    public synchronized void evictByUser(String userId) {
        if (StringUtils.isBlank(userId)) {
            return;
        }
        for (Map.Entry<String, RuntimeRef> entry : runtimeAgents.entrySet()) {
            if (userId.equals(entry.getValue().userId)) {
                evict(entry.getKey());
            }
        }
    }

    private void evict(String runtimeAgentId) {
        runtimeAgents.remove(runtimeAgentId);
        DefaultListableBeanFactory beanFactory =
                (DefaultListableBeanFactory) applicationContext.getAutowireCapableBeanFactory();
        if (beanFactory.containsBeanDefinition(runtimeAgentId)) {
            beanFactory.removeBeanDefinition(runtimeAgentId);
        }
        agentCatalog.remove(runtimeAgentId);
        log.info("运行时智能体已回收 runtimeAgentId={}", runtimeAgentId);
    }

    private void buildRuntimeAgent(String sourceAgentId, String runtimeAgentId, ModelConfigEntity modelConfig) {
        AiAgentConfigTableVO template = findSourceConfig(sourceAgentId);
        AiAgentConfigTableVO runtimeConfig = deepCopy(template);

        Objects.requireNonNull(runtimeConfig.getAgent(), "智能体配置缺少 agent 节点");
        AiAgentConfigTableVO.Module module = runtimeConfig.getModule();
        if (module == null) {
            throw new AppException(ResponseCode.E0001.getCode(), ResponseCode.E0001.getInfo());
        }
        // 模板 yml 里 chat-model 可能只写了注释（解析为 null），这里兜底建出来再填模型字段
        if (module.getChatModel() == null) {
            module.setChatModel(new AiAgentConfigTableVO.Module.ChatModel());
        }

        runtimeConfig.getAgent().setAgentId(runtimeAgentId);

        // 运行时用用户模型配置填充
        AiAgentConfigTableVO.Module.AiApi aiApi = new AiAgentConfigTableVO.Module.AiApi();
        aiApi.setBaseUrl(modelConfig.getBaseUrl());
        aiApi.setApiKey(modelConfig.getApiKey());
        aiApi.setCompletionsPath(StringUtils.defaultIfBlank(modelConfig.getCompletionsPath(), DEFAULT_COMPLETIONS_PATH));
        module.setAiApi(aiApi);

        module.getChatModel().setModel(modelConfig.getModelName());
        module.getChatModel().setReasoningEffort(modelConfig.getReasoningEffort());

        try {
            armoryService.acceptArmoryAgents(List.of(runtimeConfig));
        } catch (Exception e) {
            log.error("运行时智能体装配失败 sourceAgentId={} modelConfigId={}", sourceAgentId, modelConfig.getId(), e);
            throw new AppException(ResponseCode.E0001.getCode(), "模型配置装配失败，请检查模型配置后重试");
        }

        if (!applicationContext.containsBean(runtimeAgentId)) {
            log.error("运行时智能体装配后未注册 Bean runtimeAgentId={}", runtimeAgentId);
            throw new AppException(ResponseCode.E0001.getCode(), "模型配置装配失败，请检查模型配置后重试");
        }
        log.info("运行时智能体装配完成 sourceAgentId={} modelConfigId={} runtimeAgentId={} model={}",
                sourceAgentId, modelConfig.getId(), runtimeAgentId, modelConfig.getModelName());
    }

    private AiAgentConfigTableVO findSourceConfig(String sourceAgentId) {
        Map<String, AiAgentConfigTableVO> tables = aiAgentAutoConfigProperties.getTables();
        if (tables != null) {
            for (AiAgentConfigTableVO config : tables.values()) {
                if (config != null && config.getAgent() != null
                        && sourceAgentId.equals(config.getAgent().getAgentId())) {
                    return config;
                }
            }
        }
        throw new AppException(ResponseCode.E0001.getCode(), ResponseCode.E0001.getInfo());
    }

    private AiAgentConfigTableVO deepCopy(AiAgentConfigTableVO config) {
        try {
            return objectMapper.readValue(objectMapper.writeValueAsString(config), AiAgentConfigTableVO.class);
        } catch (Exception e) {
            log.error("智能体模板配置克隆失败", e);
            throw new AppException(ResponseCode.E0001.getCode(), ResponseCode.E0001.getInfo());
        }
    }

    private static final class RuntimeRef {

        private final String userId;
        private final Long modelConfigId;

        private RuntimeRef(String userId, Long modelConfigId) {
            this.userId = userId;
            this.modelConfigId = modelConfigId;
        }

    }

}

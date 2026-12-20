package com.xiaolin.domain.agent.service.model;

import com.xiaolin.domain.agent.adapter.repository.IAgentConfigRepository;
import com.xiaolin.domain.agent.adapter.repository.IModelConfigRepository;
import com.xiaolin.domain.agent.model.entity.AgentConfigEntity;
import com.xiaolin.domain.agent.model.entity.ModelConfigEntity;
import com.xiaolin.domain.agent.model.valobj.AgentConstants;
import com.xiaolin.domain.agent.service.IModelConfigService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 模型配置领域服务实现
 *
 * <p>规则参考 WaLiCode 的 ModelConfigService：参数校验、地址规范化、连通性测试；
 * 在此基础上增加用户归属隔离（所有方法带 userId）、密钥加密落库（仓储层）、
 * 首次保存自动绑定到内置智能体 100000、删除后改绑或置空。
 *
 * @author xiaolin
 */
@Slf4j
@Service
public class ModelConfigService implements IModelConfigService {

    private static final String DEFAULT_COMPLETIONS_PATH = "v1/chat/completions";

    @Resource
    private IModelConfigRepository modelConfigRepository;

    @Resource
    private IAgentConfigRepository agentConfigRepository;

    @Override
    public List<ModelConfigEntity> list(String userId) {
        return modelConfigRepository.queryByUserId(userId);
    }

    @Override
    public ModelConfigEntity save(String userId, ModelConfigEntity request) {
        validate(request, request != null && request.getId() == null);

        if (request.getId() == null) {
            request.setUserId(userId);
            request.setName(request.getName().trim());
            request.setBaseUrl(normalizeBaseUrl(request.getBaseUrl()));
            request.setCompletionsPath(normalizeCompletionsPath(request.getCompletionsPath()));
            request.setReasoningEffort(StringUtils.trimToNull(request.getReasoningEffort()));
            request.setDeleted(0);
            ModelConfigEntity saved = modelConfigRepository.insert(request);
            autoBindIfUnbound(userId, saved.getId());
            return saved;
        }

        ModelConfigEntity existing = modelConfigRepository.queryByIdAndUserId(request.getId(), userId);
        if (existing == null) {
            throw new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo());
        }
        if (StringUtils.isBlank(request.getApiKey())) {
            request.setApiKey(existing.getApiKey());
        }
        request.setUserId(userId);
        request.setName(request.getName().trim());
        request.setBaseUrl(normalizeBaseUrl(request.getBaseUrl()));
        request.setCompletionsPath(normalizeCompletionsPath(request.getCompletionsPath()));
        request.setReasoningEffort(StringUtils.trimToNull(request.getReasoningEffort()));
        modelConfigRepository.update(request);
        return modelConfigRepository.queryByIdAndUserId(request.getId(), userId);
    }

    @Override
    public void delete(String userId, Long id) {
        if (id == null) {
            throw new IllegalArgumentException("模型配置不能为空");
        }
        ModelConfigEntity existing = modelConfigRepository.queryByIdAndUserId(id, userId);
        if (existing == null) {
            throw new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo());
        }
        modelConfigRepository.softDelete(id, userId);

        // 若被内置智能体绑定：改绑该用户其余未删模型中最近更新的一条，没有则置空
        AgentConfigEntity agentConfig = agentConfigRepository.queryByUserIdAndAgentId(userId, AgentConstants.BUILTIN_AGENT_ID);
        if (agentConfig != null && id.equals(agentConfig.getModelConfigId())) {
            List<ModelConfigEntity> remaining = modelConfigRepository.queryByUserId(userId);
            Long replacement = (remaining == null || remaining.isEmpty()) ? null : remaining.get(0).getId();
            agentConfigRepository.updateModelConfigId(userId, AgentConstants.BUILTIN_AGENT_ID, replacement);
        }
    }

    @Override
    public String revealApiKey(String userId, Long id) {
        if (id == null) {
            throw new IllegalArgumentException("模型配置不能为空");
        }
        ModelConfigEntity config = modelConfigRepository.queryByIdAndUserId(id, userId);
        if (config == null) {
            throw new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo());
        }
        return StringUtils.defaultString(config.getApiKey());
    }

    @Override
    public String test(String userId, ModelConfigEntity request) {
        if (request == null) {
            throw new IllegalArgumentException("请求参数不能为空");
        }
        if (request.getId() != null && StringUtils.isBlank(request.getApiKey())) {
            ModelConfigEntity existing = modelConfigRepository.queryByIdAndUserId(request.getId(), userId);
            if (existing == null) {
                throw new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo());
            }
            request.setApiKey(existing.getApiKey());
        }
        if (StringUtils.isBlank(request.getBaseUrl())) {
            throw new IllegalArgumentException("API 地址不能为空");
        }
        if (StringUtils.isBlank(request.getModelName())) {
            throw new IllegalArgumentException("模型 ID 不能为空");
        }
        if (StringUtils.isBlank(request.getApiKey())) {
            throw new IllegalArgumentException("API Key 不能为空");
        }

        String endpoint = completionEndpoint(request.getBaseUrl(), request.getCompletionsPath());
        Map<String, Object> body = new HashMap<>();
        body.put("model", request.getModelName().trim());
        body.put("messages", List.of(Map.of("role", "user", "content", "ping")));
        body.put("max_tokens", 1);
        body.put("stream", false);

        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(5_000);
        requestFactory.setReadTimeout(20_000);

        try {
            String response = RestClient.builder()
                    .requestFactory(requestFactory)
                    .build()
                    .post()
                    .uri(endpoint)
                    .header("Authorization", "Bearer " + request.getApiKey().trim())
                    .header("Content-Type", "application/json")
                    .body(body)
                    .retrieve()
                    .body(String.class);
            return StringUtils.defaultIfBlank(response, "连接成功");
        } catch (Exception e) {
            log.warn("模型连接测试失败 endpoint={} model={} error={}", endpoint, request.getModelName(), e.getMessage());
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), "模型连接测试失败，请检查接口地址、密钥与模型名称是否正确");
        }
    }

    /** 用户尚未绑定模型时，把本次保存的模型自动绑定到内置智能体 */
    private void autoBindIfUnbound(String userId, Long modelConfigId) {
        AgentConfigEntity agentConfig = agentConfigRepository.queryByUserIdAndAgentId(userId, AgentConstants.BUILTIN_AGENT_ID);
        if (agentConfig != null && agentConfig.getModelConfigId() == null) {
            agentConfigRepository.updateModelConfigId(userId, AgentConstants.BUILTIN_AGENT_ID, modelConfigId);
        }
    }

    private void validate(ModelConfigEntity request, boolean creating) {
        if (request == null) {
            throw new IllegalArgumentException("请求参数不能为空");
        }
        if (StringUtils.isBlank(request.getName())) {
            throw new IllegalArgumentException("配置名称不能为空");
        }
        if (StringUtils.isBlank(request.getBaseUrl())) {
            throw new IllegalArgumentException("API 地址不能为空");
        }
        if (StringUtils.isBlank(request.getModelName())) {
            throw new IllegalArgumentException("模型 ID 不能为空");
        }
        if (creating && StringUtils.isBlank(request.getApiKey())) {
            throw new IllegalArgumentException("API Key 不能为空");
        }
    }

    private String normalizeBaseUrl(String value) {
        String normalized = value.trim();
        return normalized.endsWith("/") ? normalized : normalized + "/";
    }

    private String normalizeCompletionsPath(String value) {
        return StringUtils.defaultIfBlank(StringUtils.trimToNull(value), DEFAULT_COMPLETIONS_PATH);
    }

    private String completionEndpoint(String baseUrl, String completionsPath) {
        String normalizedBase = normalizeBaseUrl(baseUrl);
        String path = normalizeCompletionsPath(completionsPath);
        return path.startsWith("/")
                ? normalizedBase.substring(0, normalizedBase.length() - 1) + path
                : normalizedBase + path;
    }

}

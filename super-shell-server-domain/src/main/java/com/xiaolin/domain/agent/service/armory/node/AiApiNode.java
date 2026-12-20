package com.xiaolin.domain.agent.service.armory.node;

import com.xiaolin.domain.agent.model.entity.ArmoryCommandEntity;
import com.xiaolin.domain.agent.model.valobj.properties.AiAgentConfigTableVO;
import com.xiaolin.domain.agent.model.valobj.AiAgentRegisterVO;
import com.xiaolin.domain.agent.service.armory.AbstractArmorySupport;
import com.xiaolin.domain.agent.service.armory.factory.DefaultArmoryFactory;
import cn.bugstack.wrench.design.framework.tree.StrategyHandler;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import com.xiaolin.domain.agent.model.valobj.LlmApiVO;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;

@Slf4j
@Service
public class AiApiNode extends AbstractArmorySupport {

    @Resource
    private ChatModelNode chatModelNode;

    @Override
    protected AiAgentRegisterVO doApply(ArmoryCommandEntity requestParameter, DefaultArmoryFactory.DynamicContext dynamicContext) throws Exception {
        log.info("Ai Agent 装配操作 - AiApiNode");

        AiAgentConfigTableVO aiAgentConfigTableVO = requestParameter.getAiAgentConfigTableVO();
        AiAgentConfigTableVO.Module.AiApi aiApiConfig = aiAgentConfigTableVO.getModule().getAiApi();

        LlmApiVO llmApi = LlmApiVO.builder()
                .baseUrl(normalizeBaseUrl(aiApiConfig.getBaseUrl(),
                        aiApiConfig.getCompletionsPath()))
                .apiKey(aiApiConfig.getApiKey())
                .build();

        dynamicContext.setLlmApi(llmApi);

        return router(requestParameter, dynamicContext);
    }

    @Override
    public StrategyHandler<ArmoryCommandEntity, DefaultArmoryFactory.DynamicContext, AiAgentRegisterVO> get(ArmoryCommandEntity requestParameter, DefaultArmoryFactory.DynamicContext dynamicContext) throws Exception {
        return chatModelNode;
    }

    /**
     * 把「渠道地址 + completions 路径」折叠成官方客户端要的 baseUrl。
     *
     * <p>OpenAI 官方客户端固定在 baseUrl 后拼 {@code /chat/completions}，
     * 而 yml 里配置的是 {@code https://api.deepseek.com} + {@code v1/chat/completions}，
     * 需要把路径前缀（v1）并入 baseUrl，避免请求落到 404。
     */
    private String normalizeBaseUrl(String baseUrl, String completionsPath) {
        if (StringUtils.isBlank(baseUrl)) {
            return baseUrl;
        }
        String trimmed = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        if (StringUtils.isNotBlank(completionsPath)
                && completionsPath.contains("/")
                && completionsPath.endsWith("chat/completions")) {
            String prefix = completionsPath.substring(0, completionsPath.indexOf("chat/completions"));
            prefix = prefix.startsWith("/") ? prefix : "/" + prefix;
            if (!prefix.equals("/") && !trimmed.endsWith(prefix)) {
                return trimmed + prefix;
            }
        }
        return trimmed;
    }
}

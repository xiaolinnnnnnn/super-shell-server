package com.xiaolin.trigger.http;

import cn.dev33.satoken.stp.StpUtil;
import com.xiaolin.api.IAgentConfigApi;
import com.xiaolin.api.dto.AgentConfigResponseDTO;
import com.xiaolin.api.dto.AgentModelBindRequestDTO;
import com.xiaolin.api.response.Response;
import com.xiaolin.domain.agent.model.entity.AgentConfigEntity;
import com.xiaolin.domain.agent.service.IAgentConfigService;
import com.xiaolin.domain.agent.service.IDynamicAgentRegistry;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.trigger.http.handler.GlobalExceptionHandler;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户智能体配置 HTTP 入口（本期只维护内置智能体 100000 的模型绑定）
 *
 * <p>业务异常与未知异常统一交由 {@link GlobalExceptionHandler} 转换。
 *
 * @author xiaolin
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/agent")
@CrossOrigin(origins = "*")
public class AgentConfigController implements IAgentConfigApi {

    @Resource
    private IAgentConfigService agentConfigService;

    @Resource
    private IDynamicAgentRegistry dynamicAgentRegistry;

    @RequestMapping(value = "config", method = RequestMethod.GET)
    @Override
    public Response<AgentConfigResponseDTO> getConfig(@RequestParam(value = "agentId", required = false) String agentId) {
        String userId = StpUtil.getLoginIdAsString();
        AgentConfigEntity config = agentConfigService.getConfig(userId, agentId);
        return Response.<AgentConfigResponseDTO>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(toResponseDTO(config, agentConfigService.isModelReady(userId, config.getAgentId())))
                .build();
    }

    @RequestMapping(value = "model", method = RequestMethod.POST)
    @Override
    public Response<AgentConfigResponseDTO> bindModel(@RequestBody AgentModelBindRequestDTO requestDTO) {
        String userId = StpUtil.getLoginIdAsString();
        String agentId = requestDTO == null ? null : requestDTO.getAgentId();
        Long modelConfigId = requestDTO == null ? null : requestDTO.getModelConfigId();
        Long previous = agentConfigService.bindModel(userId, agentId, modelConfigId);

        // 绑定切换后回收旧 / 新模型对应的运行时装配，下一次对话按新绑定重建
        if (previous != null) {
            dynamicAgentRegistry.evictByModelId(previous);
        }
        if (modelConfigId != null) {
            dynamicAgentRegistry.evictByModelId(modelConfigId);
        }

        AgentConfigEntity config = agentConfigService.getConfig(userId, agentId);
        return Response.<AgentConfigResponseDTO>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(toResponseDTO(config, agentConfigService.isModelReady(userId, config.getAgentId())))
                .build();
    }

    private AgentConfigResponseDTO toResponseDTO(AgentConfigEntity config, boolean modelReady) {
        return AgentConfigResponseDTO.builder()
                .agentId(config.getAgentId())
                .name(config.getName())
                .description(config.getDescription())
                .modelConfigId(config.getModelConfigId())
                .modelReady(modelReady)
                .build();
    }

}

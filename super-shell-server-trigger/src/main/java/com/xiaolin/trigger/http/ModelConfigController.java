package com.xiaolin.trigger.http;

import cn.dev33.satoken.stp.StpUtil;
import com.xiaolin.api.IModelConfigApi;
import com.xiaolin.api.dto.ModelConfigRequestDTO;
import com.xiaolin.api.dto.ModelConfigResponseDTO;
import com.xiaolin.api.response.Response;
import com.xiaolin.domain.agent.model.entity.ModelConfigEntity;
import com.xiaolin.domain.agent.service.IDynamicAgentRegistry;
import com.xiaolin.domain.agent.service.IModelConfigService;
import com.xiaolin.types.enums.ResponseCode;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 模型配置 HTTP 入口（用户级，按当前登录用户隔离）
 *
 * <p>业务异常与未知异常统一交由 {@link GlobalExceptionHandler} 转换。
 *
 * @author xiaolin
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/model")
@CrossOrigin(origins = "*")
public class ModelConfigController implements IModelConfigApi {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Resource
    private IModelConfigService modelConfigService;

    @Resource
    private IDynamicAgentRegistry dynamicAgentRegistry;

    @RequestMapping(value = "list", method = RequestMethod.GET)
    @Override
    public Response<List<ModelConfigResponseDTO>> list() {
        String userId = StpUtil.getLoginIdAsString();
        List<ModelConfigResponseDTO> data = modelConfigService.list(userId).stream()
                .map(this::toResponseDTO)
                .collect(Collectors.toList());
        return Response.<List<ModelConfigResponseDTO>>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(data)
                .build();
    }

    @RequestMapping(value = "save", method = RequestMethod.POST)
    @Override
    public Response<ModelConfigResponseDTO> save(@RequestBody ModelConfigRequestDTO requestDTO) {
        String userId = StpUtil.getLoginIdAsString();
        ModelConfigEntity saved = modelConfigService.save(userId, toEntity(requestDTO));
        // 配置变更后清除运行时缓存（装配的 Agent），下次请求用新配置重建
        dynamicAgentRegistry.evictByModelId(saved.getId());
        return Response.<ModelConfigResponseDTO>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(toResponseDTO(saved))
                .build();
    }

    @RequestMapping(value = "delete", method = RequestMethod.POST)
    @Override
    public Response<Void> delete(@RequestParam("id") Long id) {
        String userId = StpUtil.getLoginIdAsString();
        modelConfigService.delete(userId, id);
        dynamicAgentRegistry.evictByModelId(id);
        return Response.<Void>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info("模型配置已删除")
                .build();
    }

    @RequestMapping(value = "reveal", method = RequestMethod.POST)
    @Override
    public Response<String> reveal(@RequestParam("id") Long id) {
        String userId = StpUtil.getLoginIdAsString();
        return Response.<String>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(modelConfigService.revealApiKey(userId, id))
                .build();
    }

    @RequestMapping(value = "test", method = RequestMethod.POST)
    @Override
    public Response<String> test(@RequestBody ModelConfigRequestDTO requestDTO) {
        String userId = StpUtil.getLoginIdAsString();
        String result = modelConfigService.test(userId, toEntity(requestDTO));
        return Response.<String>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info("连接成功")
                .data(result)
                .build();
    }

    private ModelConfigResponseDTO toResponseDTO(ModelConfigEntity entity) {
        String apiKey = StringUtils.defaultString(entity.getApiKey());
        String masked = apiKey.length() <= 8
                ? "****"
                : apiKey.substring(0, 4) + "****" + apiKey.substring(apiKey.length() - 4);
        return ModelConfigResponseDTO.builder()
                .id(entity.getId())
                .name(entity.getName())
                .baseUrl(entity.getBaseUrl())
                .modelName(entity.getModelName())
                .completionsPath(entity.getCompletionsPath())
                .reasoningEffort(entity.getReasoningEffort())
                .hasApiKey(StringUtils.isNotBlank(apiKey))
                .apiKeyMasked(masked)
                .createdAt(entity.getCreatedAt() != null ? entity.getCreatedAt().format(FMT) : null)
                .updatedAt(entity.getUpdatedAt() != null ? entity.getUpdatedAt().format(FMT) : null)
                .build();
    }

    private ModelConfigEntity toEntity(ModelConfigRequestDTO dto) {
        if (dto == null) {
            throw new IllegalArgumentException("请求参数不能为空");
        }
        return ModelConfigEntity.builder()
                .id(dto.getId())
                .name(StringUtils.trimToNull(dto.getName()))
                .baseUrl(StringUtils.trimToNull(dto.getBaseUrl()))
                .apiKey(StringUtils.trimToNull(dto.getApiKey()))
                .modelName(StringUtils.trimToNull(dto.getModelName()))
                .completionsPath(StringUtils.trimToNull(dto.getCompletionsPath()))
                .reasoningEffort(StringUtils.trimToNull(dto.getReasoningEffort()))
                .build();
    }

}

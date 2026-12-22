package com.xiaolin.trigger.http;

import cn.dev33.satoken.stp.StpUtil;
import com.xiaolin.api.IAgentApi;
import com.xiaolin.api.dto.*;
import com.xiaolin.api.response.Response;
import com.xiaolin.cases.IAgentReActServiceCase;
import com.xiaolin.domain.agent.model.entity.AgentConfigEntity;
import com.xiaolin.domain.agent.model.valobj.properties.AiAgentConfigTableVO;
import com.xiaolin.domain.agent.service.IChatService;
import com.xiaolin.domain.agent.service.IPromptService;
import com.xiaolin.domain.agent.service.IAgentConfigService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import com.xiaolin.trigger.http.handler.GlobalExceptionHandler;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

import jakarta.annotation.Resource;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 智能体服务 HTTP 入口
 *
 * <p>职责边界：只做入参补全、委托 case 层与出入参转换；当前用户一律取自登录态（Sa-Token），
 * 不再从请求体 / 查询参数读取 userId。业务异常与未知异常统一交由 {@link GlobalExceptionHandler} 转换。
 *
 * @author xiaolin
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/")
@CrossOrigin(origins = "*")
public class AgentController implements IAgentApi {

    /** 智能体装配与会话管理（会话创建、配置查询） */
    @Resource
    private IChatService chatService;

    /** 用户智能体配置（模型绑定状态） */
    @Resource
    private IAgentConfigService agentConfigService;

    /** 提示词服务（提示词增强） */
    @Resource
    private IPromptService promptService;

    /** ReAct 对话编排（流式 / 非流式） */
    @Resource
    private IAgentReActServiceCase aiAgentReActServiceCase;

    @RequestMapping(value = "query_ai_agent_config_list", method = RequestMethod.GET)
    @Override
    public Response<List<AiAgentConfigResponseDTO>> queryAiAgentConfigList() {
        String userId = StpUtil.getLoginIdAsString();
        log.info("查询智能体配置列表 userId={}", userId);

        List<AiAgentConfigTableVO.Agent> agentConfigs = chatService.queryAiAgentConfigList();

        List<AiAgentConfigResponseDTO> responseDTOS = agentConfigs.stream().map(agentConfig -> {
            AiAgentConfigResponseDTO responseDTO = new AiAgentConfigResponseDTO();
            responseDTO.setAgentId(agentConfig.getAgentId());
            responseDTO.setAgentName(agentConfig.getAgentName());
            responseDTO.setAgentDesc(agentConfig.getAgentDesc());
            AgentConfigEntity userAgentConfig = agentConfigService.getConfig(userId, agentConfig.getAgentId());
            responseDTO.setModelConfigId(userAgentConfig.getModelConfigId());
            responseDTO.setModelReady(agentConfigService.isModelReady(userId, agentConfig.getAgentId()));
            return responseDTO;
        }).collect(Collectors.toList());

        return Response.<List<AiAgentConfigResponseDTO>>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(responseDTOS)
                .build();
    }

    @RequestMapping(value = "create_session", method = RequestMethod.POST)
    @Override
    public Response<CreateSessionResponseDTO> createSession(@RequestBody CreateSessionRequestDTO requestDTO) {
        String userId = StpUtil.getLoginIdAsString();
        String agentId = requestDTO == null ? null : requestDTO.getAgentId();
        log.info("创建会话 agentId:{} userId:{}", agentId, userId);
        String sessionId = chatService.createSession(userId, agentId);

        CreateSessionResponseDTO responseDTO = new CreateSessionResponseDTO();
        responseDTO.setSessionId(sessionId);

        return Response.<CreateSessionResponseDTO>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(responseDTO)
                .build();
    }

    @RequestMapping(value = "create_session", method = RequestMethod.GET)
    public Response<CreateSessionResponseDTO> createSession(@RequestParam("agentId") String agentId) {
        CreateSessionRequestDTO requestDTO = new CreateSessionRequestDTO();
        requestDTO.setAgentId(agentId);
        return createSession(requestDTO);
    }

    @RequestMapping(value = "chat", method = RequestMethod.POST)
    @Override
    public Response<ChatResponseDTO> chat(@RequestBody ChatRequestDTO requestDTO) {
        String userId = StpUtil.getLoginIdAsString();
        log.info("非流式对话 agentId:{} userId:{} sessionId:{}",
                requestDTO.getAgentId(), userId, requestDTO.getSessionId());

        // 入参补全：未指定会话时先创建，ReAct 链路依赖 sessionId 做上下文与记忆
        if (StringUtils.isBlank(requestDTO.getSessionId())) {
            requestDTO.setSessionId(chatService.createSession(userId, requestDTO.getAgentId()));
        }

        String content = aiAgentReActServiceCase.chat(userId, requestDTO);

        ChatResponseDTO responseDTO = new ChatResponseDTO();
        responseDTO.setContent(content);

        return Response.<ChatResponseDTO>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(responseDTO)
                .build();
    }

    /**
     * AI 流式事件接口；逻辑编排已下沉到 case 层（ReAct 引擎），此处只做入参补全、委托与异常兜底。
     *
     * <p>流式接口的异常需要落到 emitter（让客户端按 SSE 收尾），不交给统一异常处理返回 JSON。
     */
    @RequestMapping(value = "chat_stream", method = RequestMethod.POST)
    @Override
    public ResponseBodyEmitter chatStream(@RequestBody ChatRequestDTO requestDTO) {
        try {
            String userId = StpUtil.getLoginIdAsString();
            log.info("流式对话 agentId:{} userId:{} sessionId:{} terminalSessionId:{}",
                    requestDTO.getAgentId(), userId, requestDTO.getSessionId(),
                    requestDTO.getTerminalSessionId());

            // 入参补全：未指定会话时先创建，ReAct 链路依赖 sessionId 做上下文与记忆
            if (StringUtils.isBlank(requestDTO.getSessionId())) {
                requestDTO.setSessionId(chatService.createSession(userId, requestDTO.getAgentId()));
            }

            return aiAgentReActServiceCase.chatStream(userId, requestDTO);

        } catch (AppException e) {
            log.warn("流式对话被拒绝 code={} info={}", e.getCode(), e.getInfo());
            ResponseBodyEmitter emitter = new ResponseBodyEmitter();
            emitter.completeWithError(e);
            return emitter;
        } catch (Exception e) {
            log.error("流式对话初始化失败", e);
            ResponseBodyEmitter emitter = new ResponseBodyEmitter();
            emitter.completeWithError(new IllegalStateException("对话启动失败，请稍后重试", e));
            return emitter;
        }
    }

    /**
     * 历史会话列表（chat_session 表）。
     */
    @RequestMapping(value = "session_list", method = RequestMethod.GET)
    public Response<List<Map<String, Object>>> sessionList(
            @RequestParam(value = "agentId", required = false) String agentId,
            @RequestParam(value = "limit", defaultValue = "20") int limit) {
        String userId = StpUtil.getLoginIdAsString();
        List<Map<String, Object>> list = chatService.querySessionList(agentId, userId, limit)
                .stream()
                .map(item -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", item.getId());
                    row.put("agentId", item.getAgentId());
                    row.put("userId", item.getUserId());
                    row.put("title", item.getTitle());
                    row.put("messageCount", item.getMessageCount());
                    row.put("createdAt", item.getCreatedAt());
                    row.put("updatedAt", item.getUpdatedAt());
                    return row;
                })
                .collect(Collectors.toList());

        return Response.<List<Map<String, Object>>>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(list)
                .build();
    }

    /**
     * 会话消息列表（chat_message 表，时间正序），供前端恢复历史对话。
     */
    @RequestMapping(value = "session_messages", method = RequestMethod.GET)
    public Response<List<Map<String, Object>>> sessionMessages(
            @RequestParam("sessionId") String sessionId,
            @RequestParam(value = "limit", defaultValue = "100") int limit,
            @RequestParam(value = "beforeId", required = false) Long beforeId) {
        String userId = StpUtil.getLoginIdAsString();
        List<Map<String, Object>> list = (beforeId == null
                ? chatService.queryMessageList(userId, sessionId, limit)
                : chatService.queryMessagesBefore(userId, sessionId, beforeId, limit))
                .stream()
                .map(item -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", item.getId());
                    row.put("sessionId", item.getSessionId());
                    row.put("role", item.getRole());
                    row.put("content", item.getContent());
                    row.put("toolName", item.getToolName());
                    row.put("toolCallId", item.getToolCallId());
                    row.put("createdAt", item.getCreatedAt());
                    return row;
                })
                .collect(Collectors.toList());

        return Response.<List<Map<String, Object>>>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(list)
                .build();
    }

    /**
     * 取消当前会话正在进行的对话。
     */
    @RequestMapping(value = "chat_cancel", method = RequestMethod.POST)
    public Response<Void> chatCancel(@RequestParam("sessionId") String sessionId) {
        String userId = StpUtil.getLoginIdAsString();
        boolean cancelled = aiAgentReActServiceCase.cancel(userId, sessionId);
        return Response.<Void>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(cancelled ? "已终止当前对话" : "当前没有进行中的对话")
                .build();
    }

    /**
     * 删除会话：级联清理消息、里程碑、ADK Session 与终端绑定。
     */
    @RequestMapping(value = "delete_session", method = RequestMethod.POST)
    public Response<Void> deleteSession(@RequestParam("sessionId") String sessionId) {
        String userId = StpUtil.getLoginIdAsString();
        chatService.deleteSession(userId, sessionId);
        return Response.<Void>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info("会话已删除")
                .build();
    }

    /**
     * 重命名会话。
     */
    @RequestMapping(value = "rename_session", method = RequestMethod.POST)
    public Response<Void> renameSession(@RequestParam("sessionId") String sessionId,
                                        @RequestParam("title") String title) {
        String userId = StpUtil.getLoginIdAsString();
        chatService.renameSession(userId, sessionId, title);
        return Response.<Void>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info("已重命名")
                .build();
    }

    /**
     * 增强提示词：结合会话上下文、意图识别与用户绑定模型输出优化后的提示词。
     *
     * <p>优先读取 JSON 请求体（{@link PromptEnhanceRequestDTO}），同时兼容旧的 prompt 查询参数调用。
     */
    @RequestMapping(value = "enhance_prompt", method = RequestMethod.POST)
    public Response<String> enhancePrompt(
            @RequestBody(required = false) PromptEnhanceRequestDTO requestDTO,
            @RequestParam(value = "prompt", required = false) String prompt,
            @RequestParam(value = "agentId", required = false) String agentId,
            @RequestParam(value = "sessionId", required = false) String sessionId,
            @RequestParam(value = "terminalSessionId", required = false) String terminalSessionId) {
        String userId = StpUtil.getLoginIdAsString();
        String finalPrompt = requestDTO != null ? requestDTO.getPrompt() : prompt;
        String finalAgentId = StringUtils.defaultIfBlank(
                requestDTO != null ? requestDTO.getAgentId() : null, agentId);
        String finalSessionId = StringUtils.defaultIfBlank(
                requestDTO != null ? requestDTO.getSessionId() : null, sessionId);
        String finalTerminalId = StringUtils.defaultIfBlank(
                requestDTO != null ? requestDTO.getTerminalSessionId() : null, terminalSessionId);
        log.info("增强提示词 userId={} sessionId={} agentId={} promptLength={}",
                userId, finalSessionId, finalAgentId, finalPrompt == null ? 0 : finalPrompt.length());

        String optimized = promptService.enhancePrompt(
                userId, finalAgentId, finalSessionId, finalPrompt, finalTerminalId);
        return Response.<String>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info("提示词已增强")
                .data(optimized)
                .build();
    }
}

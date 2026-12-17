package com.xiaolin.trigger.http;

import com.xiaolin.api.IAgentApi;
import com.xiaolin.api.dto.*;
import com.xiaolin.api.response.Response;
import com.xiaolin.cases.IAgentReActServiceCase;
import com.xiaolin.domain.agent.model.valobj.AiAgentConfigTableVO;
import com.xiaolin.domain.agent.service.IChatService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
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
 * <p>职责边界：只做入参补全、委托 case 层、出入参转换与异常封装；
 * 对话编排（ReAct 循环、上下文与记忆）全部由 case 层承担。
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

    /** ReAct 对话编排（流式 / 非流式） */
    @Resource
    private IAgentReActServiceCase aiAgentReActServiceCase;

    @RequestMapping(value = "query_ai_agent_config_list", method = RequestMethod.GET)
    @Override
    public Response<List<AiAgentConfigResponseDTO>> queryAiAgentConfigList() {
        try {
            log.info("查询智能体配置列表");

            List<AiAgentConfigTableVO.Agent> agentConfigs = chatService.queryAiAgentConfigList();

            List<AiAgentConfigResponseDTO> responseDTOS = agentConfigs.stream().map(agentConfig -> {
                AiAgentConfigResponseDTO responseDTO = new AiAgentConfigResponseDTO();
                responseDTO.setAgentId(agentConfig.getAgentId());
                responseDTO.setAgentName(agentConfig.getAgentName());
                responseDTO.setAgentDesc(agentConfig.getAgentDesc());
                return responseDTO;
            }).collect(Collectors.toList());

            return Response.<List<AiAgentConfigResponseDTO>>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(responseDTOS)
                    .build();

        } catch (AppException e) {
            log.error("查询智能体配置列表异常", e);
            return Response.<List<AiAgentConfigResponseDTO>>builder()
                    .code(e.getCode())
                    .info(e.getInfo())
                    .build();
        } catch (Exception e) {
            log.error("查询智能体配置列表失败", e);
            return Response.<List<AiAgentConfigResponseDTO>>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    @RequestMapping(value = "create_session", method = RequestMethod.POST)
    @Override
    public Response<CreateSessionResponseDTO> createSession(@RequestBody CreateSessionRequestDTO requestDTO) {
        try {
            log.info("创建会话 agentId:{} userId:{}", requestDTO.getAgentId(), requestDTO.getUserId());
            String sessionId = chatService.createSession(requestDTO.getAgentId(), requestDTO.getUserId());

            CreateSessionResponseDTO responseDTO = new CreateSessionResponseDTO();
            responseDTO.setSessionId(sessionId);

            return Response.<CreateSessionResponseDTO>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(responseDTO)
                    .build();
        } catch (AppException e) {
            log.error("创建会话异常 agentId:{} userId:{}", requestDTO.getAgentId(), requestDTO.getUserId(), e);
            return Response.<CreateSessionResponseDTO>builder()
                    .code(e.getCode())
                    .info(e.getInfo())
                    .build();
        } catch (Exception e) {
            log.error("创建会话失败 agentId:{} userId:{}", requestDTO.getAgentId(), requestDTO.getUserId(), e);
            return Response.<CreateSessionResponseDTO>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    @RequestMapping(value = "create_session", method = RequestMethod.GET)
    public Response<CreateSessionResponseDTO> createSession(@RequestParam("agentId") String agentId, @RequestParam("userId") String userId) {
        CreateSessionRequestDTO requestDTO = new CreateSessionRequestDTO();
        requestDTO.setAgentId(agentId);
        requestDTO.setUserId(userId);
        return createSession(requestDTO);
    }

    @RequestMapping(value = "chat", method = RequestMethod.POST)
    @Override
    public Response<ChatResponseDTO> chat(@RequestBody ChatRequestDTO requestDTO) {
        try {
            log.info("非流式对话 agentId:{} userId:{} sessionId:{}",
                    requestDTO.getAgentId(), requestDTO.getUserId(), requestDTO.getSessionId());

            // 入参补全：未指定会话时先创建，ReAct 链路依赖 sessionId 做上下文与记忆
            if (StringUtils.isBlank(requestDTO.getSessionId())) {
                requestDTO.setSessionId(chatService.createSession(requestDTO.getAgentId(), requestDTO.getUserId()));
            }

            String content = aiAgentReActServiceCase.chat(requestDTO);

            ChatResponseDTO responseDTO = new ChatResponseDTO();
            responseDTO.setContent(content);

            return Response.<ChatResponseDTO>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(responseDTO)
                    .build();
        } catch (AppException e) {
            log.error("非流式对话异常", e);
            return Response.<ChatResponseDTO>builder()
                    .code(e.getCode())
                    .info(e.getInfo())
                    .build();
        } catch (Exception e) {
            log.error("非流式对话失败 agentId:{} userId:{}", requestDTO.getAgentId(), requestDTO.getUserId(), e);
            return Response.<ChatResponseDTO>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    /**
     * AI 流式事件接口；逻辑编排已下沉到 case 层（ReAct 引擎），此处只做入参补全、委托与异常兜底。
     */
    @RequestMapping(value = "chat_stream", method = RequestMethod.POST)
    @Override
    public ResponseBodyEmitter chatStream(@RequestBody ChatRequestDTO requestDTO) {
        try {
            log.info("流式对话 agentId:{} userId:{} sessionId:{} terminalSessionId:{}",
                    requestDTO.getAgentId(), requestDTO.getUserId(), requestDTO.getSessionId(),
                    requestDTO.getTerminalSessionId());

            // 入参补全：未指定会话时先创建，ReAct 链路依赖 sessionId 做上下文与记忆
            if (StringUtils.isBlank(requestDTO.getSessionId())) {
                requestDTO.setSessionId(chatService.createSession(requestDTO.getAgentId(), requestDTO.getUserId()));
            }

            return aiAgentReActServiceCase.chatStream(requestDTO);

        } catch (Exception e) {
            log.error("流式对话初始化失败 agentId:{} userId:{}", requestDTO.getAgentId(), requestDTO.getUserId(), e);
            ResponseBodyEmitter emitter = new ResponseBodyEmitter();
            emitter.completeWithError(e);
            return emitter;
        }
    }

    /**
     * 历史会话列表（chat_session 表）。
     *
     * <p>前端刷新后用它恢复会话 tab；数据来源就是 create_session 时落库的会话元信息。
     */
    @RequestMapping(value = "session_list", method = RequestMethod.GET)
    public Response<List<Map<String, Object>>> sessionList(
            @RequestParam(value = "agentId", required = false) String agentId,
            @RequestParam(value = "userId", defaultValue = "default") String userId,
            @RequestParam(value = "limit", defaultValue = "20") int limit) {
        try {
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
        } catch (AppException e) {
            log.error("查询历史会话异常 userId={}", userId, e);
            return Response.<List<Map<String, Object>>>builder()
                    .code(e.getCode())
                    .info(e.getInfo())
                    .build();
        } catch (Exception e) {
            log.error("查询历史会话失败 userId={}", userId, e);
            return Response.<List<Map<String, Object>>>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    /**
     * 会话消息列表（chat_message 表，时间正序），供前端恢复历史对话。
     */
    @RequestMapping(value = "session_messages", method = RequestMethod.GET)
    public Response<List<Map<String, Object>>> sessionMessages(
            @RequestParam("sessionId") String sessionId,
            @RequestParam(value = "limit", defaultValue = "100") int limit,
            @RequestParam(value = "beforeId", required = false) Long beforeId) {
        try {
            List<Map<String, Object>> list = (beforeId == null
                    ? chatService.queryMessageList(sessionId, limit)
                    : chatService.queryMessagesBefore(sessionId, beforeId, limit))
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
        } catch (Exception e) {
            log.error("查询会话消息失败 sessionId={}", sessionId, e);
            return Response.<List<Map<String, Object>>>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    /**
     * 取消当前会话正在进行的对话。
     *
     * <p>幂等：没有进行中的对话时也返回成功，只是 info 里说明一下，
     * 避免前端「点停止时刚好已经结束」被当成错误弹窗。
     */
    @RequestMapping(value = "chat_cancel", method = RequestMethod.POST)
    public Response<Void> chatCancel(@RequestParam("sessionId") String sessionId) {
        try {
            boolean cancelled = aiAgentReActServiceCase.cancel(sessionId);
            return Response.<Void>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(cancelled ? "已终止当前对话" : "当前没有进行中的对话")
                    .build();
        } catch (Exception e) {
            log.error("取消对话失败 sessionId={}", sessionId, e);
            return Response.<Void>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info("取消失败: " + e.getMessage())
                    .build();
        }
    }

    /**
     * 删除会话：级联清理消息、里程碑、ADK Session 与终端绑定。
     */
    @RequestMapping(value = "delete_session", method = RequestMethod.POST)
    public Response<Void> deleteSession(@RequestParam("sessionId") String sessionId) {
        try {
            chatService.deleteSession(sessionId);
            return Response.<Void>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info("会话已删除")
                    .build();
        } catch (IllegalArgumentException e) {
            return Response.<Void>builder()
                    .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                    .info(e.getMessage())
                    .build();
        } catch (Exception e) {
            log.error("删除会话失败 sessionId={}", sessionId, e);
            return Response.<Void>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info("删除失败: " + e.getMessage())
                    .build();
        }
    }

    /**
     * 重命名会话。
     */
    @RequestMapping(value = "rename_session", method = RequestMethod.POST)
    public Response<Void> renameSession(@RequestParam("sessionId") String sessionId,
                                        @RequestParam("title") String title) {
        try {
            chatService.renameSession(sessionId, title);
            return Response.<Void>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info("已重命名")
                    .build();
        } catch (IllegalArgumentException e) {
            return Response.<Void>builder()
                    .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                    .info(e.getMessage())
                    .build();
        } catch (Exception e) {
            log.error("重命名会话失败 sessionId={}", sessionId, e);
            return Response.<Void>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info("重命名失败: " + e.getMessage())
                    .build();
        }
    }
}

package com.xiaolin.cases.react;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaolin.api.dto.ChatRequestDTO;
import com.xiaolin.api.dto.ReActEventDTO;
import com.xiaolin.api.dto.ReActResultDTO;
import com.xiaolin.cases.IAIAgentReActServiceCase;
import com.xiaolin.cases.react.factory.DefaultReActFactory;
import com.xiaolin.cases.react.node.RootNode;
import com.xiaolin.domain.agent.service.armory.matter.tools.SshExecuteAdkTool;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

import jakarta.annotation.Resource;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * AI 智能体 ReAct 执行服务实现
 *
 * <p>职责：
 * - 流式对话（SSE）：创建 emitter → 心跳保活 → 创建动态上下文 → 走节点链路 → 收尾并关闭连接
 * - 普通对话（非流式）：直接调用节点链路，异常统一抛 {@link AppException} 交由 trigger 层封装
 *
 * <p>节点链路：
 * RootNode → AiCallNode → ToolCallNode → LoopDecisionNode → UserFeedbackNode
 *
 * @author xiaolin
 */
@Slf4j
@Service
public class AIAgentReActServiceCase implements IAIAgentReActServiceCase {

    /** 流式对话超时时间：AI 推理 + SSH 命令执行可能耗时较长 */
    private static final long STREAM_TIMEOUT_MILLIS = 10 * 60 * 1000L;

    /** SSE 心跳间隔，防止浏览器 / 代理在长时间推理中断开连接 */
    private static final long HEARTBEAT_INTERVAL_MILLIS = 15 * 1000L;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Resource(name = "reactRootNode")
    private RootNode rootNode;

    @Override
    public ResponseBodyEmitter chatStream(ChatRequestDTO requestDTO) {
        ResponseBodyEmitter emitter = createEmitter();

        try {
            log.info("ReAct 流式对话开始 - agentId:{} userId:{} sessionId:{} terminalSessionId:{}",
                    requestDTO.getAgentId(), requestDTO.getUserId(),
                    requestDTO.getSessionId(), requestDTO.getTerminalSessionId());

            // 1. 初始化动态上下文（绑定 SSE 发射器）
            DefaultReActFactory.DynamicContext dynamicContext = DefaultReActFactory.DynamicContext.builder()
                    .sessionId(requestDTO.getSessionId())
                    .userId(requestDTO.getUserId())
                    .agentId(requestDTO.getAgentId())
                    .terminalSessionId(requestDTO.getTerminalSessionId())
                    .emitter(emitter)
                    .build();

            // 2. 异步执行节点链路（避免阻塞 HTTP 线程）
            getStreamThread(requestDTO, dynamicContext, emitter).start();

        } catch (Exception e) {
            log.error("ReAct 流式对话初始化失败", e);
            emitter.completeWithError(e);
        }

        return emitter;
    }

    @Override
    public String chat(ChatRequestDTO requestDTO) {
        log.info("ReAct 普通对话开始 - agentId:{} userId:{} sessionId:{}",
                requestDTO.getAgentId(), requestDTO.getUserId(), requestDTO.getSessionId());

        try {
            // 非流式对话不绑定 emitter，节点内的 SSE 发射方法会自动跳过
            DefaultReActFactory.DynamicContext dynamicContext = DefaultReActFactory.DynamicContext.builder()
                    .sessionId(requestDTO.getSessionId())
                    .userId(requestDTO.getUserId())
                    .agentId(requestDTO.getAgentId())
                    .terminalSessionId(requestDTO.getTerminalSessionId())
                    .build();

            ReActResultDTO result = rootNode.apply(requestDTO, dynamicContext);
            String finalResponse = result != null ? result.getFinalResponse() : null;
            if (finalResponse == null || finalResponse.isBlank()) {
                throw new AppException(ResponseCode.UN_ERROR.getCode(), "对话未产生有效回复");
            }

            log.info("ReAct 普通对话完成 - 步数:{}, 工具调用:{}",
                    result.getTotalSteps(), result.getTotalToolCalls());
            return finalResponse;

        } catch (AppException e) {
            log.error("ReAct 普通对话失败 - agentId:{} userId:{}，错误码:{}，原因:{}",
                    requestDTO.getAgentId(), requestDTO.getUserId(), e.getCode(), e.getInfo());
            throw e;
        } catch (Exception e) {
            log.error("ReAct 普通对话异常 - agentId:{} userId:{}", requestDTO.getAgentId(), requestDTO.getUserId(), e);
            throw new AppException(ResponseCode.UN_ERROR.getCode(), e.getMessage(), e);
        } finally {
            SshExecuteAdkTool.clearCurrentTerminalSession();
        }
    }

    /**
     * 创建 SSE 发射器；抽成方法便于单元测试替换
     */
    protected ResponseBodyEmitter createEmitter() {
        return new ResponseBodyEmitter(STREAM_TIMEOUT_MILLIS);
    }

    /**
     * 构建流式执行线程：执行节点链路、收尾关闭连接、清理现场
     */
    private Thread getStreamThread(ChatRequestDTO requestDTO,
                                   DefaultReActFactory.DynamicContext dynamicContext,
                                   ResponseBodyEmitter emitter) {

        AtomicBoolean streaming = new AtomicBoolean(true);
        Thread heartbeatThread = buildHeartbeatThread(emitter, streaming, requestDTO.getSessionId());

        Thread streamThread = new Thread(() -> {
            heartbeatThread.start();
            try {
                ReActResultDTO result = rootNode.apply(requestDTO, dynamicContext);
                log.info("ReAct 流式对话完成 - 步数:{}, 工具调用:{}, stopReason:{}",
                        result.getTotalSteps(), result.getTotalToolCalls(), result.getStopReason());

                // done 事件已由 UserFeedbackNode 发出，这里负责关闭连接
                emitter.complete();

            } catch (Exception e) {
                log.error("ReAct 流式对话异常 - sessionId:{}", requestDTO.getSessionId(), e);
                sendErrorEvent(emitter, e.getMessage());
                emitter.completeWithError(e);
            } finally {
                streaming.set(false);
                heartbeatThread.interrupt();
                SshExecuteAdkTool.clearCurrentTerminalSession();
            }
        }, "react-stream-" + requestDTO.getSessionId());
        streamThread.setDaemon(true);
        return streamThread;
    }

    /**
     * 构建心跳线程：AI 推理期间定期发送 SSE 注释行保活
     */
    private Thread buildHeartbeatThread(ResponseBodyEmitter emitter, AtomicBoolean streaming, String sessionId) {
        Thread heartbeatThread = new Thread(() -> {
            while (streaming.get()) {
                try {
                    Thread.sleep(HEARTBEAT_INTERVAL_MILLIS);
                    if (!streaming.get()) {
                        return;
                    }
                    emitter.send(": heartbeat\n\n");
                } catch (InterruptedException e) {
                    return;
                } catch (Exception e) {
                    // 连接已关闭，结束心跳
                    return;
                }
            }
        }, "react-heartbeat-" + sessionId);
        heartbeatThread.setDaemon(true);
        return heartbeatThread;
    }

    /**
     * 发送错误事件（连接仍然可用时尽力下发）
     */
    private void sendErrorEvent(ResponseBodyEmitter emitter, String message) {
        try {
            ReActEventDTO event = new ReActEventDTO();
            event.setEvent("error");
            event.setContent(message);
            emitter.send(objectMapper.writeValueAsString(event) + "\n");
        } catch (Exception e) {
            log.warn("发送错误事件失败: {}", e.getMessage());
        }
    }

}

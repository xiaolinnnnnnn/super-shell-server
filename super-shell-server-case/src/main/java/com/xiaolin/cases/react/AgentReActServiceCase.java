package com.xiaolin.cases.react;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaolin.api.dto.ChatRequestDTO;
import com.xiaolin.api.dto.ReActEventDTO;
import com.xiaolin.api.dto.ReActResultDTO;
import com.xiaolin.cases.IAgentReActServiceCase;
import com.xiaolin.cases.react.factory.DefaultReActFactory;
import com.xiaolin.cases.react.node.RootNode;
import com.xiaolin.domain.agent.model.entity.TurnEntity;
import com.xiaolin.domain.agent.service.IChatService;
import com.xiaolin.domain.agent.service.ITurnControlService;
import com.xiaolin.domain.agent.service.armory.matter.tools.ssh.SshExecuteAdkTool;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import jakarta.annotation.Resource;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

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
public class AgentReActServiceCase implements IAgentReActServiceCase {

    /** 流式对话超时时间：AI 推理 + SSH 命令执行可能耗时较长 */
    private static final long STREAM_TIMEOUT_MILLIS = 10 * 60 * 1000L;

    /** SSE 心跳间隔，防止浏览器 / 代理在长时间推理中断开连接 */
    private static final long HEARTBEAT_INTERVAL_MILLIS = 15 * 1000L;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Resource(name = "reactRootNode")
    private RootNode rootNode;
    
    @Resource
    private ITurnControlService turnControlService;

    @Resource
    private IChatService chatService;

    @Override
    public ResponseBodyEmitter chatStream(String userId, ChatRequestDTO requestDTO) {
        ResponseBodyEmitter emitter = createEmitter();
        TurnEntity turn = null;

        try {
            // 先校验会话归属：不属于当前用户的会话按不存在处理
            chatService.getOwnedSession(userId, requestDTO.getSessionId());
            log.info("ReAct 流式对话开始 - agentId:{} userId:{} sessionId:{} terminalSessionId:{}",
                    requestDTO.getAgentId(), userId,
                    requestDTO.getSessionId(), requestDTO.getTerminalSessionId());

            // 0. 同会话轮次串行
            turn = turnControlService.begin(requestDTO.getSessionId());
            if (turn == null) {
                log.warn("会话正在生成中，拒绝并发请求 sessionId={}", requestDTO.getSessionId());
                sendBusyEvent(emitter);
                emitter.complete();
                return emitter;
            }

            // 1. 初始化动态上下文（绑定 SSE 发射器）
            DefaultReActFactory.DynamicContext dynamicContext = DefaultReActFactory.DynamicContext.builder()
                    .sessionId(requestDTO.getSessionId())
                    .userId(userId)
                    .agentId(requestDTO.getAgentId())
                    .terminalSessionId(requestDTO.getTerminalSessionId())
                    .emitter(emitter)
                    .build();

            /*
             * 2. 客户端断连则取消本轮。
             *
             * 关标签页 / 断网 / 进程被杀时，客户端不会发停止信号，要防止后端仍在调用模型
             * 连接写失败与心跳失败都会落到这里，走和「停止」完全一样的取消路径。
             */
            AtomicBoolean finished = new AtomicBoolean(false);
            registerClientDisconnectHandlers(emitter, requestDTO.getSessionId(), turn, finished);

            // 3. 异步执行节点链路（避免阻塞 HTTP 线程）
            getStreamThread(requestDTO, dynamicContext, emitter, turn, finished).start();

        } catch (Exception e) {
            turnControlService.end(turn);
            log.error("ReAct 流式对话初始化失败", e);
            emitter.completeWithError(e);
        }

        return emitter;
    }

    @Override
    public String chat(String userId, ChatRequestDTO requestDTO) {
        log.info("ReAct 普通对话开始 - agentId:{} userId:{} sessionId:{}",
                requestDTO.getAgentId(), userId, requestDTO.getSessionId());

        // 先校验会话归属
        chatService.getOwnedSession(userId, requestDTO.getSessionId());

        TurnEntity turn = turnControlService.begin(requestDTO.getSessionId());
        if (turn == null) {
            throw new AppException(ResponseCode.UN_ERROR.getCode(), "该会话正在生成中，请稍后再试");
        }
        turn.bindThread(Thread.currentThread());

        try {
            // 非流式对话不绑定 emitter，节点内的 SSE 发射方法会自动跳过
            DefaultReActFactory.DynamicContext dynamicContext = DefaultReActFactory.DynamicContext.builder()
                    .sessionId(requestDTO.getSessionId())
                    .userId(userId)
                    .agentId(requestDTO.getAgentId())
                    .terminalSessionId(requestDTO.getTerminalSessionId())
                    .build();

            ReActResultDTO result = rootNode.apply(requestDTO, dynamicContext);
            String finalResponse = result != null ? result.getFinalResponse() : null;
            if (finalResponse == null || finalResponse.isBlank()) {
                /*
                 * 把链路内部的失败原因带出去：调用方（含前端降级逻辑）需要靠它区分
                 * 「会话失效」「模型鉴权失败」这类可自愈的错误和真正的空回复。
                 */
                String cause = dynamicContext.getErrorMessage();
                throw new AppException(ResponseCode.UN_ERROR.getCode(),
                        cause == null || cause.isBlank() ? "对话未产生有效回复" : cause);
            }

            log.info("ReAct 普通对话完成 - 步数:{}, 工具调用:{}",
                    result.getTotalSteps(), result.getTotalToolCalls());
            return finalResponse;

        } catch (AppException e) {
            log.error("ReAct 普通对话失败 - agentId:{} userId:{}，错误码:{}，原因:{}",
                    requestDTO.getAgentId(), userId, e.getCode(), e.getInfo());
            throw e;
        } catch (Exception e) {
            log.error("ReAct 普通对话异常 - agentId:{} userId:{}", requestDTO.getAgentId(), userId, e);
            throw new AppException(ResponseCode.UN_ERROR.getCode(), "对话执行失败，请稍后重试", e);
        } finally {
            turnControlService.end(turn);
            SshExecuteAdkTool.clearCurrentTerminalSession();
        }
    }

    @Override
    public boolean cancel(String userId, String sessionId) {
        if (StringUtils.isBlank(sessionId)) {
            return false;
        }
        // 校验会话归属
        chatService.getOwnedSession(userId, sessionId);
        return turnControlService.cancel(sessionId);
    }

    /**
     * 同会话并发被拒绝时回一帧 error，前端按「正在生成中」提示，不用等超时。
     */
    private void sendBusyEvent(ResponseBodyEmitter emitter) {
        sendEvent(emitter, "error", "当前会话正在生成回复，请稍等。");
    }

    /**
     * 注册「客户端断连」处理：连接写失败 / 异步超时都按取消处理。
     *
     * 与用户点「停止」走同一条路径（{@link ITurnControlService#cancel(String)}）：
     * 标记取消 → dispose 事件流 → interrupt 线程 → 回滚半截历史 → 释放运行槽。
     */
    private void registerClientDisconnectHandlers(ResponseBodyEmitter emitter,
                                                  String sessionId,
                                                  TurnEntity turn,
                                                  AtomicBoolean finished) {
        emitter.onError(error -> {
            // 主动收尾（completeWithError）也会触发 onError，这里不能误判成断连
            if (finished.get() || turn.isCancelled()) {
                return;
            }
            log.info("[client-gone] SSE 写失败，按客户端断连取消本轮 sessionId={} error={}",
                    sessionId, error == null ? "" : error.getMessage());
            turnControlService.cancel(sessionId);
        });
        emitter.onTimeout(() -> {
            if (finished.get() || turn.isCancelled()) {
                return;
            }
            log.info("[client-gone] SSE 超时（客户端长时间无响应），取消本轮 sessionId={}", sessionId);
            turnControlService.cancel(sessionId);
            completeQuietly(emitter, true);
        });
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
                                   ResponseBodyEmitter emitter,
                                   TurnEntity turn,
                                   AtomicBoolean finished) {

        AtomicBoolean streaming = new AtomicBoolean(true);
        /*
         * 客户端心跳探针
         */
        Thread heartbeatThread = buildHeartbeatThread(emitter, streaming, requestDTO.getSessionId(),
                () -> {
                    if (finished.get() || turn.isCancelled()) {
                        return;
                    }
                    log.info("[client-gone] 心跳写失败，按客户端断连取消本轮 sessionId={}",
                            requestDTO.getSessionId());
                    // 注释行写入失败，说明客户端断开连接
                    turnControlService.cancel(requestDTO.getSessionId());
                });

        Thread streamThread = new Thread(() -> {
            // 绑定本轮令牌：用户点「停止」时据此 interrupt 本线程，事件循环不必等下一个事件
            turn.bindThread(Thread.currentThread());
            // 启动客户端心跳保活探针
            heartbeatThread.start();
            try {
                ReActResultDTO result = rootNode.apply(requestDTO, dynamicContext);
                /*
                 * 节点链在「链条被中途打断/未走到收尾节点」时可能返回 null
                 * （例如客户端断连取消、某节点异常提前退出）。
                 * 兜底取上下文里的结果对象；
                 */
                if (result == null) {
                    result = dynamicContext.getResult();
                }
                log.info("ReAct 流式对话完成 - 步数:{}, 工具调用:{}, stopReason:{}",
                        result != null ? result.getTotalSteps() : dynamicContext.getStep(),
                        result != null ? result.getTotalToolCalls() : 0,
                        result != null ? result.getStopReason() : dynamicContext.getStopReason());

                // done 事件已由 UserFeedbackNode 发出，这里负责关闭连接
                finished.set(true);
                completeQuietly(emitter, false);

            } catch (Exception e) {
                log.error("ReAct 流式对话异常 - sessionId:{}", requestDTO.getSessionId(), e);
                finished.set(true);
                sendErrorEvent(emitter, "回复中断，请稍后重试");
                // 错误已通过 error 事件告知客户端，这里正常关闭即可；
                // 若再走 completeWithError 会把异常抛回容器，dispatcherServlet 会多打一坨噪音日志
                completeQuietly(emitter, false);
            } finally {
                streaming.set(false);
                heartbeatThread.interrupt();
                turnControlService.end(turn);
                SshExecuteAdkTool.clearCurrentTerminalSession();
            }
        }, "react-stream-" + requestDTO.getSessionId());
        streamThread.setDaemon(true);
        return streamThread;
    }

    /**
     * 关闭 SSE 连接。
     *
     * <p>withError 仅用于「尚未向客户端发送任何事件」的场景（初始化失败、超时），
     * 让容器按错误路径终止连接；已经发过 error 事件的场景一律走正常 complete，
     * 避免 completeWithError 把异常抛回 servlet 层刷错误日志。
     * 用户点「停止」时前端先终止，连接已经关了；此时再 complete 会抛
     * 「ResponseBodyEmitter has already completed」，属于预期内的收尾噪音，不该记成错误。
     */
    private void completeQuietly(ResponseBodyEmitter emitter, boolean withError) {
        try {
            if (withError) {
                emitter.completeWithError(new IllegalStateException("流式连接已中断"));
            } else {
                emitter.complete();
            }
        } catch (Exception ignored) {
            log.debug("SSE 连接已关闭，忽略收尾异常");
        }
    }

    /**
     * 构建心跳线程：AI 推理期间定期发送 SSE 注释行保活，
     * 充当客户端存在探针（写失败即回调 {@code onClientGone}）。
     */
    private Thread buildHeartbeatThread(ResponseBodyEmitter emitter, AtomicBoolean streaming,
                                        String sessionId, Runnable onClientGone) {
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
                    /*
                     * 心跳都写不出去，说明连接已经断了（关标签页 / 断网 / 机器休眠）。
                     * 这里必须取消本轮，否则后端会继续跑完剩下的模型调用与命令。
                     */
                    if (streaming.get()) {
                        onClientGone.run();
                    }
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
        sendEvent(emitter, "error", message);
    }

    /**
     * 发送一帧 SSE 事件（单行 JSON + 换行，与 chat_stream 协议一致）
     */
    private void sendEvent(ResponseBodyEmitter emitter, String eventName, String content) {
        if (emitter == null) {
            return;
        }
        try {
            ReActEventDTO event = new ReActEventDTO();
            event.setEvent(eventName);
            event.setContent(content);
            emitter.send(objectMapper.writeValueAsString(event) + "\n");
        } catch (Exception e) {
            log.warn("发送 {} 事件失败: {}", eventName, e.getMessage());
        }
    }
}

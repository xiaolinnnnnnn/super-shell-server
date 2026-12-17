package com.xiaolin.cases.react;

import com.xiaolin.api.dto.ChatRequestDTO;
import com.xiaolin.api.dto.ReActEventDTO;
import com.xiaolin.api.dto.ReActResultDTO;
import com.xiaolin.cases.react.factory.DefaultReActFactory;
import com.xiaolin.cases.react.model.valobj.enums.EventTypeEnum;
import cn.bugstack.wrench.design.framework.tree.AbstractMultiThreadStrategyRouter;
import cn.bugstack.wrench.design.framework.tree.StrategyHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

import jakarta.annotation.Resource;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

/**
 * ReAct 节点路由基类
 * @author xiaolin
 */
@Slf4j
public abstract class AbstractAgentReActSupport extends AbstractMultiThreadStrategyRouter<ChatRequestDTO, DefaultReActFactory.DynamicContext, ReActResultDTO> {

    /** writeValueAsString 线程安全，全局共享即可 */
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Getter
    @Setter
    protected StrategyHandler<ChatRequestDTO, DefaultReActFactory.DynamicContext, ReActResultDTO> defaultStrategyHandler = StrategyHandler.DEFAULT;

    @Resource
    protected ApplicationContext applicationContext;

    @Override
    protected void multiThread(ChatRequestDTO requestParameter, DefaultReActFactory.DynamicContext dynamicContext) throws ExecutionException, InterruptedException, TimeoutException {
        // 暂无异步预加载需求
    }

    /**
     * 通用的 Bean 获取
     */
    protected <T> T getBean(String beanName) {
        return applicationContext.getBean(beanName, (Class<T>) Object.class);
    }

    // ═══════════════════════════════════════════════════════════════
    //  统一 SSE 发送协议
    // ═══════════════════════════════════════════════════════════════

    /**
     * 发送文本事件（带段落号）。
     *
     * <p>{@code fullText} 必须是<b>本段</b>累计（不是整轮、也不是整步）——
     * 客户端按 {@code segments[segmentNo] = fullText} 整段替换，
     * 一旦给的是跨段累计值，段落边界就会错位，正文被拼成两遍。
     *
     * @param content   本段增量（给不需要整段替换的消费方，比如日志/回放）
     * @param fullText  本段累计全文
     * @param segmentNo 段落号（同一轮内单调递增；null 表示旧版后端）
     */
    public static void sendTextEvent(ResponseBodyEmitter emitter, String content, String fullText, Integer segmentNo) {
        if (emitter == null) {
            return;
        }
        try {
            ReActEventDTO event = new ReActEventDTO();
            event.setEvent(EventTypeEnum.TEXT.getType());
            event.setContent(content);
            event.setFullText(fullText);
            event.setSegmentNo(segmentNo);
            emitter.send(OBJECT_MAPPER.writeValueAsString(event) + "\n");
            log.debug("发送文本事件 seg={} len={}", segmentNo, fullText == null ? 0 : fullText.length());
        } catch (Exception e) {
            log.warn("发送文本事件失败: {}", e.getMessage());
        }
    }

    /** 发送深度思考事件（模型 reasoning_content 的增量） */
    public static void sendThinkingEvent(ResponseBodyEmitter emitter, String content, String fullText) {
        if (emitter == null) {
            return;
        }
        try {
            ReActEventDTO event = new ReActEventDTO();
            event.setEvent(EventTypeEnum.THINKING.getType());
            event.setContent(content);
            event.setFullText(fullText);
            emitter.send(OBJECT_MAPPER.writeValueAsString(event) + "\n");
        } catch (Exception e) {
            log.warn("发送思考事件失败: {}", e.getMessage());
        }
    }

    /**
     * 发送子智能体事件。
     *
     * @param status dispatched（已派发）/ running（执行中）/ done（已完成）
     */
    public static void sendSubAgentEvent(ResponseBodyEmitter emitter, String agentName, String status) {
        if (emitter == null || StringUtils.isBlank(agentName)) {
            return;
        }
        try {
            ReActEventDTO event = new ReActEventDTO();
            event.setEvent(EventTypeEnum.SUB_AGENT.getType());
            event.setAgentName(agentName);
            event.setStatus(status);
            emitter.send(OBJECT_MAPPER.writeValueAsString(event) + "\n");
            log.info("发送子智能体事件 {}", event);
        } catch (Exception e) {
            log.warn("发送子智能体事件失败: {}", e.getMessage());
        }
    }

    /**
     * 发送工具调用事件。
     *
     * @param toolArgs ADK 原始入参 JSON（可为空）：前端「执行过程」靠它显示具体命令/任务，
     *                 缺了这条「执行命令」右侧就是空的
     */
    public static void sendToolCallEvent(ResponseBodyEmitter emitter, String toolCallId, String toolName,
                                          String toolArgs, String status) {
        if (emitter == null) {
            return;
        }
        try {
            ReActEventDTO event = new ReActEventDTO();
            event.setEvent(EventTypeEnum.TOOL_CALL.getType());
            event.setToolCallId(toolCallId);
            event.setToolName(toolName);
            event.setToolArgs(toolArgs);
            event.setStatus(status);
            emitter.send(OBJECT_MAPPER.writeValueAsString(event) + "\n");
            log.info("发送工具调用事件 {}", event);
        } catch (Exception e) {
            log.warn("发送工具调用事件失败: {}", e.getMessage());
        }
    }

    /** 发送工具结果事件 */
    public static void sendToolResultEvent(ResponseBodyEmitter emitter, String toolCallId, String content, String status) {
        if (emitter == null) {
            return;
        }
        try {
            ReActEventDTO event = new ReActEventDTO();
            event.setEvent(EventTypeEnum.TOOL_RESULT.getType());
            event.setToolCallId(toolCallId);
            event.setContent(content);
            event.setStatus(status);
            emitter.send(OBJECT_MAPPER.writeValueAsString(event) + "\n");
            log.info("发送工具结果事件 {}", event);
        } catch (Exception e) {
            log.warn("发送工具结果事件失败: {}", e.getMessage());
        }
    }

    /** 发送步数结束事件（step_end） */
    public static void sendStepEndEvent(ResponseBodyEmitter emitter, int currentStep, int maxSteps,
                                          boolean shouldContinue, int totalToolCalls) {
        if (emitter == null) {
            return;
        }
        try {
            ReActEventDTO.StepInfo stepInfo = new ReActEventDTO.StepInfo();
            stepInfo.setCurrentStep(currentStep);
            stepInfo.setMaxSteps(maxSteps);
            stepInfo.setShouldContinue(shouldContinue);
            stepInfo.setTotalToolCalls(totalToolCalls);

            ReActEventDTO event = new ReActEventDTO();
            event.setEvent(EventTypeEnum.STEP_END.getType());
            event.setStepInfo(stepInfo);
            emitter.send(OBJECT_MAPPER.writeValueAsString(event) + "\n");
            log.info("发送 step_end 事件 {}", event);
        } catch (Exception e) {
            log.warn("发送 step_end 事件失败: {}", e.getMessage());
        }
    }

    /**
     * 发送完成事件（done）。
     *
     * <p>content 为纯文本最终回复，便于前端直接渲染；执行统计信息通过 result 字段下发。
     */
    public static void sendDoneEvent(ResponseBodyEmitter emitter, ReActResultDTO result) {
        if (emitter == null) {
            return;
        }
        try {
            ReActEventDTO event = new ReActEventDTO();
            event.setEvent(EventTypeEnum.DONE.getType());
            event.setContent(result != null ? result.getFinalResponse() : "");
            event.setResult(buildResultSummary(result));
            emitter.send(OBJECT_MAPPER.writeValueAsString(event) + "\n");
            log.info("发送 done 事件，总步数:{}，工具调用:{}",
                    result != null ? result.getTotalSteps() : 0,
                    result != null ? result.getTotalToolCalls() : 0);
        } catch (Exception e) {
            log.warn("发送 done 事件失败: {}", e.getMessage());
        }
    }

    /**
     * 发送错误事件（error）。
     *
     * <p>链路内部失败（ADK 事件流报错、模型侧异常）以前只体现在 done 的空文本上，
     * 前端无法区分「空回复」和「执行失败」，也就没法做会话重建这类自愈重试。
     */
    public static void sendErrorEvent(ResponseBodyEmitter emitter, String content) {
        if (emitter == null) {
            return;
        }
        try {
            ReActEventDTO event = new ReActEventDTO();
            event.setEvent("error");
            event.setContent(content);
            emitter.send(OBJECT_MAPPER.writeValueAsString(event) + "\n");
            log.warn("发送 error 事件: {}", content);
        } catch (Exception e) {
            log.warn("发送 error 事件失败: {}", e.getMessage());
        }
    }

    /** 构建执行统计信息（剔除较重的工具明细，只保留计数字段） */
    private static ReActResultDTO buildResultSummary(ReActResultDTO result) {
        if (result == null) {
            return ReActResultDTO.builder().build();
        }
        return ReActResultDTO.builder()
                .totalSteps(result.getTotalSteps())
                .totalToolCalls(result.getTotalToolCalls())
                .maxStepsReached(result.isMaxStepsReached())
                .userStopped(result.isUserStopped())
                .idleTimeout(result.isIdleTimeout())
                .stopReason(result.getStopReason())
                .build();
    }
}

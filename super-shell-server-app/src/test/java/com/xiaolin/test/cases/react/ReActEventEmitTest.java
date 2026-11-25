package com.xiaolin.test.cases.react;

import cn.bugstack.wrench.design.framework.tree.StrategyHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaolin.api.dto.ChatRequestDTO;
import com.xiaolin.api.dto.ReActResultDTO;
import com.xiaolin.cases.react.AbstractAIAgentReActSupport;
import com.xiaolin.cases.react.factory.DefaultReActFactory;
import org.junit.Test;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * ReAct 事件协议单元测试
 *
 * <p>锁定 done 事件的对外契约：content 为纯文本最终回复，统计信息放在 result 字段，
 * 且不下发工具明细（避免 SSE 帧过大）。
 *
 * @author xiaolin
 */
public class ReActEventEmitTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    public void shouldSendDoneEventWithPlainTextAndStatOnly() throws Exception {
        AIAgentReActServiceCaseTest.RecordingEmitter emitter = new AIAgentReActServiceCaseTest.RecordingEmitter();

        ReActResultDTO result = ReActResultDTO.builder()
                .finalResponse("已定位并修复，nginx 已恢复")
                .totalSteps(3)
                .totalToolCalls(2)
                .stopReason("finish")
                .toolCalls(List.of(Map.of("id", "call_1", "name", "executeCommand")))
                .build();

        new ExposedSupport().emitDone(emitter, result);

        JsonNode event = objectMapper.readTree(emitter.joined().trim());
        assertEquals("done", event.get("event").asText());
        assertEquals("已定位并修复，nginx 已恢复", event.get("content").asText());
        assertEquals(3, event.get("result").get("totalSteps").asInt());
        assertEquals(2, event.get("result").get("totalToolCalls").asInt());
        assertEquals("finish", event.get("result").get("stopReason").asText());
        assertTrue("done 事件不应携带工具明细", event.get("result").get("toolCalls").isNull());
    }

    @Test
    public void shouldSkipEmitWhenEmitterAbsent() {
        // 非流式对话没有 emitter，发送方法应静默跳过而不是抛异常
        new ExposedSupport().emitDone(null, ReActResultDTO.builder().finalResponse("ok").build());
    }

    /**
     * 暴露受保护方法用于断言的测试替身
     */
    private static class ExposedSupport extends AbstractAIAgentReActSupport {

        @Override
        protected ReActResultDTO doApply(ChatRequestDTO requestParameter, DefaultReActFactory.DynamicContext dynamicContext) {
            return dynamicContext.getResult();
        }

        @Override
        public StrategyHandler<ChatRequestDTO, DefaultReActFactory.DynamicContext, ReActResultDTO> get(
                ChatRequestDTO requestParameter, DefaultReActFactory.DynamicContext dynamicContext) {
            return defaultStrategyHandler;
        }

        void emitDone(ResponseBodyEmitter emitter, ReActResultDTO result) {
            sendDoneEvent(emitter, result);
        }

    }

}

package com.xiaolin.test.cases.react;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaolin.api.dto.ReActResultDTO;
import com.xiaolin.cases.react.AbstractAgentReActSupport;
import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * ReAct 事件协议单元测试
 *
 * <p>锁定 done 事件的对外契约：content 为纯文本最终回复，统计信息放在 result 字段，
 * 且不下发工具明细（避免 SSE 帧过大）。事件发送统一收口在
 * {@link AbstractAgentReActSupport} 的静态方法里，直接测，不需要「暴露受保护方法」的测试替身。
 *
 * @author xiaolin
 */
public class ReActEventEmitTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    public void shouldSendDoneEventWithPlainTextAndStatOnly() throws Exception {
        AgentReActServiceCaseTest.RecordingEmitter emitter = new AgentReActServiceCaseTest.RecordingEmitter();

        ReActResultDTO result = ReActResultDTO.builder()
                .finalResponse("已定位并修复，nginx 已恢复")
                .totalSteps(3)
                .totalToolCalls(2)
                .stopReason("finish")
                .toolCalls(List.of(Map.of("id", "call_1", "name", "executeCommand")))
                .build();

        AbstractAgentReActSupport.sendDoneEvent(emitter, result);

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
        AbstractAgentReActSupport.sendDoneEvent(null, ReActResultDTO.builder().finalResponse("ok").build());
    }

    @Test
    public void shouldSendErrorEventSoFrontendCanReact() throws Exception {
        AgentReActServiceCaseTest.RecordingEmitter emitter = new AgentReActServiceCaseTest.RecordingEmitter();

        AbstractAgentReActSupport.sendErrorEvent(emitter, "ADK Runner error: Session not found: abc");

        JsonNode event = objectMapper.readTree(emitter.joined().trim());
        assertEquals("error", event.get("event").asText());
        assertEquals("ADK Runner error: Session not found: abc", event.get("content").asText());
    }

}

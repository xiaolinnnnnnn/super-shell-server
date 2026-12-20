package com.xiaolin.test.cases.react;

import com.xiaolin.api.dto.ChatRequestDTO;
import com.xiaolin.api.dto.ReActResultDTO;
import com.xiaolin.cases.react.AgentReActServiceCase;
import com.xiaolin.cases.react.node.RootNode;
import com.xiaolin.domain.agent.service.IChatService;
import com.xiaolin.domain.agent.service.turn.TurnControlService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import org.junit.Before;
import org.junit.Test;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * AIAgentReActServiceCase 单元测试
 *
 * <p>覆盖 case 层对外契约：
 * - 普通对话返回纯文本回复
 * - 无有效回复 / 链路异常统一抛 AppException，交给 trigger 层封装
 * - 流式对话结束后必须 close 掉 emitter（否则连接会挂到超时）
 *
 * @author xiaolin
 */
public class AgentReActServiceCaseTest {

    private RootNode rootNode;
    private IChatService chatService;
    private TestableReActCase reActCase;

    @Before
    public void setUp() throws Exception {
        rootNode = mock(RootNode.class);

        reActCase = new TestableReActCase();
        setField(reActCase, "rootNode", rootNode);
        /*
         * 轮次控制是领域服务（ITurnControlService），这里直接给真实实现：
         * 它只有内存表、没有外部依赖，用例能顺带覆盖 begin/end 与「取消后释放运行槽」。
         */
        setField(reActCase, "turnControlService", new TurnControlService());
        chatService = mock(IChatService.class);
        setField(reActCase, "chatService", chatService);
    }

    @Test
    public void chat_shouldReturnFinalResponse() throws Exception {
        when(rootNode.apply(any(), any())).thenReturn(buildResult("可疑进程已清理"));

        String content = reActCase.chat("user-001", buildRequest());

        assertEquals("可疑进程已清理", content);
    }

    @Test
    public void chat_shouldThrowAppExceptionWhenResponseBlank() throws Exception {
        when(rootNode.apply(any(), any())).thenReturn(buildResult("  "));

        try {
            reActCase.chat("user-001", buildRequest());
            fail("空回复应当抛 AppException");
        } catch (AppException e) {
            assertEquals(ResponseCode.UN_ERROR.getCode(), e.getCode());
        }
    }

    @Test
    public void chat_shouldThrowAppExceptionWhenChainFailed() throws Exception {
        when(rootNode.apply(any(), any())).thenThrow(new IllegalStateException("模型不可用"));

        try {
            reActCase.chat("user-001", buildRequest());
            fail("链路异常应当抛 AppException");
        } catch (AppException e) {
            assertEquals(ResponseCode.UN_ERROR.getCode(), e.getCode());
            assertEquals("对话执行失败，请稍后重试", e.getInfo());
        }
    }

    @Test
    public void chatStream_shouldCompleteEmitterWhenChainFinished() throws Exception {
        when(rootNode.apply(any(), any())).thenReturn(buildResult("已定位 502 原因"));

        ResponseBodyEmitter emitter = reActCase.chatStream("user-001", buildRequest());

        assertNotNull(emitter);
        assertTrue("流式结束后必须关闭 emitter", reActCase.getEmitter().awaitCompleted(5));
        assertNull("正常链路不应带异常", reActCase.getEmitter().getError());
    }

    @Test
    public void chatStream_shouldReportErrorWhenChainFailed() throws Exception {
        when(rootNode.apply(any(), any())).thenThrow(new IllegalStateException("模型网关超时"));

        reActCase.chatStream("user-001", buildRequest());

        RecordingEmitter emitter = reActCase.getEmitter();
        assertTrue("异常也必须关闭 emitter", emitter.awaitCompleted(5));
        assertTrue("应下发 error 事件", emitter.joined().contains("\"event\":\"error\""));
        // 错误已通过 error 事件告知客户端，收尾应走正常 complete，不再把异常抛回 servlet 层
        assertNull("已发 error 事件的收尾不应再走 completeWithError", emitter.getError());
    }

    private ChatRequestDTO buildRequest() {
        ChatRequestDTO requestDTO = new ChatRequestDTO();
        requestDTO.setAgentId("100000");
        requestDTO.setSessionId("session-001");
        requestDTO.setMessage("帮我看下 nginx 为什么 502");
        requestDTO.setTerminalSessionId("terminal-001");
        return requestDTO;
    }

    private ReActResultDTO buildResult(String finalResponse) {
        return ReActResultDTO.builder()
                .finalResponse(finalResponse)
                .totalSteps(2)
                .totalToolCalls(1)
                .build();
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getSuperclass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }

    /**
     * 替换 emitter 创建逻辑，便于断言发送内容
     */
    private static class TestableReActCase extends AgentReActServiceCase {

        private RecordingEmitter emitter;

        @Override
        protected ResponseBodyEmitter createEmitter() {
            this.emitter = new RecordingEmitter();
            return this.emitter;
        }

        RecordingEmitter getEmitter() {
            return emitter;
        }

    }

    /**
     * 记录 SSE 发送内容的测试用发射器
     */
    static class RecordingEmitter extends ResponseBodyEmitter {

        private final List<String> sent = Collections.synchronizedList(new ArrayList<>());

        private final CountDownLatch latch = new CountDownLatch(1);

        private volatile Throwable error;

        @Override
        public void send(Object object) throws IOException {
            sent.add(String.valueOf(object));
        }

        @Override
        public void send(Object object, MediaType mediaType) throws IOException {
            sent.add(String.valueOf(object));
        }

        @Override
        public void complete() {
            latch.countDown();
        }

        @Override
        public void completeWithError(Throwable failure) {
            this.error = failure;
            latch.countDown();
        }

        boolean awaitCompleted(int seconds) throws InterruptedException {
            return latch.await(seconds, TimeUnit.SECONDS);
        }

        String joined() {
            synchronized (sent) {
                return String.join("", sent);
            }
        }

        Throwable getError() {
            return error;
        }

    }

}

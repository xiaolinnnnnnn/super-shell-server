package com.xiaolin.test.trigger;

import com.xiaolin.api.dto.ChatRequestDTO;
import com.xiaolin.api.dto.ChatResponseDTO;
import com.xiaolin.api.response.Response;
import com.xiaolin.cases.IAIAgentReActServiceCase;
import com.xiaolin.domain.agent.service.IChatService;
import com.xiaolin.trigger.http.AgentServiceController;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import org.junit.Before;
import org.junit.Test;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

import java.lang.reflect.Field;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AgentServiceController 单元测试
 *
 * <p>验证 trigger 层只做「入参补全 + 委托 case 层 + 异常封装」：
 * chat / chat_stream 均不得再直接调用 IChatService 的对话方法。
 *
 * @author xiaolin
 */
public class AgentServiceControllerTest {

    private IChatService chatService;
    private IAIAgentReActServiceCase aiAgentReActServiceCase;
    private AgentServiceController controller;

    @Before
    public void setUp() throws Exception {
        chatService = mock(IChatService.class);
        aiAgentReActServiceCase = mock(IAIAgentReActServiceCase.class);

        controller = new AgentServiceController();
        setField(controller, "chatService", chatService);
        setField(controller, "aiAgentReActServiceCase", aiAgentReActServiceCase);
    }

    @Test
    public void chat_shouldDelegateToReActCase() {
        ChatRequestDTO requestDTO = buildRequest("session-001");
        when(aiAgentReActServiceCase.chat(requestDTO)).thenReturn("诊断完成");

        Response<ChatResponseDTO> response = controller.chat(requestDTO);

        assertEquals(ResponseCode.SUCCESS.getCode(), response.getCode());
        assertEquals("诊断完成", response.getData().getContent());
        verify(aiAgentReActServiceCase, times(1)).chat(requestDTO);
        verify(chatService, never()).handleMessage(any(), any(), any(), any());
    }

    @Test
    public void chat_shouldCreateSessionWhenAbsent() {
        ChatRequestDTO requestDTO = buildRequest(null);
        when(chatService.createSession("100000", "user-001")).thenReturn("session-new");
        when(aiAgentReActServiceCase.chat(requestDTO)).thenReturn("ok");

        controller.chat(requestDTO);

        assertEquals("session-new", requestDTO.getSessionId());
        verify(aiAgentReActServiceCase, times(1)).chat(requestDTO);
    }

    @Test
    public void chat_shouldMapAppExceptionToResponseCode() {
        ChatRequestDTO requestDTO = buildRequest("session-001");
        when(aiAgentReActServiceCase.chat(requestDTO))
                .thenThrow(new AppException(ResponseCode.E0001.getCode(), "智能体ID不存在"));

        Response<ChatResponseDTO> response = controller.chat(requestDTO);

        assertEquals(ResponseCode.E0001.getCode(), response.getCode());
        assertEquals("智能体ID不存在", response.getInfo());
    }

    @Test
    public void chat_shouldWrapUnexpectedExceptionAsUnError() {
        ChatRequestDTO requestDTO = buildRequest("session-001");
        when(aiAgentReActServiceCase.chat(requestDTO)).thenThrow(new IllegalStateException("boom"));

        Response<ChatResponseDTO> response = controller.chat(requestDTO);

        assertEquals(ResponseCode.UN_ERROR.getCode(), response.getCode());
    }

    @Test
    public void chatStream_shouldReturnEmitterFromReActCase() {
        ChatRequestDTO requestDTO = buildRequest("session-001");
        ResponseBodyEmitter expected = new ResponseBodyEmitter();
        when(aiAgentReActServiceCase.chatStream(requestDTO)).thenReturn(expected);

        ResponseBodyEmitter actual = controller.chatStream(requestDTO);

        assertSame("流式接口应直接返回 case 层的发射器", expected, actual);
        verify(chatService, never()).handleMessageStream(any(), any(), any(), any(), any());
    }

    @Test
    public void chatStream_shouldCompleteWithErrorWhenCaseThrows() {
        ChatRequestDTO requestDTO = buildRequest("session-001");
        when(aiAgentReActServiceCase.chatStream(requestDTO)).thenThrow(new IllegalStateException("boom"));

        ResponseBodyEmitter emitter = controller.chatStream(requestDTO);

        assertNotNull("初始化失败也要返回可用的发射器", emitter);
        try {
            emitter.send("data");
            fail("初始化失败的发射器不应还能发送数据");
        } catch (Exception ignored) {
            // 预期：已被 completeWithError 关闭
        }
    }

    private ChatRequestDTO buildRequest(String sessionId) {
        ChatRequestDTO requestDTO = new ChatRequestDTO();
        requestDTO.setAgentId("100000");
        requestDTO.setUserId("user-001");
        requestDTO.setSessionId(sessionId);
        requestDTO.setMessage("帮我看下 nginx 为什么 502");
        requestDTO.setTerminalSessionId("terminal-001");
        return requestDTO;
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }

}

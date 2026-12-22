package com.xiaolin.test.trigger;

import cn.dev33.satoken.stp.StpUtil;
import com.xiaolin.api.dto.ChatRequestDTO;
import com.xiaolin.api.dto.ChatResponseDTO;
import com.xiaolin.api.dto.PromptEnhanceRequestDTO;
import com.xiaolin.api.response.Response;
import com.xiaolin.cases.IAgentReActServiceCase;
import com.xiaolin.domain.agent.service.IChatService;
import com.xiaolin.domain.agent.service.IPromptService;
import com.xiaolin.trigger.http.AgentController;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

import java.lang.reflect.Field;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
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
    private IPromptService promptService;
    private IAgentReActServiceCase aiAgentReActServiceCase;
    private AgentController controller;
    private MockedStatic<StpUtil> stpUtilMock;

    @Before
    public void setUp() throws Exception {
        chatService = mock(IChatService.class);
        promptService = mock(IPromptService.class);
        aiAgentReActServiceCase = mock(IAgentReActServiceCase.class);

        stpUtilMock = mockStatic(StpUtil.class);
        stpUtilMock.when(StpUtil::getLoginIdAsString).thenReturn("user-001");

        controller = new AgentController();
        setField(controller, "chatService", chatService);
        setField(controller, "promptService", promptService);
        setField(controller, "aiAgentReActServiceCase", aiAgentReActServiceCase);
    }

    @After
    public void tearDown() {
        if (stpUtilMock != null) {
            stpUtilMock.close();
        }
    }

    @Test
    public void chat_shouldDelegateToReActCase() {
        ChatRequestDTO requestDTO = buildRequest("session-001");
        when(aiAgentReActServiceCase.chat("user-001", requestDTO)).thenReturn("诊断完成");

        Response<ChatResponseDTO> response = controller.chat(requestDTO);

        assertEquals(ResponseCode.SUCCESS.getCode(), response.getCode());
        assertEquals("诊断完成", response.getData().getContent());
        verify(aiAgentReActServiceCase, times(1)).chat("user-001", requestDTO);
        verify(chatService, never()).handleMessage(any(), any(), any(), any());
    }

    @Test
    public void chat_shouldCreateSessionWhenAbsent() {
        ChatRequestDTO requestDTO = buildRequest(null);
        when(chatService.createSession("user-001", "100000")).thenReturn("session-new");
        when(aiAgentReActServiceCase.chat("user-001", requestDTO)).thenReturn("ok");

        controller.chat(requestDTO);

        assertEquals("session-new", requestDTO.getSessionId());
        verify(aiAgentReActServiceCase, times(1)).chat("user-001", requestDTO);
    }

    @Test
    public void chat_shouldPropagateAppExceptionToGlobalHandler() {
        ChatRequestDTO requestDTO = buildRequest("session-001");
        when(aiAgentReActServiceCase.chat("user-001", requestDTO))
                .thenThrow(new AppException(ResponseCode.E0001.getCode(), "智能体ID不存在"));

        try {
            controller.chat(requestDTO);
            fail("AppException 应冒泡给 GlobalExceptionHandler");
        } catch (AppException e) {
            assertEquals(ResponseCode.E0001.getCode(), e.getCode());
            assertEquals("智能体ID不存在", e.getInfo());
        }
    }

    @Test
    public void chat_shouldPropagateUnexpectedExceptionToGlobalHandler() {
        ChatRequestDTO requestDTO = buildRequest("session-001");
        when(aiAgentReActServiceCase.chat("user-001", requestDTO)).thenThrow(new IllegalStateException("boom"));

        try {
            controller.chat(requestDTO);
            fail("未预期异常应冒泡给 GlobalExceptionHandler");
        } catch (IllegalStateException e) {
            assertEquals("boom", e.getMessage());
        }
    }

    @Test
    public void chatStream_shouldReturnEmitterFromReActCase() {
        ChatRequestDTO requestDTO = buildRequest("session-001");
        ResponseBodyEmitter expected = new ResponseBodyEmitter();
        when(aiAgentReActServiceCase.chatStream("user-001", requestDTO)).thenReturn(expected);

        ResponseBodyEmitter actual = controller.chatStream(requestDTO);

        assertSame("流式接口应直接返回 case 层的发射器", expected, actual);
    }

    @Test
    public void chatStream_shouldCompleteWithErrorWhenCaseThrows() {
        ChatRequestDTO requestDTO = buildRequest("session-001");
        when(aiAgentReActServiceCase.chatStream("user-001", requestDTO)).thenThrow(new IllegalStateException("boom"));

        ResponseBodyEmitter emitter = controller.chatStream(requestDTO);

        assertNotNull("初始化失败也要返回可用的发射器", emitter);
        try {
            emitter.send("data");
            fail("初始化失败的发射器不应还能发送数据");
        } catch (Exception ignored) {
            // 预期：已被 completeWithError 关闭
        }
    }

    @Test
    public void enhancePrompt_shouldDelegateAndReturnOptimizedPrompt() {
        PromptEnhanceRequestDTO requestDTO = new PromptEnhanceRequestDTO();
        requestDTO.setPrompt("帮我查下 nginx 为什么 502");
        requestDTO.setAgentId("100000");
        requestDTO.setSessionId("session-001");
        requestDTO.setTerminalSessionId("terminal-001");
        when(promptService.enhancePrompt(
                "user-001", "100000", "session-001", "帮我查下 nginx 为什么 502", "terminal-001"))
                .thenReturn("请检查 nginx 的 upstream 配置与错误日志，定位 502 原因并给出修复方案");

        Response<String> response = controller.enhancePrompt(requestDTO, null, null, null, null);

        assertEquals(ResponseCode.SUCCESS.getCode(), response.getCode());
        assertEquals("提示词已增强", response.getInfo());
        assertEquals("请检查 nginx 的 upstream 配置与错误日志，定位 502 原因并给出修复方案", response.getData());
        verify(promptService, times(1)).enhancePrompt(
                "user-001", "100000", "session-001", "帮我查下 nginx 为什么 502", "terminal-001");
    }

    @Test
    public void enhancePrompt_shouldSupportLegacyQueryParamCall() {
        when(promptService.enhancePrompt("user-001", null, null, "原始提示词", null))
                .thenReturn("优化后的提示词");

        Response<String> response = controller.enhancePrompt(null, "原始提示词", null, null, null);

        assertEquals(ResponseCode.SUCCESS.getCode(), response.getCode());
        assertEquals("优化后的提示词", response.getData());
        verify(promptService, times(1)).enhancePrompt("user-001", null, null, "原始提示词", null);
    }

    private ChatRequestDTO buildRequest(String sessionId) {
        ChatRequestDTO requestDTO = new ChatRequestDTO();
        requestDTO.setAgentId("100000");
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

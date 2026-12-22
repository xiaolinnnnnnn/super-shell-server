package com.xiaolin.test.domain.agent;

import com.xiaolin.domain.agent.adapter.repository.IChatHistoryRepository;
import com.xiaolin.domain.agent.model.entity.AgentConfigEntity;
import com.xiaolin.domain.agent.model.entity.ChatMessageEntity;
import com.xiaolin.domain.agent.model.entity.ChatSessionEntity;
import com.xiaolin.domain.agent.model.valobj.AiAgentRegisterVO;
import com.xiaolin.domain.agent.model.valobj.LlmApiVO;
import com.xiaolin.domain.agent.model.valobj.enums.IntentTypeEnumVO;
import com.xiaolin.domain.agent.model.valobj.intent.IntentResultVO;
import com.xiaolin.domain.agent.model.valobj.prompt.PromptContextVO;
import com.xiaolin.domain.agent.service.IAgentConfigService;
import com.xiaolin.domain.agent.service.IChatContextService;
import com.xiaolin.domain.agent.service.IChatService;
import com.xiaolin.domain.agent.service.IDynamicAgentRegistry;
import com.xiaolin.domain.agent.service.IIntentService;
import com.xiaolin.domain.agent.service.ILongTermMemoryService;
import com.xiaolin.domain.agent.service.armory.factory.DefaultArmoryFactory;
import com.xiaolin.domain.agent.service.prompt.PromptEnhanceService;
import com.xiaolin.domain.agent.service.prompt.PromptService;
import com.xiaolin.domain.agent.service.prompt.dynamic.DynamicPromptBuilder;
import com.xiaolin.domain.shell.model.entity.TerminalSessionEntity;
import com.xiaolin.domain.shell.service.ISshTerminalService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * PromptService 提示词增强单测：验证模型解析、会话归属容错、上下文富化复用与异常降级。
 *
 * @author xiaolin
 */
public class PromptServiceEnhanceTest {

    private static final String USER_ID = "u1";
    private static final String SESSION_ID = "s1";
    private static final String TERMINAL_ID = "term-1";
    private static final String RUNTIME_AGENT_ID = "100000::model::65";
    private static final String MODEL_NAME = "deepseek-reasoner";
    private static final String PROMPT = "帮我查下 nginx 502";

    private PromptService promptService;
    private PromptEnhanceService promptEnhanceService;
    private IIntentService intentService;
    private ILongTermMemoryService longTermMemoryService;
    private IChatHistoryRepository chatHistoryRepository;
    private IAgentConfigService agentConfigService;
    private IDynamicAgentRegistry dynamicAgentRegistry;
    private DefaultArmoryFactory defaultArmoryFactory;
    private IChatService chatService;
    private ISshTerminalService sshTerminalService;
    private IChatContextService chatContextService;
    private LlmApiVO llmApi;
    private AiAgentRegisterVO register;

    @Before
    public void setUp() throws Exception {
        promptEnhanceService = mock(PromptEnhanceService.class);
        intentService = mock(IIntentService.class);
        longTermMemoryService = mock(ILongTermMemoryService.class);
        chatHistoryRepository = mock(IChatHistoryRepository.class);
        agentConfigService = mock(IAgentConfigService.class);
        dynamicAgentRegistry = mock(IDynamicAgentRegistry.class);
        defaultArmoryFactory = mock(DefaultArmoryFactory.class);
        chatService = mock(IChatService.class);
        sshTerminalService = mock(ISshTerminalService.class);
        chatContextService = mock(IChatContextService.class);

        llmApi = LlmApiVO.builder().baseUrl("https://api.example.com").apiKey("sk-test").build();
        register = AiAgentRegisterVO.builder()
                .agentId(RUNTIME_AGENT_ID)
                .llmApi(llmApi)
                .chatModelName(MODEL_NAME)
                .build();

        promptService = new PromptService();
        setField("promptEnhanceService", promptEnhanceService);
        setField("intentService", intentService);
        setField("longTermMemoryService", longTermMemoryService);
        setField("chatHistoryRepository", chatHistoryRepository);
        setField("agentConfigService", agentConfigService);
        setField("dynamicAgentRegistry", dynamicAgentRegistry);
        setField("defaultArmoryFactory", defaultArmoryFactory);
        setField("chatService", chatService);
        setField("sshTerminalService", sshTerminalService);
        setField("chatContextService", chatContextService);
        setField("dynamicPromptBuilder", new DynamicPromptBuilder());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void enhancePrompt_shouldReuseBoundSessionModelHistoryIntentAndEnrichedContext() {
        stubSession("100000");
        when(sshTerminalService.getTerminalSession(USER_ID, TERMINAL_ID))
                .thenReturn(mock(TerminalSessionEntity.class));
        when(longTermMemoryService.getRecentMessages(SESSION_ID, 50)).thenReturn(List.of(
                ChatMessageEntity.builder().role("user").content("之前的问题").build(),
                ChatMessageEntity.builder().role("assistant").content("之前的回答").build(),
                ChatMessageEntity.builder().role("tool")
                        .toolName("executeCommand").toolCallId("call-1").content("ok").build()));
        when(intentService.classify(SESSION_ID, USER_ID, PROMPT, llmApi, MODEL_NAME))
                .thenReturn(IntentResultVO.builder()
                        .intent(IntentTypeEnumVO.DIAGNOSE)
                        .confidence(0.92)
                        .build());
        when(chatContextService.trimHistory(anyList(), eq(8000)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(chatContextService.buildPromptContext(eq(SESSION_ID), eq(USER_ID), eq(TERMINAL_ID), anyList()))
                .thenReturn(PromptContextVO.builder().osInfo("Linux").currentUser("root").build());
        when(promptEnhanceService.enhance(eq(register), eq(USER_ID), eq(SESSION_ID), anyString()))
                .thenReturn("优化后的提示词");

        String result = promptService.enhancePrompt(USER_ID, null, SESSION_ID, "  " + PROMPT + "  ", TERMINAL_ID);

        assertEquals("优化后的提示词", result);
        verify(dynamicAgentRegistry).registerAgentForUserModel(USER_ID, "100000", 65L);
        verify(defaultArmoryFactory).getAiAgentRegisterVO(RUNTIME_AGENT_ID);

        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        verify(promptEnhanceService).enhance(eq(register), eq(USER_ID), eq(SESSION_ID), promptCaptor.capture());
        String enriched = promptCaptor.getValue();
        assertTrue(enriched.startsWith(PROMPT + "\n---\n"));
        assertTrue(enriched.contains("[系统环境]"));
        assertTrue(enriched.contains("系统: Linux"));
        assertTrue(enriched.contains("[用户意图]"));
        assertTrue(enriched.contains("DIAGNOSE"));

        ArgumentCaptor<List<Map<String, Object>>> historyCaptor = ArgumentCaptor.forClass(List.class);
        verify(chatContextService).buildPromptContext(
                eq(SESSION_ID), eq(USER_ID), eq(TERMINAL_ID), historyCaptor.capture());
        List<Map<String, Object>> history = historyCaptor.getValue();
        assertEquals(4, history.size());
        assertEquals("tool", history.get(2).get("role"));
        assertEquals("executeCommand", history.get(2).get("name"));
        assertEquals("call-1", history.get(2).get("tool_call_id"));
        assertEquals("user", history.get(3).get("role"));
        assertEquals(PROMPT, history.get(3).get("content"));
    }

    @Test
    public void enhancePrompt_shouldIgnoreForeignSessionAndUseDefaultAgent() {
        when(chatHistoryRepository.querySessionByIdAndUserId(SESSION_ID, USER_ID)).thenReturn(null);
        stubDefaultAgentModel();
        when(intentService.classify(startsWith("prompt-enhance-"), eq(USER_ID), eq("提示词"), eq(llmApi), eq(MODEL_NAME)))
                .thenReturn(null);
        when(chatContextService.trimHistory(anyList(), eq(8000))).thenReturn(List.of());
        when(chatContextService.buildPromptContext(
                startsWith("prompt-enhance-"), eq(USER_ID), isNull(), anyList()))
                .thenReturn(PromptContextVO.builder().build());
        when(promptEnhanceService.enhance(eq(register), eq(USER_ID), isNull(), eq("提示词")))
                .thenReturn("优化结果");

        String result = promptService.enhancePrompt(USER_ID, null, SESSION_ID, "提示词", null);

        assertEquals("优化结果", result);
        verify(longTermMemoryService, never()).getRecentMessages(anyString(), eq(50));
        verify(promptEnhanceService).enhance(register, USER_ID, null, "提示词");
    }

    @Test
    public void enhancePrompt_shouldFallbackToBoundTerminalWhenTerminalParamAbsent() {
        stubSession("100000");
        when(chatService.getTerminalSession(SESSION_ID)).thenReturn(Optional.of("term-bound"));
        when(sshTerminalService.getTerminalSession(USER_ID, "term-bound"))
                .thenReturn(mock(TerminalSessionEntity.class));
        when(longTermMemoryService.getRecentMessages(SESSION_ID, 50)).thenReturn(List.of());
        when(intentService.classify(eq(SESSION_ID), eq(USER_ID), eq(PROMPT), eq(llmApi), eq(MODEL_NAME)))
                .thenReturn(null);
        when(chatContextService.trimHistory(anyList(), eq(8000))).thenReturn(List.of());
        when(chatContextService.buildPromptContext(eq(SESSION_ID), eq(USER_ID), eq("term-bound"), anyList()))
                .thenReturn(PromptContextVO.builder().osInfo("Linux").build());
        when(promptEnhanceService.enhance(eq(register), eq(USER_ID), eq(SESSION_ID), anyString()))
                .thenReturn("优化结果");

        String result = promptService.enhancePrompt(USER_ID, null, SESSION_ID, PROMPT, null);

        assertEquals("优化结果", result);
        verify(chatContextService).buildPromptContext(eq(SESSION_ID), eq(USER_ID), eq("term-bound"), anyList());
    }

    @Test
    public void enhancePrompt_shouldIgnoreInvalidTerminalContext() {
        stubSession("100000");
        when(sshTerminalService.getTerminalSession(USER_ID, TERMINAL_ID))
                .thenThrow(new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo()));
        when(longTermMemoryService.getRecentMessages(SESSION_ID, 50)).thenReturn(List.of());
        when(intentService.classify(eq(SESSION_ID), eq(USER_ID), eq(PROMPT), eq(llmApi), eq(MODEL_NAME)))
                .thenReturn(null);
        when(chatContextService.trimHistory(anyList(), eq(8000))).thenReturn(List.of());
        when(chatContextService.buildPromptContext(eq(SESSION_ID), eq(USER_ID), isNull(), anyList()))
                .thenReturn(PromptContextVO.builder().build());
        when(promptEnhanceService.enhance(eq(register), eq(USER_ID), eq(SESSION_ID), eq(PROMPT)))
                .thenReturn("优化结果");

        assertEquals("优化结果", promptService.enhancePrompt(USER_ID, null, SESSION_ID, PROMPT, TERMINAL_ID));
        verify(chatContextService).buildPromptContext(eq(SESSION_ID), eq(USER_ID), isNull(), anyList());
    }

    @Test
    public void enhancePrompt_shouldFallbackToRawPromptWhenContextBuildFails() {
        stubSession("100000");
        when(longTermMemoryService.getRecentMessages(SESSION_ID, 50)).thenReturn(List.of());
        when(intentService.classify(eq(SESSION_ID), eq(USER_ID), eq(PROMPT), eq(llmApi), eq(MODEL_NAME)))
                .thenThrow(new IllegalStateException("intent boom"));
        when(chatContextService.trimHistory(anyList(), eq(8000))).thenReturn(List.of());
        when(chatContextService.buildPromptContext(eq(SESSION_ID), eq(USER_ID), isNull(), anyList()))
                .thenThrow(new IllegalStateException("context boom"));
        when(promptEnhanceService.enhance(eq(register), eq(USER_ID), eq(SESSION_ID), eq(PROMPT)))
                .thenReturn("优化结果");

        assertEquals("优化结果", promptService.enhancePrompt(USER_ID, null, SESSION_ID, PROMPT, null));
        verify(promptEnhanceService).enhance(register, USER_ID, SESSION_ID, PROMPT);
    }

    @Test
    public void enhancePrompt_shouldRejectBlankPromptBeforeQueryingSession() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> promptService.enhancePrompt(USER_ID, null, SESSION_ID, " ", null));

        assertEquals("请先输入要优化的提示词", error.getMessage());
        verify(chatHistoryRepository, never()).querySessionByIdAndUserId(anyString(), anyString());
    }

    @Test
    public void enhancePrompt_shouldPropagateMissingModelConfig() {
        when(chatHistoryRepository.querySessionByIdAndUserId(SESSION_ID, USER_ID)).thenReturn(null);
        when(agentConfigService.getConfig(USER_ID, "100000"))
                .thenReturn(AgentConfigEntity.builder().userId(USER_ID).agentId("100000").modelConfigId(null).build());

        AppException error = assertThrows(AppException.class,
                () -> promptService.enhancePrompt(USER_ID, null, SESSION_ID, "提示词", null));

        assertEquals(ResponseCode.E0004.getCode(), error.getCode());
        verify(promptEnhanceService, never()).enhance(register, USER_ID, SESSION_ID, "提示词");
    }

    private void stubSession(String agentId) {
        when(chatHistoryRepository.querySessionByIdAndUserId(SESSION_ID, USER_ID))
                .thenReturn(ChatSessionEntity.builder()
                        .id(SESSION_ID).agentId(agentId).userId(USER_ID).build());
        stubDefaultAgentModel();
    }

    private void stubDefaultAgentModel() {
        when(agentConfigService.getConfig(USER_ID, "100000"))
                .thenReturn(AgentConfigEntity.builder()
                        .userId(USER_ID).agentId("100000").modelConfigId(65L).build());
        when(dynamicAgentRegistry.registerAgentForUserModel(USER_ID, "100000", 65L))
                .thenReturn(RUNTIME_AGENT_ID);
        when(defaultArmoryFactory.getAiAgentRegisterVO(RUNTIME_AGENT_ID)).thenReturn(register);
    }

    private void setField(String name, Object value) throws Exception {
        Field field = PromptService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(promptService, value);
    }
}

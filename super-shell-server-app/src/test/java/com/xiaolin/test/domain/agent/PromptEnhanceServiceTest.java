package com.xiaolin.test.domain.agent;

import com.google.adk.agents.LlmAgent;
import com.google.adk.models.springai.SpringAI;
import com.xiaolin.domain.agent.model.valobj.AiAgentRegisterVO;
import com.xiaolin.domain.agent.model.valobj.LlmApiVO;
import com.xiaolin.domain.agent.service.prompt.PromptEnhanceAgentBuilder;
import com.xiaolin.domain.agent.service.prompt.PromptEnhanceService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import org.junit.Before;
import org.junit.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import reactor.core.publisher.Flux;

import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 提示词增强执行服务单测：验证使用构建器返回的智能体执行单轮优化、清理输出并封装异常。
 *
 * @author xiaolin
 */
public class PromptEnhanceServiceTest {

    private static final String USER_ID = "user-001";
    private static final String SESSION_ID = "session-001";
    private static final String MODEL_NAME = "deepseek-reasoner";

    private PromptEnhanceService service;
    private PromptEnhanceAgentBuilder promptEnhanceAgentBuilder;
    private LlmApiVO llmApi;
    private AiAgentRegisterVO register;

    @Before
    public void setUp() throws Exception {
        promptEnhanceAgentBuilder = mock(PromptEnhanceAgentBuilder.class);
        service = new PromptEnhanceService();
        setField("promptEnhanceAgentBuilder", promptEnhanceAgentBuilder);
        llmApi = LlmApiVO.builder().baseUrl("https://api.example.com").apiKey("sk-test").build();
        register = AiAgentRegisterVO.builder().llmApi(llmApi).chatModelName(MODEL_NAME).build();
    }

    @Test
    public void enhance_shouldRunMinimalAgentAndNormalizeFenceOutput() {
        StaticChatModel model = new StaticChatModel(
                "```markdown\n检查 nginx 502 的 upstream 与错误日志并给出修复方案\n```");
        when(promptEnhanceAgentBuilder.build(llmApi, MODEL_NAME))
                .thenReturn(minimalAgent(model));

        String result = service.enhance(register, USER_ID, SESSION_ID, "帮我查一下 nginx 502\n---\n[系统环境]");

        assertEquals("检查 nginx 502 的 upstream 与错误日志并给出修复方案", result);
        assertTrue("模型应被真实调用", model.calls.get() > 0);
        verify(promptEnhanceAgentBuilder).build(llmApi, MODEL_NAME);
    }

    @Test
    public void enhance_shouldRejectMissingModelConfig() {
        AiAgentRegisterVO missingApi = AiAgentRegisterVO.builder().chatModelName(MODEL_NAME).build();
        AppException apiError = assertThrows(AppException.class,
                () -> service.enhance(missingApi, USER_ID, SESSION_ID, "提示词"));
        assertEquals(ResponseCode.E0004.getCode(), apiError.getCode());

        AiAgentRegisterVO missingModel = AiAgentRegisterVO.builder().llmApi(llmApi).build();
        AppException modelError = assertThrows(AppException.class,
                () -> service.enhance(missingModel, USER_ID, SESSION_ID, "提示词"));
        assertEquals(ResponseCode.E0004.getCode(), modelError.getCode());
    }

    @Test
    public void enhance_shouldWrapAgentBuildFailure() {
        when(promptEnhanceAgentBuilder.build(llmApi, MODEL_NAME))
                .thenThrow(new IllegalStateException("model build failed"));

        AppException error = assertThrows(AppException.class,
                () -> service.enhance(register, USER_ID, SESSION_ID, "提示词"));
        assertEquals(ResponseCode.UN_ERROR.getCode(), error.getCode());
        assertEquals("提示词优化失败，请稍后重试", error.getInfo());
    }

    @Test
    public void enhance_shouldRejectBlankAgentOutput() {
        StaticChatModel model = new StaticChatModel("   ");
        when(promptEnhanceAgentBuilder.build(llmApi, MODEL_NAME))
                .thenReturn(minimalAgent(model));

        AppException error = assertThrows(AppException.class,
                () -> service.enhance(register, USER_ID, SESSION_ID, "提示词"));
        assertEquals(ResponseCode.UN_ERROR.getCode(), error.getCode());
        assertTrue(error.getInfo().contains("提示词优化失败"));
    }

    private LlmAgent minimalAgent(ChatModel model) {
        return LlmAgent.builder()
                .name("PromptEnhancer")
                .model(new SpringAI(model, MODEL_NAME))
                .instruction("只输出优化后的提示词")
                .build();
    }

    private void setField(String name, Object value) throws Exception {
        Field field = PromptEnhanceService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(service, value);
    }

    /** 固定返回文本的假 ChatModel：覆盖 call 与 stream，保证 ADK SpringAI 适配器可正常取到回复 */
    private static final class StaticChatModel implements ChatModel {

        private final String reply;
        private final AtomicInteger calls = new AtomicInteger();
        private final OpenAiChatOptions options = OpenAiChatOptions.builder().model("fake-model").build();

        private StaticChatModel(String reply) {
            this.reply = reply;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            calls.incrementAndGet();
            return new ChatResponse(List.of(new Generation(new AssistantMessage(reply))));
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(call(prompt));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return options;
        }

        @Override
        public ChatOptions getOptions() {
            return options;
        }
    }
}

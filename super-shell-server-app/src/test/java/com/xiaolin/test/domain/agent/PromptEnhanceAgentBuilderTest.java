package com.xiaolin.test.domain.agent;

import com.google.adk.agents.BaseAgent;
import com.google.adk.agents.LlmAgent;
import com.xiaolin.domain.agent.model.valobj.LlmApiVO;
import com.xiaolin.domain.agent.service.armory.matter.llm.OpenAiChatModelFactory;
import com.xiaolin.domain.agent.service.prompt.PromptEnhanceAgentBuilder;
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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 提示词优化 Agent 构建器单测：验证只负责构建最小智能体，不执行模型调用。
 *
 * @author xiaolin
 */
public class PromptEnhanceAgentBuilderTest {

    private PromptEnhanceAgentBuilder builder;
    private OpenAiChatModelFactory openAiChatModelFactory;

    @Before
    public void setUp() throws Exception {
        openAiChatModelFactory = mock(OpenAiChatModelFactory.class);
        builder = new PromptEnhanceAgentBuilder();
        Field field = PromptEnhanceAgentBuilder.class.getDeclaredField("openAiChatModelFactory");
        field.setAccessible(true);
        field.set(builder, openAiChatModelFactory);
    }

    @Test
    public void build_shouldCreateMinimalAgentUsingModelFactory() {
        StaticChatModel model = new StaticChatModel("优化后的提示词");
        LlmApiVO llmApi = LlmApiVO.builder().baseUrl("https://api.example.com").apiKey("sk-test").build();
        when(openAiChatModelFactory.create(llmApi, "deepseek-reasoner", null, null)).thenReturn(model);

        BaseAgent agent = builder.build(llmApi, "deepseek-reasoner");

        assertNotNull(agent);
        assertTrue(agent instanceof LlmAgent);
        assertEquals("PromptEnhancer", agent.name());
        verify(openAiChatModelFactory).create(llmApi, "deepseek-reasoner", null, null);
    }

    @Test
    public void build_shouldRejectMissingModelConfig() {
        LlmApiVO llmApi = LlmApiVO.builder().baseUrl("https://api.example.com").apiKey("sk-test").build();

        IllegalStateException blankModel = assertThrows(IllegalStateException.class,
                () -> builder.build(llmApi, " "));
        assertEquals("提示词优化模型配置缺失", blankModel.getMessage());

        IllegalStateException missingApi = assertThrows(IllegalStateException.class,
                () -> builder.build(null, "deepseek-reasoner"));
        assertEquals("提示词优化模型配置缺失", missingApi.getMessage());
    }

    /** 固定返回文本的假 ChatModel：覆盖 call 与 stream，保证 ADK SpringAI 适配器可正常取到回复 */
    private static final class StaticChatModel implements ChatModel {

        private final String reply;
        private final OpenAiChatOptions options = OpenAiChatOptions.builder().model("fake-model").build();

        private StaticChatModel(String reply) {
            this.reply = reply;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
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

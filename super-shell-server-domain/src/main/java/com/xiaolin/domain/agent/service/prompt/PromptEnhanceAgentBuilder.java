package com.xiaolin.domain.agent.service.prompt;

import com.google.adk.agents.BaseAgent;
import com.google.adk.agents.LlmAgent;
import com.google.adk.models.springai.SpringAI;
import com.xiaolin.domain.agent.model.valobj.LlmApiVO;
import com.xiaolin.domain.agent.service.armory.matter.llm.OpenAiChatModelFactory;
import jakarta.annotation.Resource;
import org.apache.commons.lang3.StringUtils;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.stereotype.Service;

/**
 * 提示词优化 Agent 构建器。
 *
 * <p>只负责复用用户当前绑定的模型渠道，构建一个无工具、无会话状态的最小单轮 LLM Agent；
 * Agent 的 Runner 装配与执行由 {@link PromptEnhanceService} 负责。
 *
 * @author xiaolin
 */
@Service
public class PromptEnhanceAgentBuilder {

    private static final String AGENT_NAME = "PromptEnhancer";

    /**
     * 提示词优化系统指令。
     *
     * <p>模型输入为"原始提示词 + 可选动态上下文后缀（以 --- 分隔）"，
     * 要求只输出可直接发送给运维智能体的优化后提示词正文。
     */
    private static final String INSTRUCTION = """
            你是面向 Linux SSH 运维场景的提示词优化助手。
            你的任务：将用户给出的原始提示词改写为更清晰、具体、可执行的提示词，供后续 SSH 智能运维助手理解与执行。

            输入说明：
            - 用户输入的开头是原始提示词；末尾可能以单独一行 "---" 附带系统上下文（系统环境、当前任务、关键事件、工具摘要、长期记忆、用户意图）。
            - 这些上下文只用于帮助你理解当前场景，不要把上下文段落原样复述进优化结果。

            优化要求：
            1. 保留用户原始意图、操作对象与已给出的约束，不得编造主机、路径、服务名、命令或用户未提供的事实；
            2. 结合上下文里与当前目标直接相关的信息，补全目标、范围、限制条件或期望的验证结果；
            3. 表述简洁明确、条理清晰，可直接发送给运维智能体执行；
            4. 只输出优化后的提示词正文，不要输出解释、前后缀说明、标题、引号或 Markdown 代码围栏。
            """;

    @Resource
    private OpenAiChatModelFactory openAiChatModelFactory;

    /**
     * 构建提示词优化最小智能体。
     *
     * @param llmApi    渠道配置（复用当前用户智能体的模型配置）
     * @param modelName 模型名称
     * @return 仅包含提示词优化指令、无工具的最小 LLM Agent
     * @throws IllegalStateException 模型配置缺失
     */
    public BaseAgent build(LlmApiVO llmApi, String modelName) {
        if (llmApi == null || StringUtils.isBlank(modelName)) {
            throw new IllegalStateException("提示词优化模型配置缺失");
        }
        ChatModel chatModel = openAiChatModelFactory.create(llmApi, modelName, null, null);
        return LlmAgent.builder()
                .name(AGENT_NAME)
                .model(new SpringAI(chatModel, modelName))
                .instruction(INSTRUCTION)
                .build();
    }

}

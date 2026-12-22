package com.xiaolin.domain.agent.service.prompt;

import com.google.adk.agents.BaseAgent;
import com.google.adk.agents.RunConfig;
import com.google.adk.artifacts.InMemoryArtifactService;
import com.google.adk.events.Event;
import com.google.adk.memory.InMemoryMemoryService;
import com.google.adk.runner.Runner;
import com.google.adk.sessions.InMemorySessionService;
import com.google.genai.types.Content;
import com.google.genai.types.Part;
import com.xiaolin.domain.agent.model.valobj.AiAgentRegisterVO;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 提示词增强执行服务。
 *
 * <p>负责用 {@link PromptEnhanceAgentBuilder} 构建的最小智能体执行提示词优化：
 * 构建临时 Runner、执行单轮对话、提取并清理模型输出。
 * 上下文采集与原始提示词富化由 {@link PromptService#enhancePrompt} 完成。
 *
 * @author xiaolin
 */
@Slf4j
@Service
public class PromptEnhanceService {

    private static final String APP_NAME = "prompt-enhancer";
    private static final String RUNNER_USER_ID = "prompt-enhancer-user";
    private static final long TIMEOUT_SECONDS = 30L;

    @Resource
    private PromptEnhanceAgentBuilder promptEnhanceAgentBuilder;

    /**
     * 执行提示词优化。
     *
     * @param register       当前用户已装配的运行时智能体（提供模型渠道与模型名）
     * @param userId         当前用户 ID
     * @param sessionId      业务会话 ID（可为空，仅用于日志）
     * @param enrichedPrompt 已融合原始提示词与上下文的模型输入
     * @return 模型输出的优化后提示词
     */
    public String enhance(AiAgentRegisterVO register, String userId, String sessionId, String enrichedPrompt) {
        if (register == null || register.getLlmApi() == null
                || StringUtils.isBlank(register.getChatModelName())) {
            throw new AppException(ResponseCode.E0004.getCode(), ResponseCode.E0004.getInfo());
        }

        try {
            BaseAgent enhancer = promptEnhanceAgentBuilder.build(
                    register.getLlmApi(), register.getChatModelName());
            Runner runner = Runner.builder()
                    .agent(enhancer)
                    .appName(APP_NAME)
                    .artifactService(new InMemoryArtifactService())
                    .memoryService(new InMemoryMemoryService())
                    .sessionService(new InMemorySessionService())
                    .plugins(List.of())
                    .build();
            List<Event> events = runner.runAsync(
                            RUNNER_USER_ID,
                            APP_NAME + "-" + UUID.randomUUID(),
                            Content.fromParts(Part.fromText(enrichedPrompt)),
                            RunConfig.builder().autoCreateSession(true).build())
                    .timeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .toList()
                    .blockingGet();
            String optimized = normalize(extractFinalText(events));
            if (StringUtils.isBlank(optimized)) {
                log.warn("提示词优化返回为空 userId={} sessionId={}", userId, sessionId);
                throw new AppException(ResponseCode.UN_ERROR.getCode(), "提示词优化失败，请稍后重试");
            }
            log.info("提示词优化完成 userId={} sessionId={} promptLength={} optimizedLength={}",
                    userId, sessionId, StringUtils.length(enrichedPrompt), optimized.length());
            return optimized;
        } catch (AppException e) {
            throw e;
        } catch (Exception exception) {
            log.warn("提示词优化执行失败 userId={} sessionId={} error={}",
                    userId, sessionId, exception.getMessage());
            throw new AppException(ResponseCode.UN_ERROR.getCode(), "提示词优化失败，请稍后重试");
        }
    }

    /** 取最后一条事件的全部文本部分拼接为最终回复 */
    private String extractFinalText(List<Event> events) {
        if (events == null || events.isEmpty()) {
            return "";
        }
        return events.get(events.size() - 1)
                .content()
                .flatMap(Content::parts)
                .flatMap(parts -> parts.stream()
                        .map(part -> part.text().orElse(""))
                        .reduce(String::concat))
                .orElse("");
    }

    /** 清理模型输出：去首尾空白，并剥离可能包裹整段结果的 Markdown 代码围栏 */
    private String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.trim();
        if (text.length() > 6 && text.startsWith("```") && text.endsWith("```")) {
            int firstLineEnd = text.indexOf('\n');
            if (firstLineEnd > 0) {
                text = text.substring(firstLineEnd + 1, text.length() - 3);
            }
        }
        return text.trim();
    }

}

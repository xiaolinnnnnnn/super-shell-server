package com.xiaolin.test.api.tool.skills;


import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientSseClientTransport;
import com.xiaolin.test.support.DemoChatModel;
import lombok.extern.slf4j.Slf4j;
import org.junit.Ignore;
import org.springaicommunity.agent.tools.SkillsTool;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.core.io.ClassPathResource;

import java.net.MalformedURLException;
import java.net.URL;
import java.time.Duration;
import java.util.List;

/**
 * Spring Ai Tool（skills 形态）
 * <p>手动脚本：只跑 {@code main}，不参与自动化测试。
 *
 * @author xiaolin
 */
@Slf4j
@Ignore("手动演示脚本：只跑 main，不参与自动化测试")
public class SpringAiToolTest {

    public static void main(String[] args) {

        ToolCallback toolCallback02 = SkillsTool.builder()
                .addSkillsResource(new ClassPathResource("agent/skills"))
                .build();

        ChatModel chatModel = DemoChatModel.create("https://apis.itedus.cn", "gpt-4.1",
                List.of(toolCallback02));

        String call = chatModel.call("基于 skill 解答，电脑性能优化");

        log.info("测试结果:{}", call);
    }

}

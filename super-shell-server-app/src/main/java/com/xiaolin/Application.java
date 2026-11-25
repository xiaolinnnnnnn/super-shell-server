package com.xiaolin;

import com.xiaolin.domain.agent.service.armory.matter.mcp.server.MyTestMcpService;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.beans.factory.annotation.Configurable;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.ansi.AnsiColor;
import org.springframework.boot.ansi.AnsiOutput;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
@Configurable
public class Application {

    /** 启动成功横幅 */
    private static final String STARTED_BANNER = "(๑˃̵ᴗ˂̵) ♡ spuer-shell启动成功 (๑•̀ω•́)";

    public static void main(String[] args) {
        // run 返回时上下文已刷新，ApplicationReadyEvent 中的智能体装配也已执行完毕
        SpringApplication.run(Application.class);

        AnsiOutput.setEnabled(AnsiOutput.Enabled.ALWAYS);
        System.out.println(AnsiOutput.toString(AnsiColor.GREEN, STARTED_BANNER));
    }

    /** 测试工具：大小写转换 */
    @Bean("myToolCallbackProvider")
    public ToolCallbackProvider testTools(MyTestMcpService toolService) {
        return MethodToolCallbackProvider.builder().toolObjects(toolService).build();
    }

}

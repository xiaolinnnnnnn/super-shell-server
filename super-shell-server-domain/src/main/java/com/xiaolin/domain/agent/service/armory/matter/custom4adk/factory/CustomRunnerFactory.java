package com.xiaolin.domain.agent.service.armory.matter.custom4adk.factory;

import com.xiaolin.domain.agent.service.armory.matter.custom4adk.CustomAdkMemoryService;
import com.google.adk.sessions.BaseSessionService;
import com.google.adk.agents.BaseAgent;
import com.google.adk.artifacts.InMemoryArtifactService;
import com.google.adk.plugins.BasePlugin;
import com.google.adk.runner.Runner;
import org.springframework.stereotype.Component;

import jakarta.annotation.Resource;
import java.util.List;

@Component
public class CustomRunnerFactory {

    /**
     * ADK 会话存储：只按框架接口注入。
     * 实现由轮次域提供（TurnSessionService），装配层不认识具体类——
     * 「把这一轮撤掉」的回滚能力属于轮次域自己的存储。
     */
    @Resource
    private BaseSessionService sessionService;

    @Resource
    private CustomAdkMemoryService customAdkMemoryService;

    public Runner create(BaseAgent baseAgent, String appName, List<BasePlugin> plugins) {

//        Runner.builder()
//                .agent(baseAgent)
//                .appName(appName)
//                .artifactService(new InMemoryArtifactService())
//                .sessionService(sessionService)
//                .memoryService(customAdkMemoryService)
//                .plugins(plugins)
//                .build();

        return new Runner(
                baseAgent,
                appName,
                new InMemoryArtifactService(),
                sessionService,
                customAdkMemoryService,
                plugins
        );
    }
}
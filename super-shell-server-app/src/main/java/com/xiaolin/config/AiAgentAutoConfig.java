package com.xiaolin.config;

import com.alibaba.fastjson.JSON;
import com.xiaolin.domain.agent.model.valobj.properties.AiAgentConfigTableVO;
import com.xiaolin.domain.agent.model.valobj.properties.AiAgentAutoConfigProperties;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Configuration;

import jakarta.annotation.Resource;
import java.util.Map;

/**
 * 智能体模板登记与校验
 *
 * <p>yml 模板不再携带渠道配置（base-url / api-key / 模型名 / 推理强度），
 * 启动时无法装配带模型的 Runner；这里只做模板必填项校验与登记，
 * 真正的 Runner 在运行时由 {@code DynamicAgentRegistry} 按「模板 + 用户模型配置」装配。
 *
 * @author xiaolin
 */
@Slf4j
@Configuration
@EnableConfigurationProperties(AiAgentAutoConfigProperties.class)
public class AiAgentAutoConfig implements ApplicationListener<ApplicationReadyEvent> {

    @Resource
    private AiAgentAutoConfigProperties aiAgentAutoConfigProperties;

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        Map<String, AiAgentConfigTableVO> tables = aiAgentAutoConfigProperties.getTables();
        if (tables == null || tables.isEmpty()) {
            throw new IllegalStateException("未配置任何智能体模板，请检查 agent/*.yml 是否通过 spring.config.import 导入");
        }
        for (Map.Entry<String, AiAgentConfigTableVO> entry : tables.entrySet()) {
            validateTemplate(entry.getKey(), entry.getValue());
        }
        log.info("Ai Agent 模板登记完成（运行时按用户模型装配） {}", JSON.toJSONString(tables.values()));
    }

    private void validateTemplate(String tableName, AiAgentConfigTableVO table) {
        if (table == null || table.getAgent() == null) {
            throw new IllegalStateException("智能体模板缺少 agent 节点：" + tableName);
        }
        if (StringUtils.isBlank(table.getAgent().getAgentId())) {
            throw new IllegalStateException("智能体模板缺少 agent-id：" + tableName);
        }
        if (table.getModule() == null || table.getModule().getRunner() == null
                || StringUtils.isBlank(table.getModule().getRunner().getAgentName())) {
            throw new IllegalStateException("智能体模板缺少 runner.agent-name：" + tableName);
        }
        if (table.getModule().getAgents() == null || table.getModule().getAgents().isEmpty()) {
            throw new IllegalStateException("智能体模板缺少 agents 列表：" + tableName);
        }
    }

}

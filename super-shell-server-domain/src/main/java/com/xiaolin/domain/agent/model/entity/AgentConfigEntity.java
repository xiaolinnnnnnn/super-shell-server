package com.xiaolin.domain.agent.model.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户智能体配置实体（本期只固定 agentId = 100000）
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class AgentConfigEntity {

    private Long id;

    /** 所属用户ID */
    private String userId;

    /** 智能体ID（本期固定 100000） */
    private String agentId;

    /** 智能体名称（初始取内置模板） */
    private String name;

    /** 智能体描述 */
    private String description;

    /** 绑定的模型配置ID；为空表示未配置模型 */
    private Long modelConfigId;

    /** 是否启用：1 启用 0 停用 */
    private Integer enabled;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

}

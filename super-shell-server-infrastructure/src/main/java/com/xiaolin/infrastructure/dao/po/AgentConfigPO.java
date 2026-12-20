package com.xiaolin.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户智能体配置持久化对象（对应 agent_config 表）
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class AgentConfigPO {

    private Long id;

    private String userId;

    private String agentId;

    private String name;

    private String description;

    private Long modelConfigId;

    private Integer enabled;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

}

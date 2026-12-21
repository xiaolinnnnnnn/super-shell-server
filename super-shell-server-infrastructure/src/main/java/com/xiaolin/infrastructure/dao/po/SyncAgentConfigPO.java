package com.xiaolin.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户数据版本指纹投影：智能体配置（对应 agent_config 表部分字段）
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SyncAgentConfigPO {

    private Long id;

    private String agentId;

    private String name;

    private String description;

    private Long modelConfigId;

    private Integer enabled;

    private LocalDateTime updatedAt;

}

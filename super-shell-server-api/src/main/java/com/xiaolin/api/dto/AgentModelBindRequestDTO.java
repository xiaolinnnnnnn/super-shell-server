package com.xiaolin.api.dto;

import lombok.Data;

/**
 * 切换智能体绑定模型请求
 *
 * @author xiaolin
 */
@Data
public class AgentModelBindRequestDTO {

    /** 智能体 ID，缺省 100000 */
    private String agentId;

    /** 绑定的模型配置 ID */
    private Long modelConfigId;

}

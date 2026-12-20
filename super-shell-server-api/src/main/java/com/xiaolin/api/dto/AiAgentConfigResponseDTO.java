package com.xiaolin.api.dto;

import lombok.Data;

/**
 * 智能体配置响应对象
 *
 * @author xiaolin
 */
@Data
public class AiAgentConfigResponseDTO {

    /**
     * 智能体ID
     */
    private String agentId;

    /**
     * 智能体名称
     */
    private String agentName;

    /**
     * 智能体描述
     */
    private String agentDesc;

    /**
     * 当前用户是否已绑定可用模型
     */
    private Boolean modelReady;

    /**
     * 当前用户绑定的模型配置 ID
     */
    private Long modelConfigId;

}

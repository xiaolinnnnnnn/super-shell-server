package com.xiaolin.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 用户智能体配置响应
 *
 * @author xiaolin
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AgentConfigResponseDTO {

    private String agentId;

    private String name;

    private String description;

    /** 绑定的模型配置 ID，为空表示未配置模型 */
    private Long modelConfigId;

    /** 当前用户是否已绑定可用模型 */
    private Boolean modelReady;

}

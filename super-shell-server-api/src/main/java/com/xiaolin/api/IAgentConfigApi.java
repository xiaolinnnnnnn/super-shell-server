package com.xiaolin.api;

import com.xiaolin.api.dto.AgentConfigResponseDTO;
import com.xiaolin.api.dto.AgentModelBindRequestDTO;
import com.xiaolin.api.response.Response;

/**
 * 用户智能体配置接口（本期只维护内置智能体 100000 的模型绑定）
 *
 * @author xiaolin
 */
public interface IAgentConfigApi {

    /**
     * 查询当前用户智能体配置（含模型就绪状态）
     */
    Response<AgentConfigResponseDTO> getConfig(String agentId);

    /**
     * 切换智能体绑定的模型
     */
    Response<AgentConfigResponseDTO> bindModel(AgentModelBindRequestDTO requestDTO);

}

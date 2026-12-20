package com.xiaolin.domain.agent.service;

import com.xiaolin.domain.agent.model.valobj.properties.AiAgentConfigTableVO;

import java.util.List;

/**
 * 装配接口
 *
 * @author xiaolin
 */
public interface IArmoryService {

    void acceptArmoryAgents(List<AiAgentConfigTableVO> tables) throws Exception;

}

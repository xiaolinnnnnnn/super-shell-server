package com.xiaolin.domain.agent.service.armory.matter.skills;

import com.xiaolin.domain.agent.model.valobj.properties.AiAgentConfigTableVO;
import org.springframework.ai.tool.ToolCallback;

/**
 * 工具 skills 构建服务
 *
 * @author xiaolin
 */
public interface ToolSkillsCreateService {

    ToolCallback[] buildToolCallback(AiAgentConfigTableVO.Module.ChatModel.ToolSkills toolSkills) throws Exception;

}

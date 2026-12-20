package com.xiaolin.infrastructure.dao;

import com.xiaolin.infrastructure.dao.po.AgentConfigPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 用户智能体配置 MyBatis DAO 接口（对应 agent_config 表）
 *
 * @author xiaolin
 */
@Mapper
public interface IAgentConfigDao {

    int insert(AgentConfigPO po);

    AgentConfigPO queryByUserIdAndAgentId(@Param("userId") String userId, @Param("agentId") String agentId);

    List<AgentConfigPO> queryByUserId(@Param("userId") String userId);

    int updateModelConfigId(@Param("userId") String userId,
                            @Param("agentId") String agentId,
                            @Param("modelConfigId") Long modelConfigId);

}

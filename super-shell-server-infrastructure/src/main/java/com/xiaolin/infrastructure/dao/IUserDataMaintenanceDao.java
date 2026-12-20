package com.xiaolin.infrastructure.dao;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 用户数据维护 DAO：存量数据归属迁移与删除用户级联清理（跨表 SQL）
 *
 * @author xiaolin
 */
@Mapper
public interface IUserDataMaintenanceDao {

    int migrateSshConnection(@Param("adminUserId") String adminUserId);

    int migrateChatSession(@Param("adminUserId") String adminUserId);

    int migrateLongTermMemory(@Param("adminUserId") String adminUserId);

    int migrateCoreMemory(@Param("adminUserId") String adminUserId);

    int migrateSshSessionLog(@Param("adminUserId") String adminUserId);

    int deleteSshConnectionConfig(@Param("userId") String userId);

    int deleteSshConnection(@Param("userId") String userId);

    int deleteChatMessage(@Param("userId") String userId);

    int deleteChatMilestone(@Param("userId") String userId);

    int deleteChatSession(@Param("userId") String userId);

    int deleteLongTermMemory(@Param("userId") String userId);

    int deleteCoreMemory(@Param("userId") String userId);

    int deleteSshSessionLog(@Param("userId") String userId);

    int deleteModelConfig(@Param("userId") String userId);

    int deleteAgentConfig(@Param("userId") String userId);

}

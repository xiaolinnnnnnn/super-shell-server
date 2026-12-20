package com.xiaolin.infrastructure.dao;

import com.xiaolin.infrastructure.dao.po.SysUserPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 系统用户 MyBatis DAO 接口（对应 sys_user 表）
 *
 * @author xiaolin
 */
@Mapper
public interface ISysUserDao {

    void insert(SysUserPO po);

    SysUserPO queryByUserId(@Param("userId") String userId);

    /**
     * 按用户名查询（大小写不敏感）
     */
    SysUserPO queryByUsername(@Param("username") String username);

    SysUserPO queryByCloudUid(@Param("cloudUid") String cloudUid);

    List<SysUserPO> queryList();

    int updatePassword(@Param("userId") String userId, @Param("password") String password);

    int updateCloudBinding(@Param("userId") String userId,
                           @Param("cloudUid") String cloudUid,
                           @Param("cloudBoundAt") LocalDateTime cloudBoundAt);

    int updateCloudMirror(@Param("userId") String userId,
                          @Param("nickname") String nickname,
                          @Param("password") String password);

}

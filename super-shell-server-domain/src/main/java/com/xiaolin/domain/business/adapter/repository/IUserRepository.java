package com.xiaolin.domain.business.adapter.repository;

import com.xiaolin.domain.business.model.entity.SysUserEntity;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户仓储接口（领域层定义，基础设施层实现）
 *
 * @author xiaolin
 */
public interface IUserRepository {

    void insert(SysUserEntity user);

    SysUserEntity queryByUserId(String userId);

    /**
     * 按用户名（大小写不敏感）查询
     */
    SysUserEntity queryByUsername(String username);

    SysUserEntity queryByCloudUid(String cloudUid);

    List<SysUserEntity> queryList();

    void updatePassword(String userId, String encodedPassword);

    /**
     * 写入官网账号绑定（cloud_uid + cloud_bound_at）
     */
    void updateCloudBinding(String userId, String cloudUid, LocalDateTime cloudBoundAt);

    /**
     * 刷新本地镜像：昵称 + 离线登录缓存哈希
     */
    void updateCloudMirror(String userId, String nickname, String encodedPassword);

    /**
     * 把 user_id='default' 的存量业务数据迁移到指定用户
     *
     * @return 受影响行数合计
     */
    int migrateLegacyDefaultData(String userId);

}

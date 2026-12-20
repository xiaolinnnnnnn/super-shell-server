package com.xiaolin.domain.business.model.entity;

import com.xiaolin.domain.business.model.valobj.UserStatusEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 系统用户实体（本地账号镜像：身份由官网账号中心管理）
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SysUserEntity {

    private Long id;

    /** 用户业务ID（32位UUID，不可变；各业务表 user_id 存此值） */
    private String userId;

    private String username;

    /** BCrypt 密码哈希（已绑定账号为离线登录缓存哈希） */
    private String password;

    private String nickname;

    /** 角色：历史兼容字段，不再做本地角色鉴权 */
    private String role;

    /** 状态：1 启用，0 禁用 */
    private Integer status;

    /** 官网账号 uid（绑定后写入） */
    private String cloudUid;

    /** 绑定官网账号时间 */
    private LocalDateTime cloudBoundAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public boolean isEnabled() {
        return status != null && status == UserStatusEnum.ENABLED.getCode();
    }

}

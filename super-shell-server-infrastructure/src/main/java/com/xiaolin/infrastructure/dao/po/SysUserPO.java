package com.xiaolin.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 系统用户持久化对象（对应 sys_user 表）
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SysUserPO {

    private Long id;

    private String userId;

    private String username;

    private String password;

    private String nickname;

    private String role;

    private Integer status;

    private String cloudUid;

    private LocalDateTime cloudBoundAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

}

package com.xiaolin.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户数据版本指纹投影：用户资料（对应 sys_user 表部分字段）
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SyncUserPO {

    private String userId;

    private String username;

    private String nickname;

    private String role;

    private String cloudUid;

    private LocalDateTime cloudBoundAt;

    private LocalDateTime updatedAt;

}

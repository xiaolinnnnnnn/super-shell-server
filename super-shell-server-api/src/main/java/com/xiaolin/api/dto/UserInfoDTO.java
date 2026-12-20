package com.xiaolin.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 当前用户信息
 *
 * @author xiaolin
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserInfoDTO {

    private String userId;

    private String username;

    private String nickname;

    /** 历史兼容字段，不再用于本地鉴权 */
    private String role;

    /** 官网账号 uid（未绑定时为空） */
    private String cloudUid;

    /** 是否已绑定官网账号 */
    private Boolean cloudBound;

}

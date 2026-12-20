package com.xiaolin.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 登录 / 注册响应
 *
 * @author xiaolin
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LoginResponseDTO {

    /** 登录凭证（后续请求放在 Authorization: Bearer <token>） */
    private String token;

    /** 当前用户信息 */
    private UserInfoDTO user;

}

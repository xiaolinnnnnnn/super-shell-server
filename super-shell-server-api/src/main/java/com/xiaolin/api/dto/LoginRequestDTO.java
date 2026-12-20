package com.xiaolin.api.dto;

import lombok.Data;

/**
 * 登录请求
 *
 * @author xiaolin
 */
@Data
public class LoginRequestDTO {

    private String username;

    private String password;

}

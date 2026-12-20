package com.xiaolin.api.dto;

import lombok.Data;

/**
 * 注册请求
 *
 * @author xiaolin
 */
@Data
public class RegisterRequestDTO {

    private String username;

    private String password;

    private String nickname;

}

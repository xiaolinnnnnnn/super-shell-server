package com.xiaolin.api.dto;

import lombok.Data;

/**
 * 修改密码请求
 *
 * @author xiaolin
 */
@Data
public class ChangePasswordRequestDTO {

    private String oldPassword;

    private String newPassword;

}

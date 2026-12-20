package com.xiaolin.api.dto;

import lombok.Data;

/**
 * 存量本地账号绑定官网账号请求
 *
 * @author xiaolin
 */
@Data
public class BindAccountRequestDTO {

    private String username;

    /** 本地账号旧密码 */
    private String localPassword;

    /** 官网账号密码 */
    private String websitePassword;

}

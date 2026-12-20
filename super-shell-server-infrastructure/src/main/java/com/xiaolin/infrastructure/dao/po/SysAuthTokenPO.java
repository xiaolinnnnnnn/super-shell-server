package com.xiaolin.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 登录态 token 持久化对象（对应 sys_auth_token 表）
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SysAuthTokenPO {

    private Long id;

    private String tokenKey;

    private String tokenValue;

    private LocalDateTime expireAt;

    private LocalDateTime updatedAt;

}

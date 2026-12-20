package com.xiaolin.domain.business.model.valobj;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 官网账号身份值对象
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class WebsiteAccountVO {

    /** 官网全局不可变 uid */
    private String uid;

    private String username;

    private String nickname;

    /** 1 启用，0 禁用 */
    private Integer status;

}

package com.xiaolin.domain.business.adapter.port;

import com.xiaolin.domain.business.model.valobj.WebsiteAccountVO;

/**
 * 官网账号中心端口（领域层定义，基础设施层通过 HTTP 实现）
 *
 * @author xiaolin
 */
public interface IWebsiteAuthPort {

    /**
     * 官网注册（成功后官网自动创建会话，本地只取账号身份）
     */
    WebsiteAccountVO register(String username, String password, String nickname);

    /**
     * 官网登录校验（官网返回账号身份）
     */
    WebsiteAccountVO login(String username, String password);

    /**
     * 官网修改密码（内部先登录换临时 token 再改密，临时 token 用完即弃）
     */
    void changePassword(String username, String oldPassword, String newPassword);

}

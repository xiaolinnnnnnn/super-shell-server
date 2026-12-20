package com.xiaolin.domain.business.service;

import com.xiaolin.domain.business.model.entity.SysUserEntity;

/**
 * 认证领域服务接口（官网账号中心为权威源，本地为账号镜像）
 *
 * @author xiaolin
 */
public interface IAuthService {

    /**
     * 注册（在线调用官网注册，成功后创建本地镜像账号）
     */
    SysUserEntity register(String username, String rawPassword, String nickname);

    /**
     * 登录（在线优先校验官网，官网不可达时回退本地缓存哈希离线登录）
     */
    SysUserEntity login(String username, String rawPassword);

    /**
     * 绑定存量未绑定本地账号与官网账号（官网已有同名且密码不同时使用）
     */
    SysUserEntity bindAccount(String username, String localPassword, String websitePassword);

    /**
     * 修改密码（在线调用官网改密，成功后更新本地缓存哈希）
     */
    void changePassword(String userId, String oldRawPassword, String newRawPassword);

    /**
     * 当前登录用户
     */
    SysUserEntity currentUser(String userId);

}

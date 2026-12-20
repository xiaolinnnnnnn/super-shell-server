package com.xiaolin.api;

import com.xiaolin.api.dto.BindAccountRequestDTO;
import com.xiaolin.api.dto.ChangePasswordRequestDTO;
import com.xiaolin.api.dto.LoginRequestDTO;
import com.xiaolin.api.dto.LoginResponseDTO;
import com.xiaolin.api.dto.RegisterRequestDTO;
import com.xiaolin.api.dto.UserInfoDTO;
import com.xiaolin.api.response.Response;

/**
 * 认证服务接口
 *
 * @author xiaolin
 */
public interface IAuthApi {

    /**
     * 登录
     */
    Response<LoginResponseDTO> login(LoginRequestDTO requestDTO);

    /**
     * 注册（在线调用官网注册，成功后创建本地镜像并自动登录）
     */
    Response<LoginResponseDTO> register(RegisterRequestDTO requestDTO);

    /**
     * 绑定存量本地账号与官网账号
     */
    Response<LoginResponseDTO> bindAccount(BindAccountRequestDTO requestDTO);

    /**
     * 退出登录
     */
    Response<Void> logout();

    /**
     * 当前登录用户信息
     */
    Response<UserInfoDTO> me();

    /**
     * 修改密码
     */
    Response<Void> changePassword(ChangePasswordRequestDTO requestDTO);

}

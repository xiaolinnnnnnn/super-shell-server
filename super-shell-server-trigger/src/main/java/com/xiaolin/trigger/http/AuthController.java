package com.xiaolin.trigger.http;

import cn.dev33.satoken.stp.StpUtil;
import com.xiaolin.api.IAuthApi;
import com.xiaolin.api.dto.BindAccountRequestDTO;
import com.xiaolin.api.dto.ChangePasswordRequestDTO;
import com.xiaolin.api.dto.LoginRequestDTO;
import com.xiaolin.api.dto.LoginResponseDTO;
import com.xiaolin.api.dto.RegisterRequestDTO;
import com.xiaolin.api.dto.UserInfoDTO;
import com.xiaolin.api.response.Response;
import com.xiaolin.domain.business.model.entity.SysUserEntity;
import com.xiaolin.domain.business.service.IAuthService;
import com.xiaolin.domain.business.service.IUserService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.trigger.http.handler.GlobalExceptionHandler;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证 HTTP 入口：登录态编排（Sa-Token）在控制器完成，账号规则委托领域服务（官网账号中心为权威源）
 *
 * <p>业务异常与未知异常统一交由 {@link GlobalExceptionHandler} 转换。
 *
 * @author xiaolin
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/auth")
@CrossOrigin(origins = "*")
public class AuthController implements IAuthApi {

    @Resource
    private IAuthService authService;

    @Resource
    private IUserService userService;

    @RequestMapping(value = "login", method = RequestMethod.POST)
    @Override
    public Response<LoginResponseDTO> login(@RequestBody LoginRequestDTO requestDTO) {
        String username = requestDTO == null ? null : requestDTO.getUsername();
        String password = requestDTO == null ? null : requestDTO.getPassword();
        SysUserEntity user = authService.login(username, password);
        StpUtil.login(user.getUserId());
        log.info("用户登录成功 userId={} username={}", user.getUserId(), user.getUsername());
        return loginResponse(user);
    }

    @RequestMapping(value = "register", method = RequestMethod.POST)
    @Override
    public Response<LoginResponseDTO> register(@RequestBody RegisterRequestDTO requestDTO) {
        String username = requestDTO == null ? null : requestDTO.getUsername();
        String password = requestDTO == null ? null : requestDTO.getPassword();
        String nickname = requestDTO == null ? null : requestDTO.getNickname();
        SysUserEntity user = authService.register(username, password, nickname);
        StpUtil.login(user.getUserId());
        log.info("用户注册并登录成功 userId={} username={}", user.getUserId(), user.getUsername());
        return loginResponse(user);
    }

    @RequestMapping(value = "bind", method = RequestMethod.POST)
    @Override
    public Response<LoginResponseDTO> bindAccount(@RequestBody BindAccountRequestDTO requestDTO) {
        String username = requestDTO == null ? null : requestDTO.getUsername();
        String localPassword = requestDTO == null ? null : requestDTO.getLocalPassword();
        String websitePassword = requestDTO == null ? null : requestDTO.getWebsitePassword();
        SysUserEntity user = authService.bindAccount(username, localPassword, websitePassword);
        StpUtil.login(user.getUserId());
        log.info("本地账号绑定官网并登录成功 userId={} username={}", user.getUserId(), user.getUsername());
        return loginResponse(user);
    }

    @RequestMapping(value = "logout", method = RequestMethod.POST)
    @Override
    public Response<Void> logout() {
        // 先取当前用户，再注销登录态，最后回收该账号的运行期资源（终端 / SSH / 运行时智能体 / 对话内存态）
        String userId = StpUtil.getLoginIdAsString();
        StpUtil.logout();
        userService.releaseRuntimeResources(userId);
        log.info("用户退出登录 userId={}", userId);
        return Response.<Void>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info("已退出登录")
                .build();
    }

    @RequestMapping(value = "me", method = RequestMethod.GET)
    @Override
    public Response<UserInfoDTO> me() {
        String userId = StpUtil.getLoginIdAsString();
        SysUserEntity user = authService.currentUser(userId);
        return Response.<UserInfoDTO>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(toUserInfo(user))
                .build();
    }

    @RequestMapping(value = "change_password", method = RequestMethod.POST)
    @Override
    public Response<Void> changePassword(@RequestBody ChangePasswordRequestDTO requestDTO) {
        String userId = StpUtil.getLoginIdAsString();
        authService.changePassword(userId,
                requestDTO == null ? null : requestDTO.getOldPassword(),
                requestDTO == null ? null : requestDTO.getNewPassword());
        // 改密后注销该用户全部登录态，要求重新登录，并回收其运行期资源
        StpUtil.logout(userId);
        userService.releaseRuntimeResources(userId);
        return Response.<Void>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info("密码已修改，请重新登录")
                .build();
    }

    private Response<LoginResponseDTO> loginResponse(SysUserEntity user) {
        return Response.<LoginResponseDTO>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(LoginResponseDTO.builder()
                        .token(StpUtil.getTokenValue())
                        .user(toUserInfo(user))
                        .build())
                .build();
    }

    private UserInfoDTO toUserInfo(SysUserEntity user) {
        return UserInfoDTO.builder()
                .userId(user.getUserId())
                .username(user.getUsername())
                .nickname(user.getNickname())
                .role(user.getRole())
                .cloudUid(user.getCloudUid())
                .cloudBound(StringUtils.isNotBlank(user.getCloudUid()))
                .build();
    }

}

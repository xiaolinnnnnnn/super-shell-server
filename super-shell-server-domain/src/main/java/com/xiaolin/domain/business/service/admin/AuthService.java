package com.xiaolin.domain.business.service.admin;

import com.xiaolin.domain.agent.service.IAgentConfigService;
import com.xiaolin.domain.business.adapter.port.IPasswordHasher;
import com.xiaolin.domain.business.adapter.port.IWebsiteAuthPort;
import com.xiaolin.domain.business.adapter.repository.IUserRepository;
import com.xiaolin.domain.business.model.entity.SysUserEntity;
import com.xiaolin.domain.business.model.valobj.UserRoleEnum;
import com.xiaolin.domain.business.model.valobj.UserStatusEnum;
import com.xiaolin.domain.business.model.valobj.WebsiteAccountVO;
import com.xiaolin.domain.business.policy.UserAccountRules;
import com.xiaolin.domain.business.service.IAuthService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 认证领域服务实现
 *
 * <p>身份以官网账号中心为唯一权威源：注册、登录、改密在线走官网；本地只保留账号镜像与
 * BCrypt 缓存哈希用于离线登录；官网不可达（端口统一抛 E0411 {@link AppException}）时
 * 已在本机出现过的账号可离线登录。不依赖 Sa-Token，登录态编排由 trigger 层控制器完成。
 *
 * @author xiaolin
 */
@Slf4j
@Service
public class AuthService implements IAuthService {

    @Resource
    private IUserRepository userRepository;

    @Resource
    private IPasswordHasher passwordHasher;

    @Resource
    private IAgentConfigService agentConfigService;

    @Resource
    private IWebsiteAuthPort websiteAuthPort;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SysUserEntity register(String username, String rawPassword, String nickname) {
        String normalizedUsername = UserAccountRules.validateUsername(username);
        UserAccountRules.validatePassword(rawPassword);
        String normalizedNickname = UserAccountRules.validateNickname(nickname);
        if (userRepository.queryByUsername(normalizedUsername) != null) {
            throw new AppException(ResponseCode.E0405.getCode(), ResponseCode.E0405.getInfo());
        }

        WebsiteAccountVO cloud = websiteAuthPort.register(normalizedUsername, rawPassword, normalizedNickname);

        LocalDateTime now = LocalDateTime.now();
        SysUserEntity user = SysUserEntity.builder()
                .userId(UserAccountRules.newUserId())
                .username(normalizedUsername)
                .password(passwordHasher.encode(rawPassword))
                .nickname(StringUtils.isBlank(cloud.getNickname()) ? normalizedNickname : cloud.getNickname().trim())
                .role(UserRoleEnum.USER.getCode())
                .status(UserStatusEnum.ENABLED.getCode())
                .cloudUid(cloud.getUid())
                .cloudBoundAt(now)
                .build();
        userRepository.insert(user);
        agentConfigService.ensureDefault(user.getUserId());
        migrateLegacyDefaultDataIfFirstUser(user);
        log.info("用户注册成功（官网同步） userId={} username={} cloudUid={}",
                user.getUserId(), user.getUsername(), user.getCloudUid());
        return user;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SysUserEntity login(String username, String rawPassword) {
        if (StringUtils.isBlank(username) || StringUtils.isBlank(rawPassword)) {
            throw new AppException(ResponseCode.E0401.getCode(), "用户名或密码错误");
        }
        String normalizedUsername = username.trim();
        SysUserEntity user = userRepository.queryByUsername(normalizedUsername);
        if (user != null && StringUtils.isBlank(user.getCloudUid())) {
            return loginLegacyUnbound(user, rawPassword);
        }
        if (user != null) {
            return loginBound(user, rawPassword);
        }
        return loginWithoutLocalMirror(normalizedUsername, rawPassword);
    }

    /**
     * 已绑定账号：在线优先校验官网，官网不可达时回退本地缓存哈希离线登录
     */
    private SysUserEntity loginBound(SysUserEntity user, String rawPassword) {
        try {
            WebsiteAccountVO cloud = websiteAuthPort.login(user.getUsername(), rawPassword);
            return refreshMirror(user, cloud, rawPassword);
        } catch (AppException e) {
            if (!isWebsiteUnavailable(e)) {
                throw e;
            }
            if (passwordHasher.matches(rawPassword, user.getPassword())) {
                log.warn("官网不可达，已绑定账号离线登录 userId={}", user.getUserId());
                return user;
            }
            throw new AppException(ResponseCode.E0401.getCode(), "用户名或密码错误");
        }
    }

    /**
     * 本地无镜像：官网注册过的账号首次联网登录时自动创建本地镜像
     */
    private SysUserEntity loginWithoutLocalMirror(String username, String rawPassword) {
        WebsiteAccountVO cloud = websiteAuthPort.login(username, rawPassword);

        LocalDateTime now = LocalDateTime.now();
        SysUserEntity user = SysUserEntity.builder()
                .userId(UserAccountRules.newUserId())
                .username(StringUtils.isBlank(cloud.getUsername()) ? username : cloud.getUsername())
                .password(passwordHasher.encode(rawPassword))
                .nickname(StringUtils.isBlank(cloud.getNickname()) ? username : cloud.getNickname())
                .role(UserRoleEnum.USER.getCode())
                .status(UserStatusEnum.ENABLED.getCode())
                .cloudUid(cloud.getUid())
                .cloudBoundAt(now)
                .build();
        userRepository.insert(user);
        agentConfigService.ensureDefault(user.getUserId());
        migrateLegacyDefaultDataIfFirstUser(user);
        log.info("官网账号首次登录，已创建本地镜像 userId={} username={} cloudUid={}",
                user.getUserId(), user.getUsername(), user.getCloudUid());
        return user;
    }

    /**
     * 存量未绑定本地账号：先验本地密码；官网无同名则自动注册并绑定；
     * 官网已有同名且密码一致直接绑定，不一致要求走绑定流程（E0410）
     */
    private SysUserEntity loginLegacyUnbound(SysUserEntity user, String rawPassword) {
        if (!passwordHasher.matches(rawPassword, user.getPassword())) {
            throw new AppException(ResponseCode.E0401.getCode(), "用户名或密码错误");
        }
        try {
            WebsiteAccountVO cloud = websiteAuthPort.register(user.getUsername(), rawPassword, user.getNickname());
            bindCloud(user, cloud.getUid());
            return refreshMirror(user, cloud, rawPassword);
        } catch (AppException e) {
            if (ResponseCode.E0405.getCode().equals(e.getCode())) {
                return tryBindExistingWebsiteAccount(user, rawPassword);
            }
            if (isWebsiteUnavailable(e)) {
                return offlineLoginLegacyUnbound(user, e);
            }
            throw e;
        }
    }

    private SysUserEntity tryBindExistingWebsiteAccount(SysUserEntity user, String rawPassword) {
        try {
            WebsiteAccountVO cloud = websiteAuthPort.login(user.getUsername(), rawPassword);
            bindCloud(user, cloud.getUid());
            return refreshMirror(user, cloud, rawPassword);
        } catch (AppException e) {
            if (ResponseCode.E0403.getCode().equals(e.getCode())) {
                throw e;
            }
            if (ResponseCode.E0401.getCode().equals(e.getCode())) {
                throw new AppException(ResponseCode.E0410.getCode(), ResponseCode.E0410.getInfo());
            }
            if (isWebsiteUnavailable(e)) {
                return offlineLoginLegacyUnbound(user, e);
            }
            throw e;
        }
    }

    private SysUserEntity offlineLoginLegacyUnbound(SysUserEntity user, AppException cause) {
        log.warn("官网不可达，未绑定本地账号离线登录 userId={} reason={}", user.getUserId(), cause.getMessage());
        return user;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SysUserEntity bindAccount(String username, String localPassword, String websitePassword) {
        if (StringUtils.isBlank(username) || StringUtils.isBlank(localPassword) || StringUtils.isBlank(websitePassword)) {
            throw new IllegalArgumentException("请填写完整的绑定信息");
        }
        SysUserEntity user = userRepository.queryByUsername(username.trim());
        if (user == null) {
            throw new AppException(ResponseCode.E0401.getCode(), "用户名或密码错误");
        }
        if (StringUtils.isNotBlank(user.getCloudUid())) {
            throw new IllegalArgumentException("该账号已绑定官网");
        }
        if (!passwordHasher.matches(localPassword, user.getPassword())) {
            throw new AppException(ResponseCode.E0401.getCode(), "本地密码不正确");
        }

        WebsiteAccountVO cloud = websiteAuthPort.login(user.getUsername(), websitePassword);
        bindCloud(user, cloud.getUid());
        SysUserEntity bound = refreshMirror(user, cloud, websitePassword);
        log.info("本地存量账号绑定官网成功 userId={} cloudUid={}", bound.getUserId(), bound.getCloudUid());
        return bound;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void changePassword(String userId, String oldRawPassword, String newRawPassword) {
        SysUserEntity user = userRepository.queryByUserId(userId);
        if (user == null) {
            throw new AppException(ResponseCode.E0401.getCode(), ResponseCode.E0401.getInfo());
        }
        if (StringUtils.isBlank(user.getCloudUid())) {
            throw new AppException(ResponseCode.E0410.getCode(), ResponseCode.E0410.getInfo());
        }
        if (StringUtils.isBlank(oldRawPassword)) {
            throw new AppException(ResponseCode.E0406.getCode(), ResponseCode.E0406.getInfo());
        }
        UserAccountRules.validatePassword(newRawPassword);
        websiteAuthPort.changePassword(user.getUsername(), oldRawPassword, newRawPassword);
        userRepository.updatePassword(userId, passwordHasher.encode(newRawPassword));
        log.info("用户修改密码成功（官网同步） userId={}", userId);
    }

    @Override
    public SysUserEntity currentUser(String userId) {
        SysUserEntity user = userRepository.queryByUserId(userId);
        if (user == null) {
            throw new AppException(ResponseCode.E0401.getCode(), ResponseCode.E0401.getInfo());
        }
        return user;
    }

    private void bindCloud(SysUserEntity user, String cloudUid) {
        LocalDateTime now = LocalDateTime.now();
        userRepository.updateCloudBinding(user.getUserId(), cloudUid, now);
        user.setCloudUid(cloudUid);
        user.setCloudBoundAt(now);
    }

    /**
     * 在线校验通过后刷新本地镜像：昵称以官网为准，缓存哈希更新为本次通过校验的密码
     */
    private SysUserEntity refreshMirror(SysUserEntity user, WebsiteAccountVO cloud, String rawPassword) {
        String nickname = StringUtils.isBlank(cloud.getNickname()) ? user.getNickname() : cloud.getNickname().trim();
        String encodedPassword = passwordHasher.encode(rawPassword);
        userRepository.updateCloudMirror(user.getUserId(), nickname, encodedPassword);
        user.setNickname(nickname);
        user.setPassword(encodedPassword);
        if (StringUtils.isBlank(user.getCloudUid()) && StringUtils.isNotBlank(cloud.getUid())) {
            user.setCloudUid(cloud.getUid());
        }
        return user;
    }

    /**
     * 新装环境无存量用户时，第一个登录/注册的账号承接 user_id='default' 的历史数据
     */
    private void migrateLegacyDefaultDataIfFirstUser(SysUserEntity user) {
        if (userRepository.queryList().size() != 1) {
            return;
        }
        int migrated = userRepository.migrateLegacyDefaultData(user.getUserId());
        if (migrated > 0) {
            log.info("已将 user_id=default 的存量数据迁移到首个账号 userId={}，共 {} 行", user.getUserId(), migrated);
        }
    }

    private boolean isWebsiteUnavailable(AppException e) {
        return e != null && ResponseCode.E0411.getCode().equals(e.getCode());
    }

}

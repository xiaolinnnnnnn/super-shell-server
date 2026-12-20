package com.xiaolin.test.domain.business;

import com.xiaolin.domain.agent.service.IAgentConfigService;
import com.xiaolin.domain.business.adapter.port.IPasswordHasher;
import com.xiaolin.domain.business.adapter.port.IWebsiteAuthPort;
import com.xiaolin.domain.business.adapter.repository.IUserRepository;
import com.xiaolin.domain.business.model.entity.SysUserEntity;
import com.xiaolin.domain.business.model.valobj.WebsiteAccountVO;
import com.xiaolin.domain.business.service.admin.AuthService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.time.LocalDateTime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 认证领域服务：官网权威源在线优先 / 离线回退 / 存量绑定 单测
 *
 * @author xiaolin
 */
public class AuthServiceWebsiteTest {

    private AuthService authService;
    private IUserRepository userRepository;
    private IPasswordHasher passwordHasher;
    private IAgentConfigService agentConfigService;
    private IWebsiteAuthPort websiteAuthPort;

    @Before
    public void setUp() throws Exception {
        userRepository = mock(IUserRepository.class);
        passwordHasher = mock(IPasswordHasher.class);
        agentConfigService = mock(IAgentConfigService.class);
        websiteAuthPort = mock(IWebsiteAuthPort.class);

        authService = new AuthService();
        setField("userRepository", userRepository);
        setField("passwordHasher", passwordHasher);
        setField("agentConfigService", agentConfigService);
        setField("websiteAuthPort", websiteAuthPort);

        when(passwordHasher.encode(anyString())).thenAnswer(inv -> "ENC(" + inv.getArgument(0) + ")");
        when(passwordHasher.matches(anyString(), anyString())).thenAnswer(inv -> {
            String raw = inv.getArgument(0);
            String encoded = inv.getArgument(1);
            return ("ENC(" + raw + ")").equals(encoded);
        });
    }

    @Test
    public void register_callsWebsiteAndCreatesLocalMirror() {
        when(websiteAuthPort.register("alice", "secret12", "Alice"))
                .thenReturn(account("uid-alice", "alice", "Alice"));

        SysUserEntity user = authService.register("alice", "secret12", "Alice");

        assertEquals("uid-alice", user.getCloudUid());
        assertNotNull(user.getCloudBoundAt());
        assertEquals("ENC(secret12)", user.getPassword());
        assertEquals("Alice", user.getNickname());
        verify(userRepository).insert(any(SysUserEntity.class));
        verify(agentConfigService).ensureDefault(user.getUserId());
    }

    @Test
    public void register_returnsE0411WhenWebsiteUnavailable() {
        when(websiteAuthPort.register(anyString(), anyString(), anyString()))
                .thenThrow(new AppException(ResponseCode.E0411.getCode(), ResponseCode.E0411.getInfo()));
        assertAppException(() -> authService.register("alice", "secret12", "Alice"),
                ResponseCode.E0411.getCode());
        verify(userRepository, never()).insert(any());
    }

    @Test
    public void register_rejectsPasswordWithoutLetterAndDigit() {
        assertIllegalArgument(() -> authService.register("alice", "onlyletters", "Alice"));
        assertIllegalArgument(() -> authService.register("alice", "12345678", "Alice"));
    }

    @Test
    public void login_boundOnlineRefreshesMirror() {
        SysUserEntity user = boundUser("alice", "uid-alice", "Alice", "ENC(secret12)");
        when(userRepository.queryByUsername("alice")).thenReturn(user);
        when(websiteAuthPort.login("alice", "secret12"))
                .thenReturn(account("uid-alice", "alice", "AliceNew"));

        SysUserEntity result = authService.login("alice", "secret12");

        assertEquals("AliceNew", result.getNickname());
        verify(userRepository).updateCloudMirror(user.getUserId(), "AliceNew", "ENC(secret12)");
    }

    @Test
    public void login_boundOfflineFallsBackToCachedHash() {
        SysUserEntity user = boundUser("alice", "uid-alice", "Alice", "ENC(secret12)");
        when(userRepository.queryByUsername("alice")).thenReturn(user);
        when(websiteAuthPort.login(anyString(), anyString())).thenThrow(new AppException(ResponseCode.E0411.getCode(), ResponseCode.E0411.getInfo()));

        SysUserEntity result = authService.login("alice", "secret12");
        assertEquals(user.getUserId(), result.getUserId());

        assertAppException(() -> authService.login("alice", "wrong123"), ResponseCode.E0401.getCode());
    }

    @Test
    public void login_withoutLocalMirror_createsMirrorFromWebsite() {
        when(userRepository.queryByUsername("bob")).thenReturn(null);
        when(websiteAuthPort.login("bob", "secret12"))
                .thenReturn(account("uid-bob", "Bob", "Bobby"));

        SysUserEntity result = authService.login("bob", "secret12");

        assertEquals("uid-bob", result.getCloudUid());
        assertEquals("Bobby", result.getNickname());
        assertEquals("ENC(secret12)", result.getPassword());
        verify(userRepository).insert(any(SysUserEntity.class));
        verify(agentConfigService).ensureDefault(result.getUserId());
    }

    @Test
    public void login_withoutLocalMirror_returnsE0411WhenOffline() {
        when(userRepository.queryByUsername("bob")).thenReturn(null);
        when(websiteAuthPort.login("bob", "secret12")).thenThrow(new AppException(ResponseCode.E0411.getCode(), ResponseCode.E0411.getInfo()));
        assertAppException(() -> authService.login("bob", "secret12"), ResponseCode.E0411.getCode());
    }

    @Test
    public void login_legacyUnbound_autoRegistersOnWebsite() {
        SysUserEntity legacy = legacyUser("admin", "ENC(secret12)");
        when(userRepository.queryByUsername("admin")).thenReturn(legacy);
        when(websiteAuthPort.register("admin", "secret12", "管理员"))
                .thenReturn(account("uid-admin", "admin", "管理员"));

        SysUserEntity result = authService.login("admin", "secret12");

        assertEquals("uid-admin", result.getCloudUid());
        verify(userRepository).updateCloudBinding(eq(legacy.getUserId()), eq("uid-admin"), any(LocalDateTime.class));
    }

    @Test
    public void login_legacyUnbound_conflictRequiresBind() {
        SysUserEntity legacy = legacyUser("admin", "ENC(secret12)");
        when(userRepository.queryByUsername("admin")).thenReturn(legacy);
        when(websiteAuthPort.register("admin", "secret12", "管理员"))
                .thenThrow(new AppException(ResponseCode.E0405.getCode(), ResponseCode.E0405.getInfo()));
        when(websiteAuthPort.login("admin", "secret12"))
                .thenThrow(new AppException(ResponseCode.E0401.getCode(), "用户名或密码错误"));

        assertAppException(() -> authService.login("admin", "secret12"), ResponseCode.E0410.getCode());
    }

    @Test
    public void bindAccount_bindsWebsiteIdentity() {
        SysUserEntity legacy = legacyUser("admin", "ENC(local123)");
        when(userRepository.queryByUsername("admin")).thenReturn(legacy);
        when(websiteAuthPort.login("admin", "site1234"))
                .thenReturn(account("uid-admin", "admin", "官网昵称"));

        SysUserEntity result = authService.bindAccount("admin", "local123", "site1234");

        assertEquals("uid-admin", result.getCloudUid());
        assertEquals("ENC(site1234)", result.getPassword());
        assertEquals("官网昵称", result.getNickname());
        verify(userRepository).updateCloudBinding(eq(legacy.getUserId()), eq("uid-admin"), any(LocalDateTime.class));
    }

    @Test
    public void changePassword_callsWebsiteAndUpdatesLocalHash() {
        SysUserEntity user = boundUser("alice", "uid-alice", "Alice", "ENC(secret12)");
        when(userRepository.queryByUserId("user-alice")).thenReturn(user);

        authService.changePassword("user-alice", "secret12", "newSecret34");

        verify(websiteAuthPort).changePassword("alice", "secret12", "newSecret34");
        verify(userRepository).updatePassword("user-alice", "ENC(newSecret34)");
    }

    @Test
    public void changePassword_returnsE0411WhenOffline() {
        SysUserEntity user = boundUser("alice", "uid-alice", "Alice", "ENC(secret12)");
        when(userRepository.queryByUserId("user-alice")).thenReturn(user);
        org.mockito.Mockito.doThrow(new AppException(ResponseCode.E0411.getCode(), ResponseCode.E0411.getInfo()))
                .when(websiteAuthPort).changePassword(anyString(), anyString(), anyString());

        assertAppException(() -> authService.changePassword("user-alice", "secret12", "newSecret34"),
                ResponseCode.E0411.getCode());
        verify(userRepository, never()).updatePassword(anyString(), anyString());
    }

    private SysUserEntity boundUser(String username, String cloudUid, String nickname, String password) {
        return SysUserEntity.builder()
                .userId("user-" + username)
                .username(username)
                .nickname(nickname)
                .password(password)
                .role("user")
                .status(1)
                .cloudUid(cloudUid)
                .cloudBoundAt(LocalDateTime.now())
                .build();
    }

    private SysUserEntity legacyUser(String username, String password) {
        return SysUserEntity.builder()
                .userId("user-" + username)
                .username(username)
                .nickname("管理员")
                .password(password)
                .role("admin")
                .status(1)
                .build();
    }

    private WebsiteAccountVO account(String uid, String username, String nickname) {
        return WebsiteAccountVO.builder().uid(uid).username(username).nickname(nickname).status(1).build();
    }

    private void assertIllegalArgument(Runnable action) {
        try {
            action.run();
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertEquals("密码必须同时包含字母和数字", e.getMessage());
        }
    }

    private void assertAppException(Runnable action, String expectedCode) {
        try {
            action.run();
            fail("expected AppException " + expectedCode);
        } catch (AppException e) {
            assertEquals(expectedCode, e.getCode());
        }
    }

    private void setField(String name, Object value) throws Exception {
        Field field = AuthService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(authService, value);
    }
}

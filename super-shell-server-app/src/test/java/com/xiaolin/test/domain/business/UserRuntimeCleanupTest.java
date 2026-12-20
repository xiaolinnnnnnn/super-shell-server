package com.xiaolin.test.domain.business;

import com.xiaolin.domain.agent.service.IChatService;
import com.xiaolin.domain.agent.service.IAgentConfigService;
import com.xiaolin.domain.agent.service.IDynamicAgentRegistry;
import com.xiaolin.domain.business.adapter.repository.IUserRepository;
import com.xiaolin.domain.business.service.admin.UserService;
import com.xiaolin.domain.shell.adapter.port.ISshSessionPort;
import com.xiaolin.domain.shell.adapter.repository.ISshConnectionRepository;
import com.xiaolin.domain.shell.model.entity.SshConnectionEntity;
import com.xiaolin.domain.shell.service.ISshTerminalService;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 登出 / 切换账号运行态回收单测：
 * 必须关闭该账号全部终端、断开其 SSH、回收对话运行态与运行时智能体 Bean，且不删除已落库数据。
 *
 * @author xiaolin
 */
public class UserRuntimeCleanupTest {

    private static final String USER_ID = "user-logout-001";

    private UserService userService;
    private ISshConnectionRepository sshConnectionRepository;
    private ISshSessionPort sshSessionPort;
    private ISshTerminalService sshTerminalService;
    private IChatService chatService;
    private IDynamicAgentRegistry dynamicAgentRegistry;

    @Before
    public void setUp() throws Exception {
        sshConnectionRepository = mock(ISshConnectionRepository.class);
        sshSessionPort = mock(ISshSessionPort.class);
        sshTerminalService = mock(ISshTerminalService.class);
        chatService = mock(IChatService.class);
        dynamicAgentRegistry = mock(IDynamicAgentRegistry.class);

        userService = new UserService();
        setField("agentConfigService", mock(IAgentConfigService.class));
        setField("sshConnectionRepository", sshConnectionRepository);
        setField("sshSessionPort", sshSessionPort);
        setField("sshTerminalService", sshTerminalService);
        setField("chatService", chatService);
        setField("dynamicAgentRegistry", dynamicAgentRegistry);
    }

    @Test
    public void releaseRuntimeResources_shouldReleaseAllRuntimeResourcesWithoutDeletingData() {
        when(sshConnectionRepository.queryConnectionListByUserId(USER_ID))
                .thenReturn(List.of(connection("conn-1"), connection("conn-2")));

        userService.releaseRuntimeResources(USER_ID);

        verify(sshTerminalService).closeTerminalsByConnection("conn-1");
        verify(sshTerminalService).closeTerminalsByConnection("conn-2");
        verify(sshSessionPort).disconnect("conn-1");
        verify(sshSessionPort).disconnect("conn-2");
        verify(chatService).releaseUserRuntimeState(USER_ID);
        verify(dynamicAgentRegistry).evictByUser(USER_ID);

        verify(chatService, never()).deleteSession(any(), any());
    }

    @Test
    public void releaseRuntimeResources_shouldContinueWhenOneStepFails() {
        when(sshConnectionRepository.queryConnectionListByUserId(USER_ID))
                .thenReturn(List.of(connection("conn-1")));
        doThrow(new IllegalStateException("终端关闭失败"))
                .when(sshTerminalService).closeTerminalsByConnection("conn-1");

        userService.releaseRuntimeResources(USER_ID);

        verify(sshSessionPort).disconnect("conn-1");
        verify(chatService).releaseUserRuntimeState(USER_ID);
        verify(dynamicAgentRegistry).evictByUser(USER_ID);
    }

    @Test
    public void releaseRuntimeResources_shouldIgnoreBlankUserId() {
        userService.releaseRuntimeResources("  ");

        verify(sshConnectionRepository, never()).queryConnectionListByUserId(any());
        verify(chatService, never()).releaseUserRuntimeState(any());
        verify(dynamicAgentRegistry, never()).evictByUser(any());
    }

    private SshConnectionEntity connection(String connectionId) {
        return SshConnectionEntity.builder().connectionId(connectionId).userId(USER_ID).build();
    }

    private void setField(String name, Object value) throws Exception {
        Field field = UserService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(userService, value);
    }
}

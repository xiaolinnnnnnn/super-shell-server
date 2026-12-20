package com.xiaolin.test.cases.react;

import com.xiaolin.cases.react.factory.DefaultReActFactory;
import com.xiaolin.cases.react.utils.TerminalSessionBinder;
import com.xiaolin.domain.shell.model.entity.TerminalSessionEntity;
import com.xiaolin.domain.shell.service.ISshTerminalService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 终端会话绑定器归属校验测试：
 * 聊天请求里携带的 terminalSessionId 必须属于当前用户，不能借他人终端执行命令或读输出。
 *
 * @author xiaolin
 */
public class TerminalSessionBinderTest {

    private ISshTerminalService terminalService;
    private TerminalSessionBinder binder;

    @Before
    public void setUp() throws Exception {
        terminalService = mock(ISshTerminalService.class);
        binder = new TerminalSessionBinder();
        Field field = TerminalSessionBinder.class.getDeclaredField("sshTerminalService");
        field.setAccessible(true);
        field.set(binder, terminalService);
    }

    @After
    public void tearDown() {
        binder.releaseSession("s-own");
        binder.releaseSession("s-b");
        binder.releaseSession("s-dead");
        binder.releaseSession("s-rebind");
    }

    @Test
    public void bindInitial_shouldBindOwnedTerminal() {
        TerminalSessionEntity entity = TerminalSessionEntity.builder()
                .sessionId("term-a").connectionId("conn-1").userId("user-a").status(1).build();
        when(terminalService.getTerminalSession("user-a", "term-a")).thenReturn(entity);

        String effective = binder.bindInitial("user-a", "s-own", "term-a");

        assertEquals("term-a", effective);
    }

    @Test
    public void bindInitial_shouldRejectForeignTerminal() {
        when(terminalService.getTerminalSession("user-b", "term-a"))
                .thenThrow(new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo()));

        try {
            binder.bindInitial("user-b", "s-b", "term-a");
            fail("携带他人终端会话应被拒绝");
        } catch (AppException e) {
            assertEquals(ResponseCode.E0404.getCode(), e.getCode());
        }

        // 被拒绝后不应留下绑定
        assertNull(binder.bindInitial("user-b", "s-b", null));
    }

    @Test
    public void bindInitial_shouldIgnoreClosedTerminal() {
        when(terminalService.getTerminalSession("user-a", "term-dead"))
                .thenThrow(new IllegalArgumentException("终端会话不存在或已关闭"));

        assertNull("已关闭终端按无终端处理，不阻断对话", binder.bindInitial("user-a", "s-dead", "term-dead"));
    }

    @Test
    public void rebindAlive_shouldDropForeignTerminal() {
        when(terminalService.getTerminalSession("user-a", "term-other"))
                .thenThrow(new AppException(ResponseCode.E0404.getCode(), ResponseCode.E0404.getInfo()));
        DefaultReActFactory.DynamicContext context = DefaultReActFactory.DynamicContext.builder()
                .sessionId("s-rebind")
                .userId("user-a")
                .terminalSessionId("term-other")
                .build();

        String effective = binder.rebindAlive("user-a", context);

        assertNull("不属于当前用户的终端应被解绑", effective);
        assertNull(context.getTerminalSessionId());
        verify(terminalService).getTerminalSession("user-a", "term-other");
    }

}

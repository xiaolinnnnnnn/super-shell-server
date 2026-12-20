package com.xiaolin.domain.agent.service.turn;

import com.xiaolin.domain.agent.model.entity.TurnEntity;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.ConcurrentHashMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 轮次域「登出 / 切换账号时回收会话运行态」白盒单测。
 *
 * <p>登出要把运行槽、取消标记、中止记录、子会话映射一起清掉，
 * 不能把上一个账号的「半截中断状态」留给下一个登录的账号。
 *
 * @author xiaolin
 */
public class TurnControlServiceReleaseSessionTest {

    private static final String APP_NAME = "super_shell-app";

    private TurnControlService turnControlService;
    private TurnSessionService turnSessionService;

    @Before
    public void setUp() {
        turnControlService = new TurnControlService();
        turnSessionService = new TurnSessionService();
        setField(turnControlService, "turnSessionService", turnSessionService);
    }

    @Test
    public void releaseSession_shouldClearRunningTurnAndAllMarks() {
        String sessionId = "session-release-1";
        TurnEntity turn = turnControlService.begin(sessionId);
        assertTrue("登记后会话应处于运行中", turnControlService.isRunning(sessionId));

        turnControlService.releaseSession(sessionId);

        assertTrue("运行中的轮次应被取消标记", turn.isCancelled());
        assertFalse("运行槽应被清空", turnControlService.isRunning(sessionId));
        assertFalse("取消标记应被清掉，不影响下次登录", turnControlService.isCancelled(sessionId));
        assertFalse("不应留下可继续的中断记录", turnControlService.hasInterruption(sessionId, 60_000L));
        assertEquals("中止步骤也应清空", "", turnControlService.interruptionStep(sessionId));
    }

    @Test
    public void releaseSession_shouldClearChildMappings() {
        String parent = "session-parent";
        String child = "subagent-child-1";
        turnControlService.begin(parent);
        turnControlService.linkChild(child, parent);
        turnControlService.cancel(parent);
        assertTrue("取消父会话应连带标记子会话", turnControlService.isCancelled(child));

        turnControlService.releaseSession(parent);

        assertFalse("父会话解除后子会话不应保留取消标记", turnControlService.isCancelled(child));
        turnControlService.unlinkChild(child);
    }

    @Test
    public void releaseSession_shouldIgnoreBlankSessionId() {
        String sessionId = "session-running";
        turnControlService.begin(sessionId);

        turnControlService.releaseSession("  ");

        assertTrue("空会话 ID 不应影响其他会话", turnControlService.isRunning(sessionId));
        turnControlService.releaseSession(sessionId);
    }

    @Test
    public void clearUserSessions_shouldRemoveOnlyTargetUserSessions() {
        turnSessionService.createSession(APP_NAME, "user-a", new ConcurrentHashMap<>(), "session-a")
                .blockingGet();
        turnSessionService.createSession(APP_NAME, "user-b", new ConcurrentHashMap<>(), "session-b")
                .blockingGet();

        turnSessionService.clearUserSessions("user-a");

        assertTrue("目标用户的内存会话应全部清空",
                turnSessionService.listSessions(APP_NAME, "user-a").blockingGet().sessions().isEmpty());
        assertEquals("其他用户的会话不应受影响",
                1, turnSessionService.listSessions(APP_NAME, "user-b").blockingGet().sessions().size());
    }

    private static void setField(Object target, String name, Object value) {
        try {
            java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException("注入字段失败: " + name, e);
        }
    }
}

package com.xiaolin.domain.agent.service.turn;

import com.google.adk.events.Event;
import com.google.adk.sessions.Session;
import com.google.genai.types.Content;
import com.google.genai.types.Part;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 轮次域「会话历史回滚」白盒单测。
 *
 * <p>回滚属于轮次域自有能力：存储（{@link TurnSessionService}）也在轮次域，
 * 因此这里不需要任何跨领域假对象——直接对真实内存存储做「写入 → 回滚 → 校验」，
 * 外加一条失败兜底断言（回滚异常不能让取消收尾崩掉）。
 */
public class TurnControlServiceRollbackTest {

    private static final String APP_NAME = "super_shell-app";
    private static final String USER_ID = "user-001";
    private static final String SESSION_ID = "session-rollback";

    private TurnControlService turnControlService;
    private TurnSessionService turnSessionService;

    @Before
    public void setUp() throws Exception {
        turnControlService = new TurnControlService();
        turnSessionService = new TurnSessionService();
        setField(turnControlService, "turnSessionService", turnSessionService);
    }

    @Test
    public void shouldRollbackEventsAfterLastUserMessage() {
        Session session = turnSessionService
                .createSession(APP_NAME, USER_ID, new ConcurrentHashMap<>(), SESSION_ID)
                .blockingGet();
        turnSessionService.appendEvent(session, event("user", "帮我修一下 nginx")).blockingGet();
        turnSessionService.appendEvent(session, event("assistant", "我先看配置……")).blockingGet();
        turnSessionService.appendEvent(session, event("assistant", "半截的工具调用")).blockingGet();

        int removed = turnControlService.rollbackToLastUserMessage(APP_NAME, USER_ID, SESSION_ID);

        assertEquals("最后一个 user 事件之后的 2 条应被删除", 2, removed);
        List<Event> events = turnSessionService
                .getSession(APP_NAME, USER_ID, SESSION_ID, java.util.Optional.empty())
                .blockingGet()
                .events();
        assertEquals("回滚后只剩提问本身", 1, events.size());
        assertEquals("剩下的应是 user 事件", "user", events.get(0).content()
                .flatMap(Content::role).orElse(""));
    }

    @Test
    public void shouldReturnZeroWhenSessionDoesNotExist() {
        int removed = turnControlService.rollbackToLastUserMessage(APP_NAME, USER_ID, "no-such-session");

        assertEquals("会话不存在时没有可回滚内容", 0, removed);
    }

    @Test
    public void shouldReturnMinusOneWhenStorageThrows() throws Exception {
        TurnSessionService brokenStorage = mock(TurnSessionService.class);
        when(brokenStorage.rollbackToLastUserMessage(APP_NAME, USER_ID, SESSION_ID))
                .thenThrow(new IllegalStateException("storage broken"));
        setField(turnControlService, "turnSessionService", brokenStorage);

        int removed = turnControlService.rollbackToLastUserMessage(APP_NAME, USER_ID, SESSION_ID);

        assertEquals("回滚失败应吞异常并返回 -1，不向上抛", -1, removed);
    }

    // ═══════════════════════════════════════════════════════════════
    //  测试辅助
    // ═══════════════════════════════════════════════════════════════

    /** 构造一条最小事件：仅角色 + 文本 */
    private Event event(String role, String text) {
        return Event.builder()
                .id("event-" + Map.of("role", role, "text", text).hashCode())
                .invocationId("inv-1")
                .author("user".equals(role) ? "user" : "assistant")
                .content(Content.builder()
                        .role(role)
                        .parts(Part.builder().text(text).build())
                        .build())
                .build();
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }
}

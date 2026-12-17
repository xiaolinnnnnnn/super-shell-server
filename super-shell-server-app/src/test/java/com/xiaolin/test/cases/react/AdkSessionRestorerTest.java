package com.xiaolin.test.cases.react;

import com.google.adk.events.Event;
import com.google.adk.sessions.BaseSessionService;
import com.google.adk.sessions.Session;
import com.xiaolin.cases.react.utils.AdkSessionRestorer;
import io.reactivex.rxjava3.core.Maybe;
import io.reactivex.rxjava3.core.Single;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AdkSessionRestorer 单元测试
 *
 * <p>覆盖「服务重启后继续用旧 sessionId」这一场景：
 * 会话存在时不动；缺失时按原 id 重建，并把 DB 历史回放成 ADK 事件（跳过本轮重复的用户消息与工具消息）。
 *
 * @author xiaolin
 */
public class AdkSessionRestorerTest {

    private static final String APP_NAME = "sshAgent";
    private static final String USER_ID = "default";
    private static final String SESSION_ID = "c39f9c81-0393-40b6-b0ae-f4c449f1c1b0";
    private static final String AGENT_ID = "100000";

    private final BaseSessionService sessionService = mock(BaseSessionService.class);
    private final AdkSessionRestorer restorer = new AdkSessionRestorer();

    @Test
    public void shouldKeepSessionWhenAlreadyExists() {
        when(sessionService.getSession(APP_NAME, USER_ID, SESSION_ID, java.util.Optional.empty()))
                .thenReturn(Maybe.just(mock(Session.class)));

        boolean repaired = restorer.ensure(sessionService, APP_NAME, USER_ID, SESSION_ID,
                AGENT_ID, history(), "现在这轮");

        assertFalse("会话已存在时不应重建", repaired);
        verify(sessionService, never()).createSession(anyString(), anyString(), any(), anyString());
    }

    @Test
    public void shouldRebuildSessionAndReplayHistoryWhenMissing() {
        when(sessionService.getSession(APP_NAME, USER_ID, SESSION_ID, java.util.Optional.empty()))
                .thenReturn(Maybe.empty());
        Session session = mock(Session.class);
        when(sessionService.createSession(eq(APP_NAME), eq(USER_ID), any(), eq(SESSION_ID)))
                .thenReturn(Single.just(session));
        when(sessionService.appendEvent(any(), any())).thenReturn(Single.just(mock(Event.class)));

        boolean repaired = restorer.ensure(sessionService, APP_NAME, USER_ID, SESSION_ID,
                AGENT_ID, history(), "现在这轮");

        assertTrue("会话缺失时应当重建", repaired);
        verify(sessionService, times(1))
                .createSession(eq(APP_NAME), eq(USER_ID), any(), eq(SESSION_ID));

        /* 历史 = [user 你好, assistant 你好呀, tool 输出, user 现在这轮] → 只回放前两条 */
        ArgumentCaptor<Event> captor = ArgumentCaptor.forClass(Event.class);
        verify(sessionService, times(2)).appendEvent(eq(session), captor.capture());

        List<Event> events = captor.getAllValues();
        assertEquals("user", events.get(0).author());
        assertEquals("你好", textOf(events.get(0)));
        assertEquals(AGENT_ID, events.get(1).author());
        assertEquals("你好呀", textOf(events.get(1)));
    }

    @Test
    public void shouldSkipReplayWhenSessionServiceNull() {
        assertFalse(restorer.ensure(null, APP_NAME, USER_ID, SESSION_ID, AGENT_ID, history(), "现在这轮"));
    }

    private String textOf(Event event) {
        return event.content()
                .flatMap(content -> content.parts())
                .orElse(List.of())
                .stream()
                .findFirst()
                .flatMap(part -> part.text())
                .orElse("");
    }

    private List<Map<String, Object>> history() {
        List<Map<String, Object>> history = new ArrayList<>();
        history.add(message("user", "你好"));
        history.add(message("assistant", "你好呀"));
        history.add(message("tool", "命令输出"));
        history.add(message("user", "现在这轮"));
        return history;
    }

    private Map<String, Object> message(String role, String content) {
        Map<String, Object> message = new HashMap<>();
        message.put("role", role);
        message.put("content", content);
        return message;
    }

}

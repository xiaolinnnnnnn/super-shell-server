package com.xiaolin.test.domain.agent;

import com.xiaolin.domain.agent.adapter.repository.IChatHistoryRepository;
import com.xiaolin.domain.agent.service.ITurnControlService;
import com.xiaolin.domain.agent.service.armory.catalog.RuntimeAgentSessionCatalog;
import com.xiaolin.domain.agent.service.chat.ChatService;
import com.xiaolin.domain.agent.service.context.provider.impl.ToolResultProvider;
import com.xiaolin.domain.agent.service.intent.ContextTracker;
import com.xiaolin.domain.agent.service.prompt.dynamic.MilestoneTracker;
import com.xiaolin.domain.agent.service.turn.TurnSessionService;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 对话运行态回收单测（登出 / 切换账号）：
 * 逐个会话清理轮次、上下文、里程碑、工具结果、终端与会话绑定，且不删除落库数据。
 *
 * @author xiaolin
 */
public class ChatServiceRuntimeReleaseTest {

    private static final String USER_ID = "user-release-001";

    private ChatService chatService;
    private IChatHistoryRepository chatHistoryRepository;
    private TurnSessionService turnSessionService;
    private ITurnControlService turnControlService;
    private ContextTracker contextTracker;
    private MilestoneTracker milestoneTracker;
    private ToolResultProvider toolResultProvider;
    private RuntimeAgentSessionCatalog runtimeAgentSessionCatalog;

    @Before
    public void setUp() throws Exception {
        chatHistoryRepository = mock(IChatHistoryRepository.class);
        turnSessionService = mock(TurnSessionService.class);
        turnControlService = mock(ITurnControlService.class);
        contextTracker = mock(ContextTracker.class);
        milestoneTracker = mock(MilestoneTracker.class);
        toolResultProvider = mock(ToolResultProvider.class);
        runtimeAgentSessionCatalog = mock(RuntimeAgentSessionCatalog.class);

        chatService = new ChatService();
        setField("chatHistoryRepository", chatHistoryRepository);
        setField("turnSessionService", turnSessionService);
        setField("turnControlService", turnControlService);
        setField("contextTracker", contextTracker);
        setField("milestoneTracker", milestoneTracker);
        setField("toolResultProvider", toolResultProvider);
        setField("runtimeAgentSessionCatalog", runtimeAgentSessionCatalog);
    }

    @Test
    public void releaseUserRuntimeState_shouldClearAdkSessionsAndPerSessionCaches() {
        when(chatHistoryRepository.querySessionIdsByUserId(USER_ID)).thenReturn(List.of("s-1", "s-2"));

        chatService.releaseUserRuntimeState(USER_ID);

        verify(turnSessionService).clearUserSessions(USER_ID);
        verify(turnControlService).releaseSession("s-1");
        verify(turnControlService).releaseSession("s-2");
        verify(contextTracker).clear("s-1");
        verify(contextTracker).clear("s-2");
        verify(milestoneTracker).clear("s-1");
        verify(milestoneTracker).clear("s-2");
        verify(toolResultProvider).clear("s-1");
        verify(toolResultProvider).clear("s-2");
        verify(runtimeAgentSessionCatalog).unbind("s-1");
        verify(runtimeAgentSessionCatalog).unbind("s-2");
        // 只清运行态，不删库中会话与消息
        verify(chatHistoryRepository, never()).deleteSessionCascade(any());
    }

    @Test
    public void releaseUserRuntimeState_shouldIgnoreBlankUserId() {
        chatService.releaseUserRuntimeState(" ");

        verify(turnSessionService, never()).clearUserSessions(any());
        verify(chatHistoryRepository, never()).querySessionIdsByUserId(any());
    }

    private void setField(String name, Object value) throws Exception {
        Field field = ChatService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(chatService, value);
    }
}

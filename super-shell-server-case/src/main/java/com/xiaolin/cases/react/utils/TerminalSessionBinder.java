package com.xiaolin.cases.react.utils;

import com.xiaolin.cases.react.factory.DefaultReActFactory;
import com.xiaolin.domain.agent.service.armory.matter.tools.ssh.SshExecuteAdkTool;
import com.xiaolin.domain.shell.service.ISshTerminalService;
import jakarta.annotation.Resource;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

/**
 * 终端会话绑定器 —— 「会话 ↔ SSH 终端」三处绑定的唯一出口。
 *
 * <p>三处绑定缺一不可：
 * <ul>
 *   <li>ReAct 会话映射（本类静态表）：同会话多轮复用、RootNode 回退取值；</li>
 *   <li>线程 ThreadLocal（本类 + {@link SshExecuteAdkTool} 各一份）：
 *       工具跑在 ADK 响应式线程池上，ThreadLocal 必须落在真正执行链路的线程；</li>
 *   <li>{@link SshExecuteAdkTool} 的 ADK 会话表：sessionId → terminalSessionId 兜底映射。</li>
 * </ul>
 *
 * <p>三个入口对应三个生命周期点：
 * <ul>
 *   <li>{@link #bindInitial}：RootNode 开轮，取入参或缓存绑定（不校验存活）；</li>
 *   <li>{@link #rebindAlive}：AICallNode 每步重校验存活，失效即解绑（终端可能被闲置回收 / SSH 掉线 / 用户重连换了新终端）；</li>
 *   <li>{@link #releaseSession}：UserFeedbackNode 会话收尾，三处一起解绑。</li>
 * </ul>
 */
@Slf4j
@Component
public class TerminalSessionBinder {

    /** 会话 → 终端会话 ID 映射（ReAct 层自己的缓存） */
    private static final Map<String, String> SESSION_TERMINAL_MAPPING = new ConcurrentHashMap<>();

    /** 当前线程绑定的终端会话 ID（ADK 工具线程兜底用） */
    private static final InheritableThreadLocal<String> CURRENT_TERMINAL_SESSION = new InheritableThreadLocal<>();

    @Resource
    private ISshTerminalService sshTerminalService;

    /**
     * 初始化绑定（RootNode）
     *
     * @return 最终生效的终端会话 ID，可能为 null（没有终端也允许开轮）
     */
    public String bindInitial(String sessionId, String requestedTerminalSessionId) {
        String effective = StringUtils.isNotEmpty(requestedTerminalSessionId)
                ? requestedTerminalSessionId
                : SESSION_TERMINAL_MAPPING.get(sessionId);
        if (StringUtils.isEmpty(effective)) {
            return null;
        }
        CURRENT_TERMINAL_SESSION.set(effective);
        SESSION_TERMINAL_MAPPING.put(sessionId, effective);
        // ADK 工具侧绑定：必须落在真正执行链路（调用 runner）的线程上，否则工具取不到终端会话
        SshExecuteAdkTool.setCurrentTerminalSession(effective);
        return effective;
    }

    /**
     * 步进重绑定（AICallNode 每步）：校验存活，失效即解绑，缺省回退缓存。
     *
     * <p>失效时按「没有终端」处理，模型会提示用户重连；用户重连后新一轮会带上新 id。
     *
     * @return 最终可用的终端会话 ID，可能为 null
     */
    public String rebindAlive(DefaultReActFactory.DynamicContext dynamicContext) {
        String sessionId = dynamicContext.getSessionId();
        String terminalSessionId = dynamicContext.getTerminalSessionId();

        if (StringUtils.isNotBlank(terminalSessionId) && !isAlive(terminalSessionId)) {
            log.info("[terminal] 终端会话已失效，解绑 sessionId={} terminalSessionId={}",
                    sessionId, terminalSessionId);
            dropBinding(sessionId);
            dynamicContext.setTerminalSessionId(null);
            terminalSessionId = null;
        } else if (StringUtils.isNotEmpty(terminalSessionId)) {
            bindAll(sessionId, terminalSessionId);
            return terminalSessionId;
        } else {
            // 缓存的终端 id
            terminalSessionId = SESSION_TERMINAL_MAPPING.get(sessionId);
            if (terminalSessionId != null && !isAlive(terminalSessionId)) {
                log.info("[terminal] 终端会话已失效，解绑 sessionId={} terminalSessionId={}",
                        sessionId, terminalSessionId);
                dropBinding(sessionId);
                terminalSessionId = null;
            }
            if (terminalSessionId != null) {
                bindAll(sessionId, terminalSessionId);
                // 回填到上下文：TerminalStateProvider 依赖它采集 OS / 用户 / 目录
                dynamicContext.setTerminalSessionId(terminalSessionId);
            }
            return terminalSessionId;
        }
        return terminalSessionId;
    }

    /** 会话收尾（UserFeedbackNode）：三处绑定一起解掉 */
    public void releaseSession(String sessionId) {
        SESSION_TERMINAL_MAPPING.remove(sessionId);
        CURRENT_TERMINAL_SESSION.remove();
        SshExecuteAdkTool.clearCurrentTerminalSession();
    }

    /**
     * 终端会话是否还活着。
     *
     * <p>领域服务会同时校验域缓存与基础设施通道，回收/断连后都会返回 false。
     * 异常按「不可用」处理：宁可少一次工具调用，也不要让模型在死会话上反复重试。
     */
    public boolean isAlive(String terminalSessionId) {
        if (StringUtils.isBlank(terminalSessionId)) {
            return false;
        }
        try {
            return sshTerminalService.sessionExists(terminalSessionId);
        } catch (Exception e) {
            log.warn("[terminal] 校验终端会话失败，按不可用处理 terminalSessionId={} error={}",
                    terminalSessionId, e.getMessage());
            return false;
        }
    }

    /** 三处绑定一起写（ReAct 映射 + 双方 ThreadLocal + ADK 会话表） */
    private void bindAll(String sessionId, String terminalSessionId) {
        CURRENT_TERMINAL_SESSION.set(terminalSessionId);
        SESSION_TERMINAL_MAPPING.put(sessionId, terminalSessionId);
        SshExecuteAdkTool.bindSession(sessionId, terminalSessionId);
        SshExecuteAdkTool.setCurrentTerminalSession(terminalSessionId);
    }

    /** 解绑但不做清理线程的副作用最小化：线程 + ADK 会话表 + ReAct 映射 */
    private void dropBinding(String sessionId) {
        CURRENT_TERMINAL_SESSION.remove();
        SshExecuteAdkTool.unbindSession(sessionId);
        SESSION_TERMINAL_MAPPING.remove(sessionId);
    }
}

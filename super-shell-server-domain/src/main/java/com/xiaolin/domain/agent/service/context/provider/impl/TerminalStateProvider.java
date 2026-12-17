package com.xiaolin.domain.agent.service.context.provider.impl;

import com.xiaolin.domain.agent.service.context.provider.ContextProvider;
import com.xiaolin.domain.agent.service.ITurnControlService;
import com.xiaolin.domain.shell.service.ISshTerminalService;
import org.springframework.stereotype.Component;

import jakarta.annotation.Resource;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 终端状态上下文提供者（order=10，最先执行）
 * <p>
 * 功能：通过 SSH 终端实时采集远程服务器的环境信息（OS/用户/工作目录），
 * 让模型"知道自己在哪台机器上操作"。该逻辑从 PromptService 下沉至此。
 * <p>
 * 运行过程：
 * <pre>
 *   provide(sessionId, userId, terminalSessionId, history)
 *        |
 *        | terminalSessionId 为空 ? --> 返回空 Map（无终端则不采集）
 *        v
 *   safeExec(terminalSessionId, cmd)  逐条执行采集命令
 *        |
 *        +-- "uname -srm"  --> osInfo          （操作系统/架构）
 *        +-- "whoami"      --> currentUser     （当前登录用户）
 *        +-- "pwd"         --> currentDirectory（当前工作目录）
 *        |
 *        v
 *   Map{osInfo, currentUser, currentDirectory}
 *        |
 *        v
 *   ChatContextService 合并 --> PromptContextVO --> 消息前缀 [系统环境]
 * </pre>
 * 容错设计：每条命令独立 try-catch（safeExec），单条失败仅该字段留空，
 * 环境采集是"锦上添花"，绝不阻断主流程。
 *
 * @author xiaolin
 */
@Component
public class TerminalStateProvider implements ContextProvider {

    @Resource
    private ISshTerminalService sshTerminalService;

    /** 轮次控制服务：用户点「停止」后连环境采集命令也不该再往服务器上发 */
    @Resource
    private ITurnControlService turnControlService;

    @Override
    public String getName() {
        return "terminal-state";
    }

    @Override
    public int getOrder() {
        return 10;
    }

    @Override
    public boolean enabled() {
        return true;
    }

    /**
     * 提供终端环境信息上下文。
     * <p>
     * 实时采集远程服务器的 OS 信息、当前用户、工作目录。
     * <p>
     * 案例：
     * <pre>
     *   terminalSessionId = "ssh-session-001"
     *
     *   执行命令：
     *   - uname -srm → "Linux 5.15.0-91-generic x86_64"
     *   - whoami → "root"
     *   - pwd → "/var/log/nginx"
     *
     *   返回：
     *   {
     *     osInfo="Linux 5.15.0-91-generic x86_64",
     *     currentUser="root",
     *     currentDirectory="/var/log/nginx"
     *   }
     * </pre>
     * <p>
     * 容错：单条命令失败仅该字段留空，不影响其他字段。
     */
    @Override
    public Map<String, Object> provide(String sessionId, String userId, String terminalSessionId, List<Map<String, Object>> messageHistory) {
        Map<String, Object> result = new HashMap<>();

        if (terminalSessionId == null || terminalSessionId.isEmpty()) {
            return result;
        }
        // 用户已经点了「停止」：连环境采集都不该再往服务器上发命令
        if (turnControlService.isCancelled(sessionId)) {
            return result;
        }

        String osInfo = safeExec(sessionId, terminalSessionId, "uname -srm");
        String user = safeExec(sessionId, terminalSessionId, "whoami");
        String pwd = safeExec(sessionId, terminalSessionId, "pwd");

        result.put("osInfo", osInfo);
        result.put("currentUser", user);
        result.put("currentDirectory", pwd);
        return result;
    }

    private String safeExec(String sessionId, String terminalSessionId, String cmd) {
        try {
            /*
             * 采集命令也要能被打断：取消时一条 `pwd`/`whoami` 也属于「还在服务器上跑命令」。
             * 传 abort 后最多 100ms 就返回，且不会把结果写进上下文。
             */
            String res = sshTerminalService.executeCommand(
                    terminalSessionId, cmd, () -> turnControlService.isCancelled(sessionId));
            return res != null ? res.trim() : "";
        } catch (Exception e) {
            return "";
        }
    }
}

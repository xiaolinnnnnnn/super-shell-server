package com.xiaolin.domain.agent.service.armory.matter.tools.ssh;

import com.xiaolin.domain.agent.service.ITurnControlService;
import com.xiaolin.domain.shell.service.ISshTerminalService;
import com.google.adk.tools.Annotations.Schema;
import com.google.adk.tools.ToolContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * SSH 命令执行 ADK 工具
 * 为智能体提供在 SSH 终端执行命令的能力
 * 
 * 使用 ADK 的 @Schema 注解定义参数，支持 FunctionTool.create()
 *
 * @author xiaolin
 */
@Slf4j
@Service
public class SshExecuteAdkTool {

    @Resource
    private ISshTerminalService sshTerminalService;

    /** 轮次控制服务：用户点「停止」后命令不再执行、等待循环立刻返回 */
    @Resource
    private ITurnControlService turnControlService;

    /**
     * 当前线程绑定的终端会话 ID。
     *
     * <p>使用 InheritableThreadLocal：智能体执行链路常由独立线程承载（如 ReAct 的 react-stream-xxx），
     * 父线程设置的终端会话需要能被其派生的子线程继承，否则工具执行时取不到会话。
     */
    private static final InheritableThreadLocal<String> currentTerminalSession = new InheritableThreadLocal<>();

    /**
     * ADK 会话 ID → 终端会话 ID。
     *
     * <p>工具实际执行在 ADK 的响应式线程（如 openai-stream-handler-thread-N）上，
     * 这是共享线程池，ThreadLocal 拿不到 ReAct 线程里设置的值；
     * 这里按 ADK 的 sessionId 兜底查一次，保证「前端连了终端，Agent 就真的能执行命令」。
     */
    private static final Map<String, String> SESSION_TERMINAL = new java.util.concurrent.ConcurrentHashMap<>();

    /** 绑定 ADK 会话与终端会话 */
    public static void bindSession(String sessionId, String terminalSessionId) {
        if (sessionId != null && terminalSessionId != null) {
            SESSION_TERMINAL.put(sessionId, terminalSessionId);
        }
    }

    /** 解绑（会话结束 / 终端关闭） */
    public static void unbindSession(String sessionId) {
        if (sessionId != null) {
            SESSION_TERMINAL.remove(sessionId);
        }
    }

    /**
     * 解析当前上下文绑定的终端会话：线程绑定优先，其次按 ADK 会话查表。
     *
     * @return 终端会话 id，解析不到返回 null
     */
    public static String resolveTerminalSessionId(ToolContext toolContext) {
        String bound = currentTerminalSession.get();
        if (bound != null && !bound.isEmpty()) {
            return bound;
        }
        return toolContext == null ? null : SESSION_TERMINAL.get(toolContext.sessionId());
    }

    /**
     * 当前是否真的能执行命令（线程绑定或会话绑定任一命中即可）。
     *
     * <p>派发型工具（子 Agent 派发 / 批量派发 / 计划派发）在真正跑子 Agent 之前用它兜底：
     * 没有终端时直接返回“无法执行”，避免子 Agent 拿着注定失败的工具无限重试。
     */
    public static boolean hasTerminalSession(ToolContext toolContext) {
        return resolveTerminalSessionId(toolContext) != null;
    }

    // 危险命令模式（需要用户确认），这些命令，也可以设计成配置来使用
    private static final Pattern DANGEROUS_PATTERN = Pattern.compile(
            "\\b(rm\\s+-rf\\s+/|dd\\s+if=|mkfs\\.|:\\(\\)\\s*\\{|>\\s*/dev/sd|chmod\\s+-R\\s+777\\s+/)\\b",
            Pattern.CASE_INSENSITIVE
    );

    /**
     * 设置当前线程的终端会话 ID（兼容旧接口）
     */
    public static void setCurrentTerminalSession(String terminalSessionId) {
        currentTerminalSession.set(terminalSessionId);
        log.info("[ThreadLocal] 设置终端会话: thread={}, terminalSession={}",
                Thread.currentThread().getName(), terminalSessionId);
    }

    /**
     * 清除当前线程的终端会话 ID
     */
    public static void clearCurrentTerminalSession() {
        currentTerminalSession.remove();
    }

    /**
     * 在 SSH 终端执行命令。
     * <p>
     * 从 ThreadLocal 或会话级变量获取终端会话 ID，执行命令后返回结果。
     * <p>
     * 案例 1：成功执行
     * <pre>
     *   currentTerminalSession = "ssh-session-001"
     *   command = "df -h"
     *
     *   返回：
     *   {
     *     "command": "df -h",
     *     "output": "Filesystem      Size  Used Avail Use% Mounted on\n/dev/sda1        50G   20G   30G  40% /",
     *     "success": true
     *   }
     * </pre>
     * <p>
     * 案例 2：命令不存在
     * <pre>
     *   command = "nonexistent-command"
     *
     *   返回：
     *   {
     *     "command": "nonexistent-command",
     *     "output": "command not found: nonexistent-command",
     *     "success": false,
     *     "suggestion": "命令不存在。可能原因：命令拼写错误..."
     *   }
     * </pre>
     * <p>
     * 案例 3：危险命令被拦截
     * <pre>
     *   command = "rm -rf /"
     *
     *   返回：
     *   {
     *     "command": "rm -rf /",
     *     "output": "⚠️ 危险命令被拦截: rm -rf /\n该命令可能导致系统损坏或数据丢失。",
     *     "success": false
     *   }
     * </pre>
     */
    public Map<String, Object> executeCommand(
            @Schema(name = "command", description = "要执行的 Shell 命令，如: ls -la, apt install docker.io, docker --version")
            String command,
            ToolContext toolContext) {

        // 优先 ThreadLocal（ReAct 线程内直接调用时可用）
        String terminalSessionId = currentTerminalSession.get();
        // 兜底：按 ADK 会话查绑定表（工具跑在响应式线程池，ThreadLocal 不保证能继承）
        if ((terminalSessionId == null || terminalSessionId.isEmpty()) && toolContext != null) {
            terminalSessionId = SESSION_TERMINAL.get(toolContext.sessionId());
        }

        log.info("[executeCommand] thread={}, terminalSessionId={}, command={}",
                Thread.currentThread().getName(), terminalSessionId, command);

        /*
         * 用户已点「停止」：不再执行任何命令。
         * 这一层必须在写入终端之前判断，否则取消后模型新发起的工具调用还会在服务器上留下动作。
         */
        String adkSessionId = toolContext == null ? null : toolContext.sessionId();
        if (turnControlService.isCancelled(adkSessionId)) {
            log.info("[executeCommand] 本轮已取消，跳过命令执行 sessionId={} command={}", adkSessionId, command);
            return cancelledResult(command);
        }
        
        if (terminalSessionId == null || terminalSessionId.isEmpty()) {
            log.warn("[executeCommand] 终端会话ID为空，无法执行命令");
            return Map.of(
                    "success", false,
                    "fatal", true,
                    // 明确「不要再试」：否则模型会不断换命令重试，整轮对话被拖死
                    "output", "【无法执行】当前没有已连接的 SSH 终端会话，任何命令都不会被执行。"
                            + "请立即停止调用 executeCommand 及其他执行类工具，直接回复用户："
                            + "需要先在客户端左侧选中服务器并打开终端，然后再发起任务。",
                    "command", command
            );
        }

        // 检查会话是否存在
        if (!sshTerminalService.sessionExists(terminalSessionId)) {
            /*
             * 终端已经没了（闲置回收 / 用户关闭 / SSH 掉线）：
             * 顺手把绑定清掉，否则这一会话后续每次工具调用都会拿着同一个死 id 反复失败，
             * 用户感知就是「AI 也断了」。清掉后前端重连带新 id 进来就能自动接管。
             */
            log.warn("[executeCommand] 终端会话不存在，清理绑定: terminalSessionId={} adkSession={}",
                    terminalSessionId, adkSessionId);
            unbindSession(adkSessionId);
            clearCurrentTerminalSession();
            return Map.of(
                    "success", false,
                    "fatal", true,
                    "terminalDisconnected", true,
                    "output", "【无法执行】SSH 终端连接已断开（会话 " + terminalSessionId
                            + " 已关闭或被回收）。请立即停止重试，并告知用户：终端已断开，"
                            + "在客户端重新连接终端后即可继续。",
                    "command", command
            );
        }

        // 危险命令检测
        if (DANGEROUS_PATTERN.matcher(command).find()) {
            return Map.of(
                    "success", false,
                    "output", "⚠️ 危险命令被拦截: " + command + "\n该命令可能导致系统损坏或数据丢失。如确需执行，请手动在终端操作。",
                    "command", command
            );
        }

        try {
            log.info("SSH 执行命令: session={}, command={}", terminalSessionId, command);
            
            /*
             * 执行命令：把「本轮是否已取消」传进等待循环，
             * 用户点停止后最多 100ms 就会放弃等待，不再卡满 30 秒。
             */
            String output = sshTerminalService.executeCommand(
                    terminalSessionId, command,
                    () -> turnControlService.isCancelled(adkSessionId));
            if (turnControlService.isCancelled(adkSessionId)) {
                log.info("[executeCommand] 命令执行中被取消 sessionId={}", adkSessionId);
                Map<String, Object> cancelled = cancelledResult(command);
                cancelled.put("output", output);
                return cancelled;
            }
            
            log.info("SSH 命令执行完成: outputLength={}, output={}", 
                    output.length(), output.length() > 300 ? output.substring(0, 300) + "..." : output);
            
            // 分析输出，判断是否成功
            boolean success = isExecutionSuccessful(output);
            
            Map<String, Object> result = new java.util.HashMap<>();
            result.put("command", command);
            result.put("output", output);
            result.put("success", success);
            
            if (!success) {
                result.put("suggestion", analyzeError(output));
            }
            
            return result;
            
        } catch (Exception e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            /*
             * 会话在「检查通过」和「真正执行」之间被回收/断开（闲置回收与命令撞车时很常见）。
             * 这种情况和「连接已断开」是一回事，必须解绑并让模型停止重试。
             */
            if (message.contains("不存在") || message.contains("已关闭") || message.contains("不可用")) {
                log.warn("[executeCommand] 执行过程中发现终端已断开，清理绑定 session={} error={}",
                        terminalSessionId, message);
                unbindSession(adkSessionId);
                clearCurrentTerminalSession();
                return Map.of(
                        "success", false,
                        "fatal", true,
                        "terminalDisconnected", true,
                        "output", "【无法执行】SSH 终端连接已断开。请立即停止重试，并告知用户重新连接终端。",
                        "command", command
                );
            }
            log.error("SSH 命令执行异常: session={}, command={}", terminalSessionId, command, e);
            return Map.of(
                    "success", false,
                    "output", "命令执行异常: " + message,
                    "command", command
            );
        }
    }

    /**
     * 取消态的统一返回。
     *
     * <p>带上 {@code cancelled=true}：模型据此知道「不是失败，是被用户中止」，
     * 不要重试、不要在回答里编造结果。
     */
    private Map<String, Object> cancelledResult(String command) {
        Map<String, Object> result = new java.util.HashMap<>();
        result.put("command", command);
        result.put("success", false);
        result.put("cancelled", true);
        result.put("fatal", true);
        result.put("output", "【已取消】用户中止了本轮任务，该命令没有继续执行。"
                + "请不要重试任何命令，直接用一句话说明任务已被中止即可。");
        return result;
    }

    public static String currentValue() {
        return currentTerminalSession.get();
    }

    /**
     * 判断命令执行是否成功
     */
    private boolean isExecutionSuccessful(String output) {
        if (output == null || output.isEmpty()) {
            return true;
        }
        
        String lowerOutput = output.toLowerCase();
        String[] errorIndicators = {
                "command not found", "no such file or directory", "permission denied",
                "operation not permitted", "cannot find", "error:", "failed",
                "fatal:", "unable to", "connection refused", "network is unreachable"
        };
        
        for (String indicator : errorIndicators) {
            if (lowerOutput.contains(indicator)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 分析错误并提供解决建议
     */
    private String analyzeError(String output) {
        if (output == null) return null;
        
        String lowerOutput = output.toLowerCase();
        
        if (lowerOutput.contains("command not found")) {
            return "命令不存在。可能原因：命令拼写错误、软件未安装、或命令不在 PATH 中。建议检查命令名称或安装对应软件包。";
        }
        if (lowerOutput.contains("permission denied")) {
            return "权限不足。建议使用 sudo 提升权限，或检查文件/目录权限。";
        }
        if (lowerOutput.contains("no such file or directory")) {
            return "文件或目录不存在。建议检查路径是否正确，或使用绝对路径。";
        }
        if (lowerOutput.contains("connection refused") || lowerOutput.contains("network is unreachable")) {
            return "网络连接问题。建议检查网络连接、确认目标服务是否运行、检查防火墙设置。";
        }
        return "执行失败，请检查命令和输出信息。";
    }

}

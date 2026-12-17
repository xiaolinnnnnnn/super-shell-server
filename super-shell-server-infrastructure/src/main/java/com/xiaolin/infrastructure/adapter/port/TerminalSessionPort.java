package com.xiaolin.infrastructure.adapter.port;

import com.xiaolin.domain.shell.model.valobj.TerminalReadResultVO;
import com.xiaolin.domain.shell.model.valobj.TerminalSessionVO;

import com.xiaolin.domain.shell.adapter.port.ITerminalSessionPort;
import com.jcraft.jsch.ChannelShell;
import com.jcraft.jsch.Session;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * 终端会话管理器
 * 基础设施层实现，管理 Shell 通道的创建、读写、关闭
 *
 * @author xiaolin
 */
@Slf4j
@Component
public class TerminalSessionPort implements ITerminalSessionPort {

    /** Shell prompt 检测用的常见标记 */
    private static final String[] PROMPT_MARKERS = {"$ ", "# ", "% "};

    @Resource
    private SshSessionPort sshSessionService;

    /** sessionId -> Shell 通道 */
    private final Map<String, ChannelShell> channels = new ConcurrentHashMap<>();

    /** sessionId -> 输出流 */
    private final Map<String, OutputStream> outputStreams = new ConcurrentHashMap<>();

    /** sessionId -> 输入流 */
    private final Map<String, InputStream> inputStreams = new ConcurrentHashMap<>();

    /** sessionId -> 未读输出缓冲区（前端轮询消费） */
    private final Map<String, StringBuilder> outputBuffers = new ConcurrentHashMap<>();

    /** sessionId -> AI命令执行的独立缓冲区（不受前端轮询影响） */
    private final Map<String, StringBuilder> aiCommandBuffers = new ConcurrentHashMap<>();

    /** sessionId -> 是否正在执行AI命令（为true时reader写入aiCommandBuffers，否则写入outputBuffers） */
    private final Map<String, Boolean> aiCommandMode = new ConcurrentHashMap<>();

    /** sessionId -> 读取线程是否存活 */
    private final Map<String, Boolean> readerAlive = new ConcurrentHashMap<>();

    /** connectionId -> 当前活跃的 sessionId（一个连接只允许一个终端会话） */
    private final Map<String, String> activeConnectionSession = new ConcurrentHashMap<>();

    /** sessionId -> 所属 connectionId（断开连接 / 删除连接时按它批量回收） */
    private final Map<String, String> sessionConnection = new ConcurrentHashMap<>();

    /** sessionId -> 输出缓冲区起始的绝对偏移（缓冲区裁剪时同步递增，游标才不会错位） */
    private final Map<String, Long> bufferBaseOffset = new ConcurrentHashMap<>();

    /** sessionId -> 后端「已消费」游标（仅给不带 cursor 的旧读取接口用） */
    private final Map<String, Long> sessionCursor = new ConcurrentHashMap<>();

    /** sessionId -> 最后一次读写时间（毫秒），用于闲置回收 */
    private final Map<String, Long> lastAccess = new ConcurrentHashMap<>();

    /**
     * sessionId -> 最后一次「前端轮询」时间（毫秒）。
     *
     * <p>为什么和 {@link #lastAccess} 分开：lastAccess 只代表「后端动过这个会话」（AI 执行命令也算），
     * 而回收要看的是「还有没有人在看这个终端」。标签关掉 / 浏览器睡过去之后，
     * 前端不再轮询，这里就会停更；只有 AI 在跑时 lastPollAt 不动，但那时 aiCommandMode 会兜住。
     */
    private final Map<String, Long> lastPollAt = new ConcurrentHashMap<>();

    /** 缓冲区上限：单个终端保留 256K 字符，超过后丢弃最旧的 1/4 */
    private static final int MAX_BUFFER_CHARS = 256 * 1024;
    private static final int TRIM_KEEP_CHARS = 192 * 1024;

    /**
     * 无人观看多久后回收终端会话（秒）。
     *
     * <p>默认 30 分钟；传 0 或负数表示不回收（本地调试 / 需要常驻时用）。
     * 用配置而不是常量，是为了能用短超时跑自动化测试。
     */
    @Value("${super-shell.terminal.idle-timeout-seconds:1800}")
    private long idleTimeoutSeconds = 1800;

    /** 回收线程扫描间隔（秒）：默认 60，测试时可调小 */
    @Value("${super-shell.terminal.idle-scan-seconds:60}")
    private long idleScanSeconds = 60;

    private ScheduledExecutorService idleReaper;

    @Override
    public String openTerminal(String connectionId, int cols, int rows) {
        // 同一 connectionId 只允许一个终端会话，先关闭旧的
        String oldSessionId = activeConnectionSession.get(connectionId);
        if (oldSessionId != null) {
            log.info("关闭旧终端会话以避免重复 connectionId={} oldSessionId={}", connectionId, oldSessionId);
            cleanup(oldSessionId);
        }

        String sessionId = UUID.randomUUID().toString().replace("-", "");

        try {
            Session session = sshSessionService.getSession(connectionId);
            if (session == null || !session.isConnected()) {
                throw new IllegalStateException("SSH会话不可用 connectionId=" + connectionId);
            }

            ChannelShell channel = (ChannelShell) session.openChannel("shell");
            channel.setPty(true);
            channel.setPtySize(cols, rows, 480, 640);

            InputStream in = channel.getInputStream();
            OutputStream out = channel.getOutputStream();

            channel.connect(5000);

            channels.put(sessionId, channel);
            inputStreams.put(sessionId, in);
            outputStreams.put(sessionId, out);
            outputBuffers.put(sessionId, new StringBuilder());
            bufferBaseOffset.put(sessionId, 0L);
            sessionCursor.put(sessionId, 0L);
            lastAccess.put(sessionId, System.currentTimeMillis());
            lastPollAt.put(sessionId, System.currentTimeMillis());
            sessionConnection.put(sessionId, connectionId);
            activeConnectionSession.put(connectionId, sessionId);

            // 启动输出读取线程，持续读取 shell 输出到缓冲区
            startOutputReader(sessionId, in);

            // 等待 Shell 首次输出到达 + 额外等待让 MOTD 完整积累
            // 然后消费缓冲区，作为 initialOutput 返回给前端
            // 这样前端不再依赖轮询获取初始输出，彻底解决"有时显示有时不显示"的问题
            StringBuilder buffer = outputBuffers.get(sessionId);
            long waitDeadline = System.currentTimeMillis() + 3000; // 最多等 3s 等首数据
            try {
                // 阶段1：等首数据到达
                while (System.currentTimeMillis() < waitDeadline) {
                    synchronized (buffer) {
                        if (!buffer.isEmpty()) {
                            break;
                        }
                    }
                    Thread.sleep(30);
                }
                // 阶段2：额外等 200ms 让 MOTD/prompt 完整到达
                Thread.sleep(200);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }

            log.info("终端会话打开成功 sessionId={} connectionId={}", sessionId, connectionId);
            return sessionId;

        } catch (Exception e) {
            log.error("打开终端会话失败 connectionId={}", connectionId, e);
            cleanup(sessionId);
            throw new RuntimeException("打开终端失败: " + e.getMessage(), e);
        }
    }

    /** 输入重试次数 */
    private static final int WRITE_MAX_RETRIES = 2;

    /** Write with retry on I/O failure */
    @Override
    public void write(String sessionId, String command) {
        lastAccess.put(sessionId, System.currentTimeMillis());
        OutputStream out = outputStreams.get(sessionId);
        if (out == null) {
            throw new IllegalArgumentException("终端会话不存在或已关闭 sessionId=" + sessionId);
        }

        IOException lastError = null;
        for (int attempt = 1; attempt <= WRITE_MAX_RETRIES; attempt++) {
            try {
                out.write(command.getBytes(StandardCharsets.UTF_8));
                out.flush();
                return; // 成功
            } catch (IOException e) {
                lastError = e;
                log.warn("写入终端失败 (attempt={}/{}) sessionId={} reason={}",
                        attempt, WRITE_MAX_RETRIES, sessionId, e.getMessage());
                // 最后一次重试后抛出异常
                if (attempt == WRITE_MAX_RETRIES) {
                    break;
                }
                // 短暂等待后重试
                try {
                    Thread.sleep(50);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        log.error("写入终端失败 (已重试 {} 次) sessionId={}", WRITE_MAX_RETRIES, sessionId, lastError);
        throw new RuntimeException("写入终端失败: " + lastError.getMessage(), lastError);
    }

    @Override
    public String read(String sessionId) {
        // 旧接口：按后端维护的「已消费游标」读取并推进，保持「读一次就消费」的语义
        long cursor = sessionCursor.getOrDefault(sessionId, 0L);
        TerminalReadResultVO result = readWithCursor(sessionId, cursor);
        sessionCursor.put(sessionId, result.getCursor());
        return result.getOutput();
    }

    /**
     * 按游标增量读取：不消费、不改共享状态，多个读者互不影响。
     *
     * <p>游标是「绝对偏移」：缓冲区裁剪时 {@code bufferBaseOffset} 同步前移，
     * 因此客户端拿着旧游标回来也不会读到错位内容（最差情况是提示最早一段已被回收）。
     */
    @Override
    public TerminalReadResultVO readWithCursor(String sessionId, long cursor) {
        long now = System.currentTimeMillis();
        StringBuilder buffer = outputBuffers.get(sessionId);
        if (buffer == null) {
            /*
             * 会话已经不存在（闲置回收 / 用户关闭 / SSH 掉线后清理）。
             * 这里不再抛异常：前端需要一条明确的「连接已断开」提示，
             * 而不是靠错误文案里有没有「不存在」来猜。
             */
            return TerminalReadResultVO.builder()
                    .output("")
                    .cursor(cursor)
                    .state(TerminalReadResultVO.STATE_CLOSED)
                    .reason("连接已断开：终端会话已关闭或长时间无人操作被回收")
                    .build();
        }
        lastAccess.put(sessionId, now);
        // 只有「前端在轮询」才算有人看这个终端——闲置回收据此判定
        lastPollAt.put(sessionId, now);

        Boolean alive = readerAlive.get(sessionId);
        if (alive != null && !alive) {
            ChannelShell channel = channels.get(sessionId);
            if (channel == null || !channel.isConnected()) {
                return TerminalReadResultVO.builder()
                        .output("\u001b[31m\r\n[连接已断开]\u001b[0m\r\n")
                        .cursor(cursor)
                        .state(TerminalReadResultVO.STATE_CLOSED)
                        .reason("连接已断开：SSH 通道已关闭，请重新连接")
                        .build();
            }
            InputStream in = inputStreams.get(sessionId);
            if (in != null) {
                log.info("尝试重启终端读取线程 sessionId={}", sessionId);
                startOutputReader(sessionId, in);
            }
        }

        synchronized (buffer) {
            long base = bufferBaseOffset.getOrDefault(sessionId, 0L);
            long nextCursor = base + buffer.length();
            if (cursor >= nextCursor) {
                return TerminalReadResultVO.builder()
                        .output("").cursor(nextCursor).state(TerminalReadResultVO.STATE_ALIVE).build();
            }
            long from = Math.max(cursor, base);
            String output = buffer.substring((int) (from - base));
            return TerminalReadResultVO.builder()
                    .output(output).cursor(nextCursor).state(TerminalReadResultVO.STATE_ALIVE).build();
        }
    }

    /**
     * 执行命令并等待输出完成（用于 AI 工具调用）
     * <p>
     * 使用独立缓冲区，不受前端轮询影响。
     * 核心逻辑：
     * 1. 切换到AI命令模式，reader线程将输出写入独立缓冲区
     * 2. 先 drain 独立缓冲区残余数据
     * 3. 写入命令 + \n
     * 4. 用 wait/notifyAll 等待输出稳定（检测到 prompt 或超时）
     * 5. 切换回正常模式，返回清理后的输出
     */
    @Override
    public String executeCommandAndWait(String sessionId, String command, long timeoutMs) {
        return executeCommandAndWait(sessionId, command, timeoutMs, null);
    }

    /**
     * 执行命令并等待输出稳定。
     *
     * <p>{@code abort} 非空时每 100ms 检查一次：一旦返回 true（用户点了「停止」），
     * 立刻停止等待并把控制权交回调用方——否则一条 `apt install` 会把整轮对话按住 30 秒，
     * 用户看到的却是「已停止」，实际命令还在跑。
     */
    @Override
    public String executeCommandAndWait(String sessionId, String command, long timeoutMs,
                                        BooleanSupplier abort) {
        StringBuilder frontBuffer = outputBuffers.get(sessionId);
        if (frontBuffer == null) {
            throw new IllegalArgumentException("终端会话不存在或已关闭 sessionId=" + sessionId);
        }

        // 创建或获取AI命令独立缓冲区
        lastAccess.put(sessionId, System.currentTimeMillis());
        StringBuilder aiBuffer = aiCommandBuffers.computeIfAbsent(sessionId, k -> new StringBuilder());

        // 1. 切换到AI命令模式
        aiCommandMode.put(sessionId, true);
        synchronized (aiBuffer) {
            aiBuffer.setLength(0); // drain 残余数据
        }
        // 也 drain 前端缓冲区，避免混淆
        synchronized (frontBuffer) {
            /*
             * 清空时要同步推进游标基准：否则绝对偏移会「倒退」，
             * 前端带着旧游标回来会一直读到空串（看起来像「命令没有输出」）。
             */
            long dropped = frontBuffer.length();
            frontBuffer.setLength(0);
            if (dropped > 0) {
                bufferBaseOffset.merge(sessionId, dropped, Long::sum);
            }
        }

        try {
            // 2. 写入命令 + 换行符
            String fullCommand = command.endsWith("\n") ? command : command + "\n";
            try {
                OutputStream out = outputStreams.get(sessionId);
                if (out == null) {
                    throw new IllegalStateException("终端输出流不可用 sessionId=" + sessionId);
                }
                out.write(fullCommand.getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (IOException e) {
                throw new RuntimeException("写入终端失败: " + e.getMessage(), e);
            }
            log.info("[executeCommandAndWait] 命令已写入 sessionId={} command={}", sessionId, command);

            // 3. 等待输出稳定（使用 wait/notifyAll 机制）
            long deadline = System.currentTimeMillis() + timeoutMs;
            int stableCount = 0;
            int lastLength = 0;
            final int STABLE_THRESHOLD = 3; // 连续 3 次长度不变认为输出完成
            final long POLL_INTERVAL = 100; // 轮询间隔 ms

            boolean aborted = false;
            boolean interruptedByCancel = false;
            while (System.currentTimeMillis() < deadline) {
                // 用户取消：立刻放弃等待，命令输出的剩余部分丢弃
                if (abort != null && abort.getAsBoolean()) {
                    aborted = true;
                    log.info("[executeCommandAndWait] aborted-by-user sessionId={} (已被用户取消，停止等待)", sessionId);
                    break;
                }
                synchronized (aiBuffer) {
                    // 等待数据到达或超时
                    long waitMs = Math.min(POLL_INTERVAL, deadline - System.currentTimeMillis());
                    if (waitMs > 0 && aiBuffer.length() == lastLength) {
                        try {
                            aiBuffer.wait(waitMs);
                        } catch (InterruptedException e) {
                            /*
                             * 取消时本轮线程会被 interrupt：这是「立刻停下」的正常唤醒路径。
                             * 以前这里直接 break 且不置 aborted，结果既没打 aborted-by-user，
                             * 返回值也不带「已取消」，模型会把半截输出当成执行结果继续推理。
                             */
                            interruptedByCancel = true;
                            Thread.interrupted();
                            break;
                        }
                    }

                    /*
                     * 注意：缓冲区要到第 4 步才 drain，这里只能按「长度是否变化」判断是否还有新输出。
                     * 之前用 `length() > 0` 判断，一旦有任何输出就永远重置计数，
                     * 每条命令都会卡满超时（实测 30s/条，采集终端环境要 90s）。
                     */
                    if (aiBuffer.length() != lastLength) {
                        lastLength = aiBuffer.length();
                        stableCount = 0; // 有新数据，重置稳定计数
                    } else {
                        stableCount++;
                    }
                }

                // 检查是否输出稳定
                if (stableCount >= STABLE_THRESHOLD) {
                    String output;
                    synchronized (aiBuffer) {
                        output = aiBuffer.toString();
                    }
                    if (output.length() > 0 && containsPrompt(output)) {
                        log.info("[executeCommandAndWait] 输出稳定(检测到prompt) sessionId={} outputLength={}",
                                sessionId, output.length());
                        break;
                    }
                    // 没有 prompt 但稳定了很久，也认为完成
                    if (stableCount >= STABLE_THRESHOLD * 3) {
                        log.info("[executeCommandAndWait] 输出稳定(无prompt超时) sessionId={}", sessionId);
                        break;
                    }
                }
            }

            // 4. 收集最终结果
            String result;
            synchronized (aiBuffer) {
                result = aiBuffer.toString();
                aiBuffer.setLength(0);
            }

            // 5. 清理输出
            result = cleanCommandOutput(result, command);

            /*
             * interrupt 只可能来自「用户取消」（业务代码不会打断自己的等待），
             * 所以这里也按中止处理；abort 供应商若已被新一轮清掉标记，仍能正确收手。
             */
            if (interruptedByCancel && !aborted) {
                aborted = true;
                log.info("[executeCommandAndWait] aborted-by-user sessionId={} (线程被取消唤醒，停止等待)", sessionId);
            }

            if (aborted) {
                /*
                 * 只放弃「等输出」是不够的：`sleep 40` / `apt install` 还在远端跑，
                 * 用户点了停止却能看到 CPU 继续被占。这里补一个 ETX（Ctrl-C）
                 * 让远端 shell 真正中断前台命令，符合「停止」的直觉。
                 */
                sendInterrupt(sessionId);
                drainAfterInterrupt(sessionId, aiBuffer);
                // 明确回一句「已取消」，让模型知道这条命令没有跑完，不要把它当成执行结果继续推理
                result = result + "\n[已取消] 用户中止了本轮任务，该命令的输出不完整。";
            }

            log.info("[executeCommandAndWait] 完成 sessionId={} aborted={} resultLength={} resultPreview={}",
                    sessionId, aborted, result.length(),
                    result.length() > 200 ? result.substring(0, 200) + "..." : result);

            return result;

        } finally {
            // 6. 切换回正常模式
            aiCommandMode.put(sessionId, false);
        }
    }

    /**
     * 往终端发一个 ETX（Ctrl-C），让远端 shell 中断当前前台命令。
     *
     * <p>「停止」如果只是前端不再渲染，服务器上 `sleep 40` 还在跑，
     * 用户下次看终端会发现命令其实一直没停。
     */
    private void sendInterrupt(String sessionId) {
        try {
            OutputStream out = outputStreams.get(sessionId);
            if (out == null) {
                return;
            }
            out.write(0x03);
            out.flush();
            log.info("[executeCommandAndWait] 已发送 Ctrl-C 中断远端命令 sessionId={}", sessionId);
        } catch (Exception e) {
            log.warn("[executeCommandAndWait] 发送 Ctrl-C 失败 sessionId={} error={}", sessionId, e.getMessage());
        }
    }

    /**
     * Ctrl-C 之后把 shell 打出来的 `^C` / 新 prompt 丢掉，避免污染下一条命令的输出。
     */
    private void drainAfterInterrupt(String sessionId, StringBuilder aiBuffer) {
        try {
            Thread.sleep(150);
        } catch (InterruptedException ignored) {
            Thread.interrupted();
        }
        synchronized (aiBuffer) {
            aiBuffer.setLength(0);
        }
        // 前端缓冲区也丢掉这段噪声，并把游标基准同步前移
        StringBuilder frontBuffer = outputBuffers.get(sessionId);
        if (frontBuffer != null) {
            synchronized (frontBuffer) {
                long dropped = frontBuffer.length();
                frontBuffer.setLength(0);
                if (dropped > 0) {
                    bufferBaseOffset.merge(sessionId, dropped, Long::sum);
                }
            }
        }
    }

    /**
     * 检查输出是否包含 Shell prompt 标记
     */
    private boolean containsPrompt(String output) {
        if (output == null || output.isEmpty()) return false;
        // 检查最后 50 个字符中是否包含 prompt 标记
        String tail = output.length() > 50 ? output.substring(output.length() - 50) : output;
        for (String marker : PROMPT_MARKERS) {
            if (tail.contains(marker)) return true;
        }
        return false;
    }

    /**
     * 清理命令输出：
     * - 去除第一行命令回显
     * - 去除末尾 prompt 行
     * - 去除 ANSI 控制序列
     */
    private String cleanCommandOutput(String output, String command) {
        if (output == null || output.isEmpty()) return "";

        // 去除 ANSI 转义序列
        String cleaned = output.replaceAll("\u001b\\[[0-9;]*[a-zA-Z]", "");
        // 去除回车符
        cleaned = cleaned.replace("\r", "");

        // 按行分割
        String[] lines = cleaned.split("\n");
        java.util.List<String> resultLines = new java.util.ArrayList<>();

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmedLine = line.trim();

            // 跳过空行
            if (trimmedLine.isEmpty()) continue;

            // 跳过第一行如果是命令回显
            if (resultLines.isEmpty() && isCommandEcho(trimmedLine, command)) {
                continue;
            }

            // 跳过末尾 prompt 行
            if (i == lines.length - 1 && isPromptLine(trimmedLine)) {
                continue;
            }

            resultLines.add(line);
        }

        return String.join("\n", resultLines).trim();
    }

    /**
     * 判断是否为命令回显行
     */
    private boolean isCommandEcho(String line, String command) {
        String cmd = command.trim();
        // 精确匹配或前缀匹配（Shell 有时会加 prompt 前缀）
        if (line.equals(cmd)) return true;
        // 处理带 prompt 前缀的情况，如 "ubuntu@host:~$ cat /etc/os-release"
        if (line.endsWith(cmd)) return true;
        // 命令很短时只做精确匹配，避免误杀
        if (cmd.length() > 10 && line.contains(cmd)) return true;
        return false;
    }

    /**
     * 判断是否为 prompt 行（如 "ubuntu@VM-0-7-ubuntu:~$"）
     */
    private boolean isPromptLine(String line) {
        for (String marker : PROMPT_MARKERS) {
            if (line.endsWith(marker.trim())) return true;
        }
        // 匹配 user@host:dir$ 格式
        if (line.matches(".*@.*:[^$]*\\$\\s*$")) return true;
        if (line.matches(".*@.*:[^#]*#\\s*$")) return true;
        return false;
    }

    @Override
    public void resize(String sessionId, int cols, int rows) {
        ChannelShell channel = channels.get(sessionId);
        if (channel == null || !channel.isConnected()) {
            throw new IllegalArgumentException("终端会话不存在或已关闭 sessionId=" + sessionId);
        }

        try {
            channel.setPtySize(cols, rows, 480, 640);
            log.debug("终端大小已调整 sessionId={} {}x{}", sessionId, cols, rows);
        } catch (Exception e) {
            log.error("调整终端大小失败 sessionId={}", sessionId, e);
            throw new RuntimeException("调整终端大小失败: " + e.getMessage(), e);
        }
    }

    @Override
    public void closeSession(String sessionId) {
        log.info("关闭终端会话 sessionId={}", sessionId);
        cleanup(sessionId);
    }

    @Override
    public boolean sessionExists(String sessionId) {
        ChannelShell channel = channels.get(sessionId);
        return channel != null && channel.isConnected();
    }

    @Override
    public int closeSessionsByConnection(String connectionId) {
        if (connectionId == null || connectionId.isBlank()) {
            return 0;
        }
        List<String> targets = new ArrayList<>();
        sessionConnection.forEach((sessionId, connId) -> {
            if (connectionId.equals(connId)) {
                targets.add(sessionId);
            }
        });
        targets.forEach(this::cleanup);
        activeConnectionSession.remove(connectionId);
        if (!targets.isEmpty()) {
            log.info("按连接关闭终端会话 connectionId={} count={}", connectionId, targets.size());
        }
        return targets.size();
    }

    @Override
    public List<TerminalSessionVO> listSessions() {
        long now = System.currentTimeMillis();
        List<TerminalSessionVO> list = new ArrayList<>();
        channels.forEach((sessionId, channel) -> list.add(TerminalSessionVO.builder()
                .sessionId(sessionId)
                .connectionId(sessionConnection.get(sessionId))
                .idleSeconds((now - lastAccess.getOrDefault(sessionId, now)) / 1000)
                .alive(channel != null && channel.isConnected())
                .build()));
        list.sort(Comparator.comparingLong(TerminalSessionVO::getIdleSeconds).reversed());
        return list;
    }

    /**
     * 启动闲置回收线程。
     *
     * <p>只回收「既没有 AI 命令在跑、又很久没有前端轮询」的会话：
     * 标签被关掉 / 浏览器睡过去 / 前端崩溃都会留下 ChannelShell 与缓冲区，
     * 不回收的话服务端内存和 SSH 通道会一直涨。
     * 注意判定用的是「最后一次前端轮询时间」而不是「最后一次读写」——
     * 用户开着终端只是没输入，不应该被回收。
     */
    @PostConstruct
    public void startIdleReaper() {
        idleReaper = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "terminal-idle-reaper");
            thread.setDaemon(true);
            return thread;
        });
        idleReaper.scheduleWithFixedDelay(this::reapIdleSessions,
                Math.max(1, idleScanSeconds), Math.max(1, idleScanSeconds), TimeUnit.SECONDS);
        log.info("终端闲置回收线程已启动，无人观看超时 {} 秒，扫描间隔 {} 秒（超时<=0 表示不回收）",
                idleTimeoutSeconds, idleScanSeconds);
    }

    @PreDestroy
    public void stopIdleReaper() {
        if (idleReaper != null) {
            idleReaper.shutdownNow();
        }
    }

    /** 扫描并关闭无人观看的会话（AI 命令执行中的不回收，避免打断工具调用） */
    private void reapIdleSessions() {
        if (idleTimeoutSeconds <= 0) {
            return;
        }
        long deadline = System.currentTimeMillis() - idleTimeoutSeconds * 1000L;
        new ArrayList<>(channels.keySet()).forEach(sessionId -> {
            if (Boolean.TRUE.equals(aiCommandMode.get(sessionId))) {
                return;
            }
            long last = lastPollAt.getOrDefault(sessionId, lastAccess.getOrDefault(sessionId, System.currentTimeMillis()));
            if (last < deadline) {
                log.info("回收无人观看的终端会话 sessionId={} 无轮询时长={}秒",
                        sessionId, (System.currentTimeMillis() - last) / 1000);
                cleanup(sessionId);
            }
        });
    }

    // ========== 内部方法 ==========

    /**
     * 启动输出读取线程
     * SocketTimeoutException 时继续循环（不是真正的断连），
     * 只有 EOF（-1）或真正的 IOException 才退出
     */
    private void startOutputReader(String sessionId, InputStream in) {
        readerAlive.put(sessionId, true);
        Thread reader = new Thread(() -> {
            byte[] buf = new byte[4096];
            try {
                int len;
                while ((len = in.read(buf)) != -1) {
                    String text = new String(buf, 0, len, StandardCharsets.UTF_8);
                    // 根据模式决定写入哪个缓冲区
                    Boolean aiMode = aiCommandMode.get(sessionId);
                    if (Boolean.TRUE.equals(aiMode)) {
                        // AI命令模式：写入独立缓冲区
                        StringBuilder aiBuffer = aiCommandBuffers.get(sessionId);
                        if (aiBuffer != null) {
                            synchronized (aiBuffer) {
                                aiBuffer.append(text);
                                aiBuffer.notifyAll(); // 通知等待的 executeCommandAndWait
                            }
                        }
                        // 同时也写入前端缓冲区，让前端能看到命令回显
                        appendToFrontBuffer(sessionId, text);
                    } else {
                        // 正常模式：写入前端缓冲区
                        appendToFrontBuffer(sessionId, text);
                    }
                }
                // in.read() 返回 -1，说明 shell channel EOF
                log.warn("终端 Shell Channel EOF sessionId={}", sessionId);
            } catch (java.net.SocketTimeoutException e) {
                // SocketTimeout 不是断连，重试即可——但实际不应到这里了（setTimeout(0)）
                // 保留作为防御性处理
                log.debug("终端读取超时（非断连），继续读取 sessionId={}", sessionId);
                InputStream inRef = inputStreams.get(sessionId);
                if (inRef != null) {
                    startOutputReader(sessionId, inRef);
                }
                return; // 当前线程退出，新线程已接替
            } catch (IOException e) {
                ChannelShell ch = channels.get(sessionId);
                // channel 还活着说明不是真正的断连，可能是临时 I/O 问题，尝试重启
                if (ch != null && ch.isConnected()) {
                    log.warn("终端读取I/O异常但channel仍连接，重启reader sessionId={} reason={}", sessionId, e.getMessage());
                    InputStream inRef = inputStreams.get(sessionId);
                    if (inRef != null) {
                        startOutputReader(sessionId, inRef);
                    }
                    return;
                }
                log.debug("终端输出读取异常 sessionId={} reason={}", sessionId, e.getMessage());
            } finally {
                readerAlive.put(sessionId, false);

                // 诊断：为什么线程退出了？
                ChannelShell ch = channels.get(sessionId);
                boolean channelConnected = ch != null && ch.isConnected();
                boolean channelClosed = ch != null && ch.isClosed();
                log.warn("终端输出读取线程退出 sessionId={} channelConnected={} channelClosed={}",
                        sessionId, channelConnected, channelClosed);

                // 通知等待中的 read() 方法：线程已退出，不再有数据
                StringBuilder buffer = outputBuffers.get(sessionId);
                if (buffer != null) {
                    synchronized (buffer) {
                        buffer.notifyAll();
                    }
                }
            }
        }, "terminal-reader-" + sessionId);
        reader.setDaemon(true);
        reader.start();
    }

    /**
     * 追加输出到前端缓冲区，并做容量保护。
     *
     * <p>前端崩溃 / 切后台后不再轮询时，缓冲区会一直增长；这里限制单会话最多保留
     * {@link #MAX_BUFFER_CHARS} 字符，超出后丢弃最旧的 1/4，同时把游标基准前移。
     */
    private void appendToFrontBuffer(String sessionId, String text) {
        StringBuilder buffer = outputBuffers.get(sessionId);
        if (buffer == null || text == null || text.isEmpty()) {
            return;
        }
        synchronized (buffer) {
            buffer.append(text);
            if (buffer.length() > MAX_BUFFER_CHARS) {
                int drop = buffer.length() - TRIM_KEEP_CHARS;
                buffer.delete(0, drop);
                bufferBaseOffset.merge(sessionId, (long) drop, Long::sum);
            }
        }
    }

    /**
     * 清理资源
     */
    private void cleanup(String sessionId) {
        // 清理 connectionId -> sessionId 映射
        activeConnectionSession.entrySet().removeIf(e -> sessionId.equals(e.getValue()));

        try {
            OutputStream out = outputStreams.remove(sessionId);
            if (out != null) out.close();
        } catch (IOException ignored) {}

        try {
            InputStream in = inputStreams.remove(sessionId);
            if (in != null) in.close();
        } catch (IOException ignored) {}

        ChannelShell channel = channels.remove(sessionId);
        if (channel != null && channel.isConnected()) {
            channel.disconnect();
        }

        outputBuffers.remove(sessionId);
        readerAlive.remove(sessionId);
        aiCommandBuffers.remove(sessionId);
        aiCommandMode.remove(sessionId);
        sessionConnection.remove(sessionId);
        bufferBaseOffset.remove(sessionId);
        sessionCursor.remove(sessionId);
        lastAccess.remove(sessionId);
        lastPollAt.remove(sessionId);
    }

}

package com.xiaolin.domain.shell.service.terminal;

import com.xiaolin.domain.shell.adapter.port.ISshSessionPort;
import com.xiaolin.domain.shell.adapter.port.ITerminalSessionPort;
import com.xiaolin.domain.shell.model.entity.TerminalSessionEntity;
import com.xiaolin.domain.shell.model.valobj.TerminalReadResultVO;
import com.xiaolin.domain.shell.model.valobj.TerminalSessionVO;
import com.xiaolin.domain.shell.service.ISshTerminalService;
import com.xiaolin.types.enums.ResponseCode;
import com.xiaolin.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * SSH终端领域服务实现
 * 遵循单一职责原则，将终端会话管理委托给基础设施层
 *
 * @author xiaolin
 */
@Slf4j
@Service
public class SshTerminalService implements ISshTerminalService {

    private final ISshSessionPort sshSessionService;
    private final ITerminalSessionPort terminalSessionService;

    /** 会话ID -> 终端会话实体 映射 */
    private final Map<String, TerminalSessionEntity> sessionCache = new ConcurrentHashMap<>();

    public SshTerminalService(ISshSessionPort sshSessionService,
                              ITerminalSessionPort terminalSessionService) {
        this.sshSessionService = sshSessionService;
        this.terminalSessionService = terminalSessionService;
    }

    @Override
    public TerminalSessionEntity openTerminal(String connectionId, int cols, int rows) {
        log.info("打开终端会话 connectionId={} cols={} rows={}", connectionId, cols, rows);

        // 1. 检查SSH连接是否已建立，且不是「TCP 半开」的僵尸连接
        if (!sshSessionService.isConnected(connectionId)) {
            throw connectionLost(connectionId);
        }
        if (!sshSessionService.isAlive(connectionId)) {
            /*
             * 僵尸会话：JSch 认为还连着，实际已经收不到回包。
             * 这里必须失败并让控制器自动重连一次——否则会「打开成功、几秒后 EOF」，
             * 也就是用户看到的「重连后很快又断」。
             */
            log.warn("SSH 会话存活探测失败（僵尸连接），交给上层重连 connectionId={}", connectionId);
            throw connectionLost(connectionId);
        }

        // 2. 清理同一 connectionId 的旧终端会话（基础设施层已关闭 channel，这里清理域层缓存）
        sessionCache.entrySet().removeIf(entry -> {
            if (connectionId.equals(entry.getValue().getConnectionId())) {
                log.info("清理旧终端会话缓存 sessionId={} connectionId={}", entry.getKey(), connectionId);
                return true;
            }
            return false;
        });

        // 3. 通过基础设施层打开终端会话
        String sessionId = terminalSessionService.openTerminal(connectionId, cols, rows);

        // 3. 创建并缓存会话实体
        TerminalSessionEntity entity = TerminalSessionEntity.builder()
                .sessionId(sessionId)
                .connectionId(connectionId)
                .cols(cols)
                .rows(rows)
                .status(1)
                .createdAt(LocalDateTime.now())
                .lastActiveAt(LocalDateTime.now())
                .build();

        sessionCache.put(sessionId, entity);
        log.info("终端会话创建成功 sessionId={}", sessionId);

        return entity;
    }

    /**
     * 「SSH 连接不可用」的统一异常。
     *
     * <p>以前是一个独立的 {@code SshConnectionLostException}（继承 {@link IllegalStateException}），
     * 现在统一用 {@link AppException} + 专用错误码 {@link ResponseCode#E0003}：
     * <ul>
     *   <li>上层按 <b>code</b> 判断「可自动重连一次」，不再依赖具体异常类型，也不用比文案；</li>
     *   <li>错误码、文案与其它领域异常走同一套出口，trigger 层不必为它写特例分支。</li>
     * </ul>
     * 语义没变：未建立 / 已断开 / 只剩 TCP 半开的僵尸会话，都属于「重连一次就能继续」；
     * 参数错、认证失败仍然是 {@link IllegalArgumentException} 或其它码，重试没有意义。
     */
    private AppException connectionLost(String connectionId) {
        return new AppException(ResponseCode.E0003.getCode(),
                ResponseCode.E0003.getInfo() + "，请重新连接（connectionId=" + connectionId + "）");
    }

    @Override
    public String executeCommand(String sessionId, String command) {
        log.debug("执行命令 sessionId={} command={}", sessionId, command);

        // 1. 校验会话
        TerminalSessionEntity entity = sessionCache.get(sessionId);
        if (entity == null || !entity.isActive()) {
            throw new IllegalArgumentException("终端会话不存在或已关闭");
        }

        // 2. 使用 executeCommandAndWait 等待命令执行完成
        //    超时时间 30 秒（大部分命令应该能在 30 秒内完成）
        String output = terminalSessionService.executeCommandAndWait(sessionId, command, 30000);

        // 3. 更新活跃时间
        entity.touch();

        log.debug("命令执行完成 sessionId={} outputLength={}", sessionId, output.length());

        return output;
    }

    @Override
    public void resizeTerminal(String sessionId, int cols, int rows) {
        log.debug("调整终端大小 sessionId={} cols={} rows={}", sessionId, cols, rows);

        TerminalSessionEntity entity = sessionCache.get(sessionId);
        if (entity == null || !entity.isActive()) {
            throw new IllegalArgumentException("终端会话不存在或已关闭");
        }

        terminalSessionService.resize(sessionId, cols, rows);

        entity.setCols(cols);
        entity.setRows(rows);
        entity.touch();
    }

    @Override
    public TerminalSessionEntity getTerminalSession(String sessionId) {
        return sessionCache.get(sessionId);
    }

    @Override
    public void closeTerminal(String sessionId) {
        log.info("关闭终端会话 sessionId={}", sessionId);

        TerminalSessionEntity entity = sessionCache.remove(sessionId);
        if (entity != null) {
            terminalSessionService.closeSession(sessionId);
            log.info("终端会话已关闭 sessionId={}", sessionId);
        }
    }

    @Override
    public boolean sessionExists(String sessionId) {
        TerminalSessionEntity entity = sessionCache.get(sessionId);
        if (entity == null || !entity.isActive()) {
            return false;
        }
        if (!terminalSessionService.sessionExists(sessionId)) {
            sessionCache.remove(sessionId);
            log.info("终端会话已失效，清理域缓存 sessionId={}", sessionId);
            return false;
        }
        return true;
    }

    @Override
    public String readTerminal(String sessionId) {
        TerminalSessionEntity entity = sessionCache.get(sessionId);
        if (entity == null || !entity.isActive()) {
            throw new IllegalArgumentException("终端会话不存在或已关闭");
        }
        return terminalSessionService.read(sessionId);
    }

    @Override
    public void writeTerminal(String sessionId, String input) {
        TerminalSessionEntity entity = sessionCache.get(sessionId);
        if (entity == null || !entity.isActive()) {
            throw new IllegalArgumentException("终端会话不存在或已关闭");
        }
        terminalSessionService.write(sessionId, input);
        entity.touch();
    }


    @Override
    public TerminalReadResultVO readTerminal(String sessionId, long cursor) {
        TerminalSessionEntity entity = sessionCache.get(sessionId);
        if (entity == null || !entity.isActive()) {
            sessionCache.remove(sessionId);
            return TerminalReadResultVO.builder()
                    .output("")
                    .cursor(cursor)
                    .state(TerminalReadResultVO.STATE_CLOSED)
                    .reason("连接已断开：终端会话已关闭或长时间无人操作被回收")
                    .build();
        }
        TerminalReadResultVO result = terminalSessionService.readWithCursor(sessionId, cursor);
        entity.touch();
        return result;
    }

    @Override
    public int closeTerminalsByConnection(String connectionId) {
        sessionCache.entrySet().removeIf(entry -> {
            if (connectionId != null && connectionId.equals(entry.getValue().getConnectionId())) {
                log.info("关闭连接下的终端会话 sessionId={} connectionId={}", entry.getKey(), connectionId);
                return true;
            }
            return false;
        });
        return terminalSessionService.closeSessionsByConnection(connectionId);
    }

    @Override
    public List<TerminalSessionVO> listTerminalSessions() {
        return terminalSessionService.listSessions();
    }

    @Override
    public String executeCommand(String sessionId, String command, java.util.function.BooleanSupplier abort) {
        TerminalSessionEntity entity = sessionCache.get(sessionId);
        if (entity == null || !entity.isActive()) {
            throw new IllegalArgumentException("终端会话不存在或已关闭");
        }
        entity.touch();
        return terminalSessionService.executeCommandAndWait(sessionId, command, 30000, abort);
    }
}
package com.xiaolin.domain.shell.service;

import com.xiaolin.domain.shell.model.entity.TerminalSessionEntity;
import com.xiaolin.domain.shell.model.valobj.TerminalReadResultVO;
import com.xiaolin.domain.shell.model.valobj.TerminalSessionVO;

import java.util.List;

/**
 * SSH终端领域服务接口
 *
 * <p>带 userId 的方法是 Controller 入口使用的「归属校验」版本；
 * 不带 userId 的方法仅供 AI 工具 / 内部运行时按已绑定的终端会话调用。
 *
 * @author xiaolin
 */
public interface ISshTerminalService {

    /**
     * 打开终端会话（校验连接归属当前用户）
     */
    TerminalSessionEntity openTerminal(String userId, String connectionId, int cols, int rows);

    /**
     * 执行命令并返回输出（校验会话归属）
     */
    String executeCommand(String userId, String sessionId, String command);

    /**
     * 执行命令并返回输出（内部运行时调用，不做归属校验）
     */
    String executeCommand(String sessionId, String command);

    /**
     * 执行命令并等待输出，支持中途放弃（AI 工具在用户取消时用）
     *
     * @param abort 返回 true 时立即返回已收到的部分输出
     */
    String executeCommand(String sessionId, String command, java.util.function.BooleanSupplier abort);

    /**
     * 调整终端大小（校验会话归属）
     */
    void resizeTerminal(String userId, String sessionId, int cols, int rows);

    /**
     * 获取终端会话（校验会话归属）
     */
    TerminalSessionEntity getTerminalSession(String userId, String sessionId);

    /**
     * 关闭终端会话（校验会话归属）
     */
    void closeTerminal(String userId, String sessionId);

    /**
     * 检查会话是否存在（内部运行时调用，不做归属校验）
     */
    boolean sessionExists(String sessionId);

    /**
     * 读取终端当前输出（校验会话归属）
     */
    String readTerminal(String userId, String sessionId);

    /**
     * 写入原始输入到终端（校验会话归属）
     */
    void writeTerminal(String userId, String sessionId, String input);

    /**
     * 按游标增量读取终端输出（校验会话归属；cursor 传 0 表示从头读）
     */
    TerminalReadResultVO readTerminal(String userId, String sessionId, long cursor);

    /**
     * 关闭某个连接下的全部终端会话（系统级清理，不做归属校验）
     *
     * @return 关闭数量
     */
    int closeTerminalsByConnection(String connectionId);

    /**
     * 列出当前用户存活的终端会话
     */
    List<TerminalSessionVO> listTerminalSessions(String userId);

}

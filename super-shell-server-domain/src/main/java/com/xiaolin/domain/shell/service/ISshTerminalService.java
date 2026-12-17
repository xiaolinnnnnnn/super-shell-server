package com.xiaolin.domain.shell.service;

import com.xiaolin.domain.shell.model.entity.TerminalSessionEntity;
import com.xiaolin.domain.shell.model.valobj.TerminalReadResultVO;
import com.xiaolin.domain.shell.model.valobj.TerminalSessionVO;

import java.util.List;

/**
 * SSH终端领域服务接口
 * 定义终端会话的核心业务操作
 *
 * @author xiaolin
 */
public interface ISshTerminalService {

    /**
     * 打开终端会话
     *
     * @param connectionId SSH连接ID
     * @param cols          终端列数
     * @param rows          终端行数
     * @return 终端会话实体
     */
    TerminalSessionEntity openTerminal(String connectionId, int cols, int rows);

    /**
     * 执行命令并返回输出
     *
     * @param sessionId 会话ID
     * @param command    命令内容
     * @return 命令执行后的终端输出
     */
    String executeCommand(String sessionId, String command);

    /**
     * 执行命令并等待输出，支持中途放弃（AI 工具在用户取消时用）。
     *
     * @param abort 返回 true 时立即返回已收到的部分输出
     */
    String executeCommand(String sessionId, String command, java.util.function.BooleanSupplier abort);

    /**
     * 调整终端大小
     *
     * @param sessionId 会话ID
     * @param cols       新的列数
     * @param rows       新的行数
     */
    void resizeTerminal(String sessionId, int cols, int rows);

    /**
     * 获取终端会话
     *
     * @param sessionId 会话ID
     * @return 终端会话实体
     */
    TerminalSessionEntity getTerminalSession(String sessionId);

    /**
     * 关闭终端会话
     *
     * @param sessionId 会话ID
     */
    void closeTerminal(String sessionId);

    /**
     * 检查会话是否存在
     *
     * @param sessionId 会话ID
     * @return 是否存在
     */
    boolean sessionExists(String sessionId);

    /**
     * 读取终端当前输出（不执行命令，用于同步状态）
     *
     * @param sessionId 会话ID
     * @return 当前终端输出
     */
    String readTerminal(String sessionId);

    /**
     * 写入原始输入到终端（逐字节模式，由 Shell 自身处理 echo）
     *
     * @param sessionId 会话ID
     * @param input     原始输入数据
     */
    void writeTerminal(String sessionId, String input);


    /**
     * 按游标增量读取终端输出（cursor 传 0 表示从头读）
     */
    TerminalReadResultVO readTerminal(String sessionId, long cursor);

    /**
     * 关闭某个连接下的全部终端会话
     *
     * @return 关闭数量
     */
    int closeTerminalsByConnection(String connectionId);

    /**
     * 列出当前存活的终端会话
     */
    List<TerminalSessionVO> listTerminalSessions();
}
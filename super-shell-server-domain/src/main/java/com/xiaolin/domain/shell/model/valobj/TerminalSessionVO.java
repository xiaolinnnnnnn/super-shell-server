package com.xiaolin.domain.shell.model.valobj;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 终端会话概览（运维排查用）。
 *
 * <p>以前终端会话只存在于内存 Map 里，出问题只能翻日志；
 * 这个 VO 让 {@code GET /ssh/terminal/sessions} 能列出「还活着几个会话、各自闲了多久」。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class TerminalSessionVO {

    /** 终端会话 ID */
    private String sessionId;

    /** 所属连接 ID */
    private String connectionId;

    /** 空闲秒数（最后一次读写到现在） */
    private long idleSeconds;

    /** 通道是否仍连接 */
    private boolean alive;
}

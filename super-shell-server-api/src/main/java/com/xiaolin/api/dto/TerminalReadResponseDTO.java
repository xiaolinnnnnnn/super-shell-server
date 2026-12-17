package com.xiaolin.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 终端读取响应（返回 Shell 缓冲输出）
 *
 * @author xiaolin
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class TerminalReadResponseDTO {

    /** 终端输出内容（本次新增部分） */
    private String output;

    /** 下一次读取要带回来的游标（绝对偏移量） */
    private Long cursor;

    /**
     * 会话状态：{@code alive} / {@code closed}。
     *
     * <p>前端据此把标签置为「已断开」并弹一次提示，而不是静默停止刷新。
     */
    private String state;

    /** 断开原因（state=closed 时可直接展示） */
    private String reason;

}

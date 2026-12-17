package com.xiaolin.domain.shell.model.valobj;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 终端增量读取结果。
 *
 * <p>用「游标」代替「读即清空」：每次读取返回 {@code cursor} 之前的新增内容，
 * 调用方下次把 cursor 带回来即可。这样多个读者（前端轮询、初始输出 drain、调试窗口）
 * 不会互相抢数据，也不存在「读慢一步就丢输出」的问题。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class TerminalReadResultVO {

    /** 本次新增的输出（可能为空串） */
    private String output;

    /** 下一次读取应该传入的游标（绝对偏移量） */
    private long cursor;

    /**
     * 会话状态：{@code alive} / {@code closed}。
     *
     * <p>为什么要带状态而不是直接抛异常：终端被闲置回收或 SSH 掉线后，
     * 前端必须能**明确**提示「连接已断开」，而不是靠错误字符串里有没有「不存在」来猜。
     */
    private String state;

    /** 断开原因（state=closed 时给出，可直接展示给用户） */
    private String reason;

    /** 会话仍可用 */
    public static final String STATE_ALIVE = "alive";

    /** 会话已关闭 / 已被回收 */
    public static final String STATE_CLOSED = "closed";
}

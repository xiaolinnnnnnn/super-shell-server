package com.xiaolin.cases.react.utils;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.IntSupplier;

/**
 * 正文分段追踪器：把「一次 ReAct 步内的多段正文」编排成前端可整段替换的 (增量, 本段全文, 段号) 帧。
 *
 * <p>为什么必须分段：模型一轮里会「旁白 → 调工具 → 重新开口」，每次重新开口就是新的一段；
 * 前端按 {@code segments[segmentNo] = fullText} <b>整段替换</b>，段号错一个，正文就会被覆盖或翻倍。
 *
 * <p>ADK 的正文有两种帧：
 * <ul>
 *   <li>{@code partial=true} → 流式分片，{@code text} 就是「这一小片」，直接追加；</li>
 *   <li>{@code partial=false} → 聚合帧，{@code text} 是本条响应完整文本，用来<b>对齐/去重</b>：
 *       与当前段一致或属于已结束的段 → 回放，丢弃；能接上当前段 → 只补差集；接不上 → 另起一段。</li>
 * </ul>
 *
 * <p>踩过的两个坑（不要退回去）：
 * <ol>
 *   <li>把分片当累计值、用「新文本是否以旧内容为前缀」判断段落——每一片都判成新段，
 *       一次回答被切成几百段（实测 647 段），正文只剩最后一两个字；</li>
 *   <li>按子串去重（{@code indexOf(text) >= 0}）——答案里正常重复出现的片段会被当回放吞掉，制造中段空洞。</li>
 * </ol>
 *
 * <p>请求级实例（随事件流消费创建），段号由 {@code DynamicContext.nextTextSegment} 分配，
 * 跨 ReAct 步单调递增——两次工具调用之间的旁白与结论永远在不同段号上。
 */
public final class TextSegmentTracker {

    /** 一帧正文：delta 给日志/回放，fullText+segmentNo 给前端整段替换；null 表示本帧应丢弃 */
    public record TextFrame(String delta, String fullText, int segmentNo) {
    }

    /** 段号分配器（传 {@code dynamicContext::nextTextSegment}） */
    private final IntSupplier nextSegmentNo;
    /** 当前段的累计正文 */
    private final StringBuilder current = new StringBuilder();
    /** 已经结束的段（整段文本），聚合帧回放时据此去重 */
    private final Set<String> emittedSegments = new LinkedHashSet<>();
    /** 当前段号，-1 = 本步还没开口 */
    private int segmentNo = -1;

    public TextSegmentTracker(IntSupplier nextSegmentNo) {
        this.nextSegmentNo = nextSegmentNo;
    }

    /**
     * 流式分片：直接进入当前段（本步第一次吐字时开段），返回可发送的帧。
     */
    public TextFrame acceptPartial(String delta) {
        if (segmentNo < 0) {
            segmentNo = nextSegmentNo.getAsInt();
        }
        current.append(delta);
        return new TextFrame(delta, current.toString(), segmentNo);
    }

    /**
     * 聚合帧：对齐当前段 / 挡回放 / 必要时另起一段。
     *
     * @return null 表示这是回放帧（与当前段一致，或属于已结束的段），调用方直接丢弃
     */
    public TextFrame acceptAggregate(String text) {
        String accumulated = current.toString();
        if (text.equals(accumulated) || emittedSegments.contains(text)) {
            return null;
        }
        if (segmentNo < 0) {
            segmentNo = nextSegmentNo.getAsInt();
        }
        // 接不上当前段 → 上一段到此结束，本条消息另起一段
        if (!accumulated.isEmpty() && !text.startsWith(accumulated)) {
            emittedSegments.add(accumulated);
            current.setLength(0);
            accumulated = "";
            segmentNo = nextSegmentNo.getAsInt();
        }
        String delta = text.startsWith(accumulated)
                ? text.substring(accumulated.length())
                : text;
        if (delta.isEmpty()) {
            return null;
        }
        current.append(delta);
        return new TextFrame(delta, current.toString(), segmentNo);
    }

    /**
     * 封段：工具调用/结果出现即当前正文段落结束，工具回来后模型重新开口是新的一段。
     * 只闭合、不分配新段号——下一个吐字帧自己要号。
     */
    public void closeSegment() {
        if (current.length() > 0) {
            emittedSegments.add(current.toString());
        }
        current.setLength(0);
        segmentNo = -1;
    }
}

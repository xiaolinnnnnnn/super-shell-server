package com.xiaolin.api.dto;

import lombok.Data;

/**
 * ReAct 对话事件 DTO
 *
 * <p>对应 WaLiCode 的 streamingAgent.ts 的回调事件结构
 *
 * @author xiaolin
 */
@Data
public class ReActEventDTO {

    /**
     * 事件类型
     * - text: 正文文本片断（流式下为 token 增量，fullText 为累计全文）
     * - thinking: 深度思考片断（模型 reasoning_content，同样带 fullText 累计）
     * - tool_call: 工具调用开始
     * - tool_result: 工具执行结果
     * - sub_agent: 子智能体派发 / 收尾（agentName + status）
     * - step_end: 一步结束
     * - done: 全部完成
     * - error: 错误
     */
    private String event;

    /**
     * 事件内容（文本、片断 ID 等）
     */
    private String content;

    /**
     * 工具调用 ID（tool_call / tool_result 时）
     */
    private String toolCallId;

    /**
     * 工具名称（tool_call 时）
     */
    private String toolName;

    /**
     * 工具入参（tool_call 时，ADK 原始 JSON 串，如 {@code {"command":"ls -la"}}）。
     *
     * <p>前端「执行过程」用它显示"这一行具体跑了什么命令 / 派了什么任务"，
     * 展开后才看完整参数与输出。早期版本算出了 args 却没下发，
     * 前端只能退化显示工具名，看起来就像"没显示具体命令"。
     */
    private String toolArgs;

    /**
     * 子智能体名称（sub_agent 时）
     */
    private String agentName;

    /**
     * 工具调用状态（tool_call / tool_result 时）
     * - pending: 等待执行
     * - running: 执行中
     * - success: 执行成功
     * - error: 执行失败
     * - dispatched: 子智能体已派发（sub_agent）
     * - done: 子智能体收尾（sub_agent）
     */
    private String status;

    /**
     * 完整文本（event=text 时）
     *
     * <p><b>语义：这是「本段落」的累计值，不是整轮累计。</b>
     * 一次 ReAct 步里模型常常先旁白、再调工具，工具回来后重新开口，
     * 每次重新开口就是一个新段号（见 {@link #segmentNo}），段内累计从头开始。
     * 前端必须按段号整段替换，不能靠文本前缀猜边界——
     * 否则「同一段被拼两遍」「新段落开头几个字被吞掉」两件事会同时发生。
     */
    private String fullText;

    /**
     * 正文段落号（event=text 时）。
     *
     * <p>同一轮对话内从 0 单调递增；同段号内 {@link #content} 是增量、{@link #fullText} 是本段累计。
     * 客户端按 {@code segments[segmentNo] = fullText} 整段替换即可：
     * 幂等、与到达顺序无关（重复帧不会翻倍，迟到帧不会插到错位置）。
     * 为 {@code null} 表示旧版后端，客户端退化为前缀合并。
     */
    private Integer segmentNo;

    /**
     * 步数信息（step_end 时）
     */
    private StepInfo stepInfo;

    /**
     * 执行统计信息（done 时，content 仍为纯文本回复）
     */
    private ReActResultDTO result;

    @Data
    public static class StepInfo {
        /** 当前步数 */
        private int currentStep;
        /** 最大步数 */
        private int maxSteps;
        /** 是否继续执行 */
        private boolean shouldContinue;
        /** 工具调用总数 */
        private int totalToolCalls;
    }

}

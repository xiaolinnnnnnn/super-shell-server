package com.xiaolin.cases.react.model.entity;

import java.util.List;
import java.util.Map;

/**
 * 一次事件流消费的结果快照。
 *
 * <p>消费器把「流跑成了什么样」一次性汇报给节点，节点据此收尾
 * （取消 → 停止语义 + 修补历史；失败 → 写错误状态；正常 → 落库 + step_end），
 * 不再需要了解流的内部缓冲。
 *
 * @param cancelled        本轮是否被用户取消（含流结束后才到的取消标记）
 * @param stepText         本步全部正文（跨段落累计），供助手消息落库
 * @param eventCount       实际消费的事件数（日志用）
 * @param pendingToolCalls 只发了调用、没拿到结果的工具（callId → toolName），供取消后补历史
 * @param toolResults      本轮观测到的全部工具结果内容（按出现顺序），用于意图反馈重判定。
 *                         两个来源都要收：<br>
 *                         ① {@code functionResponse}——ADK 工具（含 sshDiagnosisAgent /
 *                            sshChangeAgent 这类子智能体工具）的返回，实测业务里绝大多数结果走这条路；<br>
 *                         ② {@code stateDelta}——子智能体 output-key（ssh_diagnosis_result /
 *                            ssh_change_result）写入的产出，只有值真的变化才会记录。
 * @param errorMessage     失败原因；null 表示正常结束
 */
public record StreamOutcome(
        boolean cancelled,
        String stepText,
        int eventCount,
        Map<String, String> pendingToolCalls,
        List<String> toolResults,
        String errorMessage) {

    /** 非取消的流错误 */
    public boolean failed() {
        return errorMessage != null;
    }
}

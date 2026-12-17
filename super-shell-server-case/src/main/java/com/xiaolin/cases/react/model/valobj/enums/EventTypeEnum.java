package com.xiaolin.cases.react.model.valobj.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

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
@Getter
@AllArgsConstructor
@NoArgsConstructor
public enum EventTypeEnum {

    TEXT("正文文本", "text"),
    THINKING("深度思考", "thinking"),
    TOOL_CALL("工具调用", "tool_call"),
    TOOL_RESULT("工具执果", "tool_result"),
    SUB_AGENT("子智能体派发", "sub_agent"),
    STEP_END("一步结束", "step_end"),
    DONE("全部完成", "done"),
    ERROR("错误", "error")
    ;

    private String name;
    private String type;

    public static EventTypeEnum formType(String type) {
        if (type == null) {
            return null;
        }

        for (EventTypeEnum value : values()) {
            if (value.getType().equalsIgnoreCase(type)) {
                return value;
            }
        }

        return null;
    }

}

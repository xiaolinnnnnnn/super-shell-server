package com.xiaolin.api.dto;

import lombok.Data;

/**
 * 提示词增强请求参数
 *
 * @author xiaolin
 */
@Data
public class PromptEnhanceRequestDTO {

    /** 用户输入的原始提示词 */
    private String prompt;

    /** 当前智能体模板 ID（可选，缺省按会话或内置智能体处理） */
    private String agentId;

    /** 当前业务会话 ID（可选，用于加载历史消息与上下文） */
    private String sessionId;

    /** 当前 SSH 终端会话 ID（可选，用于采集终端环境上下文） */
    private String terminalSessionId;

}

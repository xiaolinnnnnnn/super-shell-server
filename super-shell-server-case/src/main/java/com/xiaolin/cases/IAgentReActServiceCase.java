package com.xiaolin.cases;

import com.xiaolin.api.dto.ChatRequestDTO;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

/**
 * AI 智能体 ReAct 执行接口
 *
 * <p>核心能力：
 * - 多轮对话循环（ReAct 模式）
 * - 工具调用执行（Tool Calling）
 * - 流式输出（SSE）
 * - 步数控制与终止条件判断
 *
 * <p>ReAct 循环流程：
 * 1. 构建用户消息，追加到历史
 * 2. 调用 AI（携带工具定义）
 * 3. 解析 AI 响应：
 *    - 包含 tool_calls → 执行工具 → 追加结果 → 回到步骤 1
 *    - 不包含 tool_calls → 返回结果给用户
 * 4. 终止条件：finish / 达到最大步数 / 异常
 *
 * @author xiaolin
 */
public interface IAgentReActServiceCase {

    /**
     * 流式对话（ReAct 模式）
     *
     * @param requestDTO 对话请求
     * @return SSE 事件发射器
     */
    ResponseBodyEmitter chatStream(ChatRequestDTO requestDTO);

    /**
     * 普通对话（单轮，非流式）
     *
     * @param requestDTO 对话请求
     * @return 对话响应内容
     */
    String chat(ChatRequestDTO requestDTO);

    /**
     * 取消指定会话正在进行的对话。
     *
     * <p>只做「标记 + 让事件流尽快结束」，不强制杀线程：
     * 正在执行的 SSH 命令会自然返回，然后本轮以 stopReason=cancelled 收尾。
     *
     * @param sessionId 会话 ID
     * @return true 表示确实有一轮对话被标记取消；false 表示当前没有进行中的对话
     */
    boolean cancel(String sessionId);

}

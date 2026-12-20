package com.xiaolin.cases;

import com.xiaolin.api.dto.ChatRequestDTO;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

/**
 * AI 智能体 ReAct 执行接口
 *
 * <p>userId 由 trigger 层从登录态取得后显式传入，用例层不再从请求体读取。
 *
 * @author xiaolin
 */
public interface IAgentReActServiceCase {

    /**
     * 流式对话（ReAct 模式）
     *
     * @param userId     当前登录用户 ID
     * @param requestDTO 对话请求
     * @return SSE 事件发射器
     */
    ResponseBodyEmitter chatStream(String userId, ChatRequestDTO requestDTO);

    /**
     * 普通对话（单轮，非流式）
     *
     * @param userId     当前登录用户 ID
     * @param requestDTO 对话请求
     * @return 对话响应内容
     */
    String chat(String userId, ChatRequestDTO requestDTO);

    /**
     * 取消指定会话正在进行的对话。
     *
     * @param userId    当前登录用户 ID
     * @param sessionId 会话 ID
     * @return true 表示确实有一轮对话被标记取消；false 表示当前没有进行中的对话
     */
    boolean cancel(String userId, String sessionId);

}

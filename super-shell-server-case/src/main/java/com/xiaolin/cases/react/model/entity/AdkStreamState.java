package com.xiaolin.cases.react.model.entity;


import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 单次请求内的 ADK 流式消费状态。
 *
 * <p><b>必须是请求级实例</b>（每次消费新建），绝不能放成员变量：多个会话并发会串。
 * 记两类东西：
 * <ul>
 *   <li><b>谁在作答</b>：主 agent / 当前 agent / 已派发过的子 agent；</li>
 *   <li><b>哪些已经上报过</b>：ADK 的聚合事件会把整段内容再回放一遍，
 *       靠这些去重集合（工具调用 id、结果 id、state 指纹、思考累计）把回放挡掉。</li>
 * </ul>
 * 另外还背一份「callId → 工具名/最后入参」的登记，供取消后补历史使用。
 */
public final class AdkStreamState {

    /** 主 agent 名称（第一个非 user 的 author） */
    private String rootAgent;
    /** 当前正在作答的 agent */
    private String currentAgent;
    /** 已经派发过的子 agent，避免重复上报 */
    private final Set<String> dispatched = new LinkedHashSet<>();
    /** 思考文本累计（reasoning_content） */
    private final StringBuilder thinking = new StringBuilder();
    /** stateKey → 已上报过的值指纹（首帧记录的是本轮之前的旧值） */
    private final Map<String, String> stateFingerprints = new HashMap<>();
    /** 已上报过的工具调用 / 结果 id，ADK 的聚合事件会整段回放 */
    private final Set<String> toolCallIds = new LinkedHashSet<>();
    private final Set<String> toolResultIds = new LinkedHashSet<>();
    /** callId -> toolName：取消时要给「只发了调用、没拿到结果」的工具补一条 function_response */
    private final Map<String, String> toolNames = new LinkedHashMap<>();
    /** callId -> 最后一次上报的入参：流式分片里参数会逐步变完整，据此决定是否补发 */
    private final Map<String, String> toolArgs = new HashMap<>();
    /** 工具调用 id 的自增序号（同毫秒内多次调用也不会撞号） */
    private int seq;

    // ── agent 跟踪 ──────────────────────────────────────────────

    public String getRootAgent() {
        return rootAgent;
    }

    public String getCurrentAgent() {
        return currentAgent;
    }

    public void setCurrentAgent(String currentAgent) {
        this.currentAgent = currentAgent;
    }

    /** 第一次见到主 agent 时登记，返回 true 表示这是首次 */
    public boolean markRootAgent(String author) {
        if (rootAgent == null) {
            rootAgent = author;
            currentAgent = author;
            return true;
        }
        return false;
    }

    /** 子 agent 派发登记：首次出现返回 true（应上报 dispatched），否则是重入（上报 running） */
    public boolean markDispatched(String agent) {
        return dispatched.add(agent);
    }

    // ── state 去重 ──────────────────────────────────────────────

    /**
     * 判断某个 state 变化是否需要上报。
     *
     * @return true 表示是旧值回显 / 已经上报过，调用方应跳过
     */
    public boolean markChanged(String key, String fingerprint) {
        String previous = stateFingerprints.get(key);
        if (fingerprint.equals(previous)) {
            return true;
        }
        stateFingerprints.put(key, fingerprint);
        return false;
    }

    // ── 工具调用 / 结果去重 ─────────────────────────────────────

    /** @return true 表示首次出现，需要上报 */
    public boolean markToolCall(String callId) {
        return toolCallIds.add(callId);
    }

    /** 记录工具名（同时把 id 登记进来），返回 true 表示首次出现 */
    public boolean markToolCall(String callId, String toolName) {
        toolNames.put(callId, toolName);
        return toolCallIds.add(callId);
    }

    /** 某个工具调用最后一次上报的入参（用于判断流式分片是否变完整） */
    public String toolArgsOf(String callId) {
        return toolArgs.getOrDefault(callId, "");
    }

    public void rememberToolArgs(String callId, String args) {
        if (args != null && !args.isBlank()) {
            toolArgs.put(callId, args);
        }
    }

    /** @return true 表示首次出现，需要上报 */
    public boolean markToolResult(String callId) {
        return toolResultIds.add(callId);
    }

    /** 还没拿到结果的工具调用：callId -> toolName（供取消后补历史） */
    public Map<String, String> pendingToolCalls() {
        Map<String, String> pending = new LinkedHashMap<>();
        for (String callId : toolCallIds) {
            if (!toolResultIds.contains(callId)) {
                pending.put(callId, toolNames.getOrDefault(callId, "unknown"));
            }
        }
        return pending;
    }

    // ── 思考差分 ────────────────────────────────────────────────

    /**
     * 思考文本差分：ADK 的非 partial 事件会把整段内容再回放一次，
     * 这里只返回真正新增的部分。
     */
    public String thinkingDelta(String text) {
        return deltaOf(thinking, text);
    }

    public String thinkingText() {
        return thinking.toString();
    }

    /** 思考累计追加（差分已由调用方算好） */
    public void appendThinking(String delta) {
        thinking.append(delta);
    }

    // ── 序号 ────────────────────────────────────────────────────

    /** 工具调用缺 id 时兜底造一个：call-1、call-2…… */
    public int nextSeq() {
        return ++seq;
    }

    /**
     * 把「本次 part 文本」折算成增量：流式 chunk 本身就是增量，直接返回；
     * 整段回放（与已累积内容相同，或以已累积内容为前缀）时只取多出来的尾巴。
     */
    private static String deltaOf(StringBuilder accumulated, String text) {
        String current = accumulated.toString();
        if (text.isEmpty() || text.equals(current)) {
            return "";
        }
        if (text.length() > current.length() && text.startsWith(current)) {
            return text.substring(current.length());
        }
        return text;
    }
}

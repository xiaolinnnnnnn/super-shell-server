package com.xiaolin.domain.agent.service.turn;

import com.xiaolin.domain.agent.model.entity.TurnEntity;
import com.xiaolin.domain.agent.service.ITurnControlService;
import io.reactivex.rxjava3.disposables.Disposable;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 轮次控制服务实现（内存态，进程级单例）。
 *
 * <p>五张表，都只活在本进程里：
 * <ul>
 *   <li>{@code turns}：sessionId → 当前轮次，本身承担「同会话串行」；</li>
 *   <li>{@code cancelled}：sessionId → 取消时间（用来做 TTL 过期）；</li>
 *   <li>{@code parent}：子会话 id → 父会话 id（子 Agent 继承父的取消）；</li>
 *   <li>{@code interrupted}：sessionId → 中止时间，供「继续」判断是否还在有效期内；</li>
 *   <li>{@code interruptedStep}：sessionId → 中止时正在执行的步骤，供提示词补上下文。</li>
 * </ul>
 *
 * <p>为什么既有令牌上的布尔位、又有 TTL 标记：
 * 令牌只覆盖「还没收尾」的那段时间，父轮次 {@link #end} 一跑就把槽让出来了；
 * 但此刻子 Agent 里的命令可能还在终端等待循环里，它拿到的是自己的子会话 id、
 * 根本查不到父令牌。所以取消要额外落一条带时间戳的标记（并按 {@link #MARK_TTL_MILLIS} 自然过期），
 * 让「已经不是当前轮次、但仍在跑」的线程也能看到取消。
 *
 * @author xiaolin
 */
@Slf4j
@Service
public class TurnControlService implements ITurnControlService {

    /** 轮次域自己的会话存储：回滚直接作用在自有事件上，不跨领域取能力 */
    @Resource
    private TurnSessionService turnSessionService;

    /** 取消标记的有效期：足够覆盖一条命令的等待/收尾，又不至于让映射表无限增长 */
    private static final long MARK_TTL_MILLIS = 10 * 60 * 1000L;

    /** sessionId -> 当前轮次 */
    private final Map<String, TurnEntity> turns = new ConcurrentHashMap<>();

    /** sessionId -> 取消标记时间（毫秒） */
    private final Map<String, Long> cancelled = new ConcurrentHashMap<>();

    /** 子会话 id -> 父会话 id */
    private final Map<String, String> parent = new ConcurrentHashMap<>();

    /** sessionId -> 被用户中止的轮次时间戳 */
    private final Map<String, Long> interrupted = new ConcurrentHashMap<>();

    /** sessionId -> 被中止时正在执行的步骤（例如「sshChangeAgent / executeCommand」） */
    private final Map<String, String> interruptedStep = new ConcurrentHashMap<>();

    // ------------------------------------------------------------------
    // 准入与生命周期
    // ------------------------------------------------------------------

    @Override
    public TurnEntity begin(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return new TurnEntity(sessionId);
        }
        TurnEntity turn = new TurnEntity(sessionId);
        TurnEntity previous = turns.putIfAbsent(sessionId, turn);
        if (previous == null) {
            // 新的一轮：清掉上一轮遗留的取消标记，否则本轮工具一上来就被判成「已取消」
            clear(sessionId);
            log.info("[turn] 开始 sessionId={}", sessionId);
            return turn;
        }
        if (previous.isCancelled()) {
            /*
             * 上一轮已经被取消，但线程可能还在收尾（比如正卡在某次 IO 上）。
             * 直接抢占运行槽：用户点完停止就该能立刻继续提问，不该被旧线程卡住。
             */
            turns.put(sessionId, turn);
            previous.markSuperseded();
            clear(sessionId);
            log.info("[turn] 抢占已取消的旧轮次 sessionId={}", sessionId);
            return turn;
        }
        return null;
    }

    @Override
    public boolean cancel(String sessionId) {
        TurnEntity turn = sessionId == null ? null : turns.get(sessionId);
        if (turn == null) {
            return false;
        }
        if (!turn.markCancelled()) {
            return true;
        }
        log.info("[turn] 请求取消 sessionId={}", sessionId);

        // 1. 领域层立刻可见：命令不再执行、等待循环立刻返回
        markCancelled(sessionId);

        // 2. 断流：ADK 上游取消，模型不再产出新事件、不再发起工具调用
        turn.disposeSubscriber();

        // 3. 中断执行线程：卡在阻塞队列/IO 上也能立刻醒来
        turn.interruptThread();

        // 4. 记录「可继续」标记，供下一次「继续」使用
        interrupted.put(sessionId, System.currentTimeMillis());
        return true;
    }

    @Override
    public void bindSubscriber(String sessionId, Disposable disposable) {
        TurnEntity turn = sessionId == null ? null : turns.get(sessionId);
        if (turn != null) {
            turn.bindSubscriber(disposable);
        }
    }

    /**
     * 判定链：令牌已取消 → 本会话有未过期标记 → 父会话有未过期标记。
     *
     * <p>三个条件都要留：
     * <ul>
     *   <li>令牌位覆盖「刚取消、标记还没写」的瞬间；</li>
     *   <li>本会话标记覆盖「令牌已被 end 回收、但工具还在跑」；</li>
     *   <li>父会话标记覆盖子 Agent（子会话自己从没被 cancel 过）。</li>
     * </ul>
     */
    @Override
    public boolean isCancelled(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return false;
        }
        TurnEntity turn = turns.get(sessionId);
        if (turn != null && turn.isCancelled()) {
            return true;
        }
        if (markedRecently(sessionId)) {
            return true;
        }
        String parentSessionId = parent.get(sessionId);
        return parentSessionId != null && markedRecently(parentSessionId);
    }

    @Override
    public boolean isRunning(String sessionId) {
        return sessionId != null && turns.containsKey(sessionId);
    }

    @Override
    public void end(TurnEntity turn) {
        if (turn == null || turn.getSessionId() == null || turn.getSessionId().isBlank()) {
            return;
        }
        if (turn.isSuperseded()) {
            // 已被新一轮抢占：什么都不做，连取消标记也不能清（新一轮要用）
            log.info("[turn] 旧轮次收尾（已被抢占）sessionId={}", turn.getSessionId());
            return;
        }
        turns.remove(turn.getSessionId(), turn);
        clear(turn.getSessionId());
        log.info("[turn] 结束 sessionId={}", turn.getSessionId());
    }

    @Override
    public void releaseSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        // 1. 仍在跑的轮次先取消：断流 + 中断线程；随后由其自身 finally 收尾
        cancel(sessionId);
        // 2. 清掉本会话的全部内存标记，不把「上一账号的中断态」留给下一个登录账号
        turns.remove(sessionId);
        cancelled.remove(sessionId);
        interrupted.remove(sessionId);
        interruptedStep.remove(sessionId);
        parent.remove(sessionId);
        // 3. 清掉以本会话为父的子会话映射与取消标记
        parent.entrySet().removeIf(entry -> {
            if (sessionId.equals(entry.getValue())) {
                cancelled.remove(entry.getKey());
                return true;
            }
            return false;
        });
        log.info("[turn] 会话运行态已回收 sessionId={}", sessionId);
    }

    // ------------------------------------------------------------------
    // 中止 / 续跑
    // ------------------------------------------------------------------

    @Override
    public boolean hasInterruption(String sessionId, long withinMillis) {
        Long at = sessionId == null ? null : interrupted.get(sessionId);
        if (at == null) {
            return false;
        }
        if (System.currentTimeMillis() - at > withinMillis) {
            interrupted.remove(sessionId);
            return false;
        }
        return true;
    }

    @Override
    public void clearInterruption(String sessionId) {
        if (sessionId != null) {
            interrupted.remove(sessionId);
            interruptedStep.remove(sessionId);
        }
    }

    @Override
    public void recordInterruptionStep(String sessionId, String step) {
        if (sessionId != null && step != null && !step.isBlank()) {
            interruptedStep.put(sessionId, step);
        }
    }

    @Override
    public String interruptionStep(String sessionId) {
        return sessionId == null ? "" : interruptedStep.getOrDefault(sessionId, "");
    }

    // ------------------------------------------------------------------
    // 子 Agent 关联
    // ------------------------------------------------------------------

    @Override
    public void linkChild(String childSessionId, String parentSessionId) {
        if (childSessionId != null && !childSessionId.isBlank()
                && parentSessionId != null && !parentSessionId.isBlank()) {
            parent.put(childSessionId, parentSessionId);
            // 父会话已经取消：子会话一登记就直接是取消态，不必等下一次轮询
            if (markedRecently(parentSessionId)) {
                cancelled.put(childSessionId, System.currentTimeMillis());
            }
        }
    }

    @Override
    public void unlinkChild(String childSessionId) {
        if (childSessionId != null) {
            parent.remove(childSessionId);
        }
    }

    // ------------------------------------------------------------------
    // 内部：取消标记
    // ------------------------------------------------------------------

    /**
     * 标记某个会话的当前轮次已被取消。
     *
     * <p>同时把已经登记过的子会话一起标记：子 Agent 跑在独立线程与 ADK 会话上，
     * 只靠「子看父」的间接判断不够 —— 父标记随时会被新一轮清掉，
     * 正在跑的子 Agent 会在那一刻「复活」继续思考。
     * 所以取消要下沉成子会话自己的标记，清父不离子。
     */
    private void markCancelled(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        long now = System.currentTimeMillis();
        cancelled.put(sessionId, now);
        for (Map.Entry<String, String> entry : parent.entrySet()) {
            if (sessionId.equals(entry.getValue())) {
                cancelled.put(entry.getKey(), now);
            }
        }
        log.info("[turn] 已下发取消标记 sessionId={}", sessionId);
    }

    /**
     * 回滚会话历史到「最后一个 user 事件」之后。
     *
     * <p>直接操作轮次域自己的会话存储（{@link TurnSessionService}），
     * 不跨领域取能力、也不做 instanceof 探测；任何异常都兜底成 -1，
     * 回滚失败不能让取消收尾崩掉，调用方会退化为补 function_response。
     *
     * @return 删除的事件数；负数表示执行失败
     */
    @Override
    public int rollbackToLastUserMessage(String appName, String userId, String sessionId) {
        try {
            int removed = turnSessionService.rollbackToLastUserMessage(appName, userId, sessionId);
            log.info("[turn] 会话历史回滚 sessionId={} removed={}", sessionId, removed);
            return removed;
        } catch (Exception e) {
            log.warn("[turn] 会话历史回滚失败 sessionId={} error={}", sessionId, e.getMessage());
            return -1;
        }
    }

    /** 轮次收尾时清掉<b>本会话</b>的标记（不连带子会话，见 {@link #end}） */
    private void clear(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        cancelled.remove(sessionId);
        parent.remove(sessionId);
    }

    /** 标记存在且未过期（过期项顺手删掉，避免映射表增长） */
    private boolean markedRecently(String sessionId) {
        Long at = cancelled.get(sessionId);
        if (at == null) {
            return false;
        }
        if (System.currentTimeMillis() - at > MARK_TTL_MILLIS) {
            cancelled.remove(sessionId, at);
            return false;
        }
        return true;
    }
}

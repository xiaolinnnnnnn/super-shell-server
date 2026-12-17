package com.xiaolin.domain.agent.model.entity;

import io.reactivex.rxjava3.disposables.Disposable;
import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 单轮对话令牌（领域实体）。
 *
 * <p>身份是 {@code sessionId}，生命周期只有一轮：由 {@code ITurnControlService.begin} 创建，
 * 交给执行线程绑定线程与事件流，结束时 {@code end} 回收。它只回答一个问题——
 * <b>「这一轮怎么停下来」</b>，不参与任何业务逻辑。
 *
 * <p>三个「停下」的手段缺一不可：
 * <ol>
 *   <li><b>标记</b>：{@link #markCancelled()} 让 {@code ITurnControlService} 把信号发给领域层工具；</li>
 *   <li><b>断流</b>：{@link #disposeSubscriber()} 取消 ADK 事件流上游，模型不再产出；</li>
 *   <li><b>中断线程</b>：{@link #interruptThread()} 让阻塞在取事件上的循环立刻醒来。</li>
 * </ol>
 *
 * <p>先取消后绑定的竞态由 {@link #bindThread}/{@link #bindSubscriber} 处理：
 * 绑定那一刻发现已取消，就立刻中断 / dispose，不留「绑定晚了所以停不下来」的窗口。
 *
 * <p>本类曾是 {@code SessionTurnRegistry} 的内部类，随轮次控制一起搬进领域模型层：
 * 它的状态要被控制服务读写，但它的语义是「一轮对话」这个领域概念，不是服务的实现细节。
 *
 * @author xiaolin
 */
@Slf4j
public class TurnEntity {

    private final String sessionId;

    /** 是否已被取消（CAS 保证 cancel 幂等） */
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    /** 本轮 ADK 事件流的订阅句柄 */
    private final AtomicReference<Disposable> subscriber = new AtomicReference<>();

    /** 执行本轮的业务线程（取消时 interrupt） */
    private volatile Thread thread;

    /** 是否已被新一轮抢占（旧线程收尾时不要清掉新一轮的状态） */
    private volatile boolean superseded;

    public TurnEntity(String sessionId) {
        this.sessionId = sessionId;
    }

    public String getSessionId() {
        return sessionId;
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    /**
     * 置为取消态。
     *
     * @return true 表示「本次调用真正完成了状态翻转」，false 表示早已取消（调用方据此做幂等）
     */
    public boolean markCancelled() {
        return cancelled.compareAndSet(false, true);
    }

    public boolean isSuperseded() {
        return superseded;
    }

    /** 标记本轮已被新一轮抢占 */
    public void markSuperseded() {
        this.superseded = true;
    }

    /** 绑定执行线程；若本轮已被取消则立刻中断它 */
    public void bindThread(Thread thread) {
        this.thread = thread;
        if (cancelled.get() && thread != null) {
            thread.interrupt();
        }
    }

    /**
     * 绑定事件流订阅（ADK Flowable 的 Disposable）。
     *
     * <p>如果已经取消，绑定瞬间就 dispose。
     */
    public void bindSubscriber(Disposable disposable) {
        subscriber.set(disposable);
        if (cancelled.get() && disposable != null && !disposable.isDisposed()) {
            disposable.dispose();
        }
    }

    /** 断流：取消 ADK 上游，模型不再继续输出、不再发起工具调用 */
    public void disposeSubscriber() {
        Disposable current = subscriber.get();
        if (current == null || current.isDisposed()) {
            return;
        }
        try {
            current.dispose();
        } catch (Exception e) {
            log.warn("[turn] 关闭事件流失败 sessionId={} error={}", sessionId, e.getMessage());
        }
    }

    /** 中断执行线程：卡在阻塞队列 / IO 上时也能立刻醒来 */
    public void interruptThread() {
        Thread current = thread;
        if (current != null) {
            current.interrupt();
        }
    }
}

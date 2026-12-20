package com.xiaolin.domain.agent.service;

import com.xiaolin.domain.agent.model.entity.TurnEntity;
import io.reactivex.rxjava3.disposables.Disposable;

/**
 * 轮次控制服务
 *
 * <ol>
 *   <li><b>准入与生命周期</b>：同会话串行、取消编排、中止后可续跑；</li>
 *   <li><b>取消信号广播</b>：把「这一轮要不要停」告诉领域层工具、终端等待循环与子 Agent；</li>
 *   <li><b>取消收尾</b>：把被中止轮次留下的半截会话历史回滚掉（见 {@link #rollbackToLastUserMessage}）。</li>
 * </ol>
 *
 * <pre>
 *   令牌已取消（本轮 cancel 过、尚未收尾）
 *     OR 本会话有未过期的取消标记（覆盖「令牌已收尾但子 Agent 还在跑」）
 *     OR 父会话有未过期的取消标记（子 Agent 继承父的取消）
 * </pre>
 *
 * <p>为什么需要它：
 * <ul>
 *   <li>双击发送 / 两个窗口同时提问时，ADK Session 的事件会交错，
 *       两轮 ReAct 互相污染历史，表现为「答非所问」；</li>
 *   <li>前端「停止生成」以前只是断开浏览器连接，后端线程、SSH 命令、落库都还在继续跑，
 *       而且节点链要等整条链路返回才收尾 —— 命令跑 30 秒，用户点停止后再发消息
 *       就会一直看到「会话正在生成中」。</li>
 * </ul>
 *
 * <p>取消做三件事，缺一不可（见 {@link TurnEntity}）：
 * 标记 → 断流（dispose） → 中断线程（interrupt）；随后立刻让出运行槽。
 *
 * <p>子 Agent 用独立的 ADK 会话 id（{@code subagent-xxx}），
 * 通过 {@link #linkChild} 登记父子关系，父会话取消时子 Agent 也能立刻停。
 * 取消标记带时间戳、按内部 TTL 自然过期，而不是靠「清父即清子」回收：
 * 父轮次结束得很快（取消 → 事件流断 → 节点收尾 → end()），
 * 而子 Agent 里正在等的命令每 100ms 才查一次标记——
 * 如果收尾时顺手把子标记清了，那条命令就会「复活」并一直跑到超时，
 * 用户看到的就是「点了停止，服务器上还在跑」。
 *
 * <p>状态只保存在内存里：多副本部署时需要在网关层做会话粘滞，
 * 与当前终端会话、ADK Session 的约束保持一致。
 *
 * <p>历史上「注册表」放在 case 层、「取消信号」是领域层的静态工具类：
 * case 层是「用例编排」却持有跨请求的会话态，领域层工具反而要去调 case 层的类。
 * 现在合并下沉为单个领域服务，case 只依赖接口。
 *
 * @author xiaolin
 */
public interface ITurnControlService {

    // ------------------------------------------------------------------
    // 准入与生命周期
    // ------------------------------------------------------------------

    /**
     * 开始一轮对话。
     *
     * <p>若该会话已有一轮在跑且尚未取消，返回 null（调用方应直接回「正在生成中」）；
     * 若上一轮已被取消但线程还在收尾，则抢占运行槽——用户点完停止就该能立刻继续提问。
     *
     * @param sessionId 会话 ID
     * @return 本轮令牌；null 表示该会话正在生成
     */
    TurnEntity begin(String sessionId);

    /**
     * 请求取消本轮对话：立刻停工具、断流、中断线程，并记录「可继续」标记。
     *
     * @param sessionId 会话 ID
     * @return true 表示确实有正在进行的对话被取消（幂等：重复调用返回 true）
     */
    boolean cancel(String sessionId);

    /**
     * 把事件流订阅绑到当前轮次上（节点里拿不到令牌，按 sessionId 绑）。
     *
     * <p>先取消后绑定的竞态由 {@link TurnEntity#bindSubscriber} 处理：绑定那一刻就 dispose。
     *
     * @param sessionId  会话 ID
     * @param disposable ADK 事件流订阅
     */
    void bindSubscriber(String sessionId, Disposable disposable);

    /**
     * 该会话的当前轮次是否已被取消。
     *
     * <p>判定链：令牌已取消 → 本会话有未过期标记 → 父会话有未过期标记，任一命中即 true。
     * 第三条让子 Agent 不必自己维护状态就能跟着父会话停下。
     *
     * @param sessionId 会话 ID
     * @return true 表示应立即停止动作
     */
    boolean isCancelled(String sessionId);

    /**
     * 本轮是否仍在执行。
     *
     * @param sessionId 会话 ID
     * @return true 表示运行槽被占用
     */
    boolean isRunning(String sessionId);

    /**
     * 结束本轮：只有「当前槽仍然是自己」时才移除，
     * 避免被抢占的旧线程把新一轮的运行槽一起清掉。
     *
     * <p>只清本会话的标记，<b>不</b>连带清子会话：子 Agent 里正在等的命令可能还没察觉到取消，
     * 子标记留到 TTL 过期即可。
     *
     * @param turn 本轮令牌
     */
    void end(TurnEntity turn);

    /**
     * 彻底清理某个会话的全部内存运行态（登出 / 切换账号时调用）。
     *
     * <p>与 {@link #cancel(String)} 的区别：取消只是让当前轮停下来并留下「可继续」标记，
     * 登出意味着这个账号的运行态整体退场，运行槽、取消标记、中止记录、子会话映射都要清掉，
     * 不能把「上一账号的半截中断状态」留给下一个登录的账号。
     *
     * @param sessionId 会话 ID
     */
    void releaseSession(String sessionId);

    // ------------------------------------------------------------------
    // 中止 / 续跑
    // ------------------------------------------------------------------

    /**
     * 该会话是否有「被中止、还没续上」的一轮。
     *
     * <p>用户中止后说「继续」时，据此在提示词里补一句「上一轮被中止，请从中断处继续」，
     * 否则模型看到半截历史，很容易从头重来。
     *
     * @param sessionId    会话 ID
     * @param withinMillis 只看这段时间内的中止记录
     * @return true 表示存在可续跑的中止记录
     */
    boolean hasInterruption(String sessionId, long withinMillis);

    /** 消费掉「可继续」标记（续上之后就不该再提示） */
    void clearInterruption(String sessionId);

    /**
     * 记录「被中止时正在做什么」。
     *
     * <p>历史会被回滚到用户提问那一刻，模型看不到上一轮做了什么，
     * 所以要把「停在哪一步」用一句话补给它，接续才有意义。
     *
     * @param sessionId 会话 ID
     * @param step      人类可读的一步，例如 {@code sshChangeAgent → executeCommand}
     */
    void recordInterruptionStep(String sessionId, String step);

    /**
     * 取「被中止时正在做什么」。
     *
     * @param sessionId 会话 ID
     * @return 记录的一步；没有则返回空串
     */
    String interruptionStep(String sessionId);

    // ------------------------------------------------------------------
    // 子 Agent 关联
    // ------------------------------------------------------------------

    /**
     * 登记子会话与父会话的归属关系（子 Agent 派发前调用）。
     *
     * <p>若父会话此刻已是取消态，子会话一登记就直接是取消态，不必等下一次轮询。
     *
     * @param childSessionId  子会话 ID（ADK 的 {@code subagent-xxx}）
     * @param parentSessionId 父会话 ID
     */
    void linkChild(String childSessionId, String parentSessionId);

    /**
     * 子会话跑完后解绑父映射，避免映射表无限增长。
     *
     * <p>同样<b>不</b>清子会话的取消标记：子 Agent 的事件流被 dispose 时，
     * 它内部正在执行的 {@code executeCommand} 可能还在终端等待循环里，
     * 标记一清，等待循环就会认为「没取消」，被停掉的命令会继续跑到超时。
     *
     * @param childSessionId 子会话 ID
     */
    void unlinkChild(String childSessionId);

    // ------------------------------------------------------------------
    // 会话历史回滚（取消后的收尾）
    // ------------------------------------------------------------------

    /**
     * 把会话历史回滚到「最后一个 user 事件」之后，删掉这一轮的半截内容。
     *
     * <p>为什么归轮次控制管：回滚的语义就是「把这一轮撤掉」——用户取消后，
     * 会话里会留下一条带 {@code tool_calls} 却没有 {@code function_response} 的助手消息，
     * 下一轮请求按它拼装会直接 400（{@code tool_calls must be followed by tool messages}）。
     * 回滚成「历史回到提问那一刻」，用户接着说「继续」才拿得到干净上下文。
     *
     * <p>实现方式：会话存储本身就是轮次域自己的（{@code TurnSessionService}），
     * 回滚直接作用在自有事件上，不引用、也不依赖任何其它领域层的能力。
     * 装配层（Runner 构建）只按 ADK 的 {@code BaseSessionService} 接口使用它。
     *
     * @param appName   应用名
     * @param userId    用户 ID
     * @param sessionId 会话 ID
     * @return 删除的事件数（0 = 历史本来就是干净的）；
     *         <b>负数 = 回滚执行失败</b>，调用方应退化为「补齐已取消的 function_response」
     */
    int rollbackToLastUserMessage(String appName, String userId, String sessionId);
}

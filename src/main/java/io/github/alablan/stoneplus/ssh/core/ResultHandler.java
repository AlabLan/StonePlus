package io.github.alablan.stoneplus.ssh.core;

import java.util.List;

/**
 * Operation 结果处理器 - 业务侧 SPI.
 * <p>
 * 业务写库副作用 (e.g. {@code hostService.markVerified / markFailed}) 都收敛到 ResultHandler,
 * Pipeline 只负责分发, Task 只负责 SSH 执行.
 * <p>
 * 调用约定:
 * <pre>{@code
 * for (TaskOutcome outcome : outcomes) {
 *     if (outcome.result().success()) {
 *         op.resultHandler().onSuccess(outcome, config);
 *     } else {
 *         op.resultHandler().onFailure(outcome, config);
 *     }
 * }
 * }</pre>
 * <p>
 * 事务边界: ResultHandler 实现内调用的 Service 方法应自带 {@code @Transactional}.
 * Pipeline 端不做事务包裹 — 每个 outcome 独立事务, 单条失败不影响其他.
 * Pipeline 同时捕获并 warn handler 异常 (不重抛), 避免坏 handler 拖垮整批任务.
 *
 * @param <C> SshOperationConfig 子类
 * @author Yanglf
 * @see SshOperation#resultHandler()
 */
public interface ResultHandler<C extends SshOperationConfig> {

    /**
     * 单任务成功回调.
     * <p>
     * 默认空实现 — Operation 若不关心成功路径, 可不 override.
     *
     * @param outcome 任务结果 (含 result.data, 可携带业务侧需要的数据)
     * @param config  Operation 配置
     */
    default void onSuccess(TaskOutcome outcome, C config) {
    }

    /**
     * 单任务失败回调 (含 {@code SshTask.execute} 抛异常 / 返回 fail / 连接失败三种情况).
     * <p>
     * 默认空实现.
     *
     * @param outcome 任务结果 ({@code result.failureReason} + {@code result.category}
     *                携带失败信息)
     * @param config  Operation 配置
     */
    default void onFailure(TaskOutcome outcome, C config) {
    }

    /**
     * 批量分发一批 outcome (并行写库 opt-in 入口, 2026-11-19).
     * <p>
     * 仅当 {@link SshOperation#parallelResultDispatch()} 返回 true 时由 Pipeline 调用,
     * 一次传入单 task 的全部 outcome. 默认实现是逐条调 {@link #onSuccess}/{@code onFailure},
     * 与旧行为等价 — 不 override 的 handler 即使 op 开了并行也不改变写库语义.
     * <p>
     * <b>实现约定</b>: override 可并行提交写库, 但必须 <b>join 等待全部完成</b> 后返回
     * (Pipeline 返回后会立即让 ItemWriter 读业务态做 compact 判定, 未写完会读到旧状态);
     * 单条异常必须 catch 隔离 (不能让一条失败中断其他); 每 outcome 独立事务.
     *
     * @param outcomes 该 task 的全部 outcome (含成功/失败, 顺序与提交顺序一致)
     * @param config   Operation 配置
     */
    default void dispatch(List<TaskOutcome> outcomes, C config) {
        for (TaskOutcome outcome : outcomes) {
            if (outcome.result().success()) {
                onSuccess(outcome, config);
            } else {
                onFailure(outcome, config);
            }
        }
    }
}
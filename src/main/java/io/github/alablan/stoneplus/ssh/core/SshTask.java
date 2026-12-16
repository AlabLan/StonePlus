package io.github.alablan.stoneplus.ssh.core;

/**
 * SSH 单任务 - 一次原子操作.
 * <p>
 * 设计模式: Command. 面向 {@link SshConnection} 操作, 不感知连接来源, 由
 * {@link SshTaskPipeline} 串行/组合调用.
 * <p>
 * 业务写回统一走 {@link ResultHandler#onFailure(TaskOutcome, SshOperationConfig)},
 * Pipeline 在每个 outcome 完成后调度 ResultHandler; Task 只负责 exec + 解析, 不写库.
 *
 * @author Yanglf
 */
public interface SshTask {

    /** 任务针对的主机账号 */
    HostIdentity identity();

    /** 任务执行, 必须返回 {@link TaskResult} */
    TaskResult execute(SshConnection connection);

    /** 任务名, 用于日志和统计 */
    default String name() {
        return getClass().getSimpleName();
    }

    /**
     * 业务标识, 由 Operation 在 createTask 时填入。
     * <p>
     * 语义由 {@code task.op_name} 决定, 典型值:
     * <ul>
     *   <li>checkSsh → accountId</li>
     *   <li>collectHostInfo → hostId</li>
     * </ul>
     * 默认返回 {@code null} (无业务标识). 框架 {@link io.github.alablan.stoneplus.task.worker.GenericTaskWorker}
     * 写入 {@code task_item.target_id} 字段, 用于反查 "最近一次任务覆盖".
     * <p>
     * 重要: 即使 {@code doExecute} 抛异常, {@link AbstractSshTask} 的 fallback
     * 路径也会读 {@code targetId()} 透传给 {@code TaskResult.fail}, 保证
     * 异常场景下反查也能命中.
     */
    default String targetId() {
        return null;
    }
}

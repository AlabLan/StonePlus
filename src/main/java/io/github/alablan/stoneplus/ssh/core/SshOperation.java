package io.github.alablan.stoneplus.ssh.core;

import java.util.List;

/**
 * SSH 批处理操作 - Strategy 接口.
 * <p>
 * 一次 Operation 代表对一组 (ip, user) 执行相同动作, 例如:
 * <ul>
 *     <li>{@code ResetPasswordOperation} - 对一批主机重置密码</li>
 *     <li>{@code ChangePasswordOperation} - 对一批主机修改密码</li>
 *     <li>{@code CheckSshOperation} - 对一批主机做连通性检查</li>
 *     <li>{@code FileUploadOperation} - 上传文件到一批主机</li>
 * </ul>
 * <p>
 * 框架通过 {@link SshOperationRegistry} 自动发现所有 {@code @Component} 实现的 SshOperation.
 * <p>
 * 泛型:
 * <ul>
 *     <li>{@code C} - 操作参数类型 (OperationConfig 子类)</li>
 *     <li>{@code R} - 操作结果类型 (OperationSummary 子类)</li>
 * </ul>
 *
 * @param <C> 操作配置类型
 * @param <R> 操作汇总类型
 * @author Yanglf
 */
public interface SshOperation<C extends SshOperationConfig, R extends OperationSummary> {

    /** 操作唯一名 (英文), 用于注册表查找和日志 */
    String name();

    /** 操作中文描述 */
    String description();

    /** 操作配置类型, 用于 JSON 反序列化 */
    @SuppressWarnings("unused")
    Class<C> configType();

    /** 操作结果类型, 用于 JSON 序列化 */
    @SuppressWarnings("unused")
    Class<R> summaryType();

    /**
     * 业务侧目标解析器 SPI.
     * <p>
     * Pipeline 调用方:
     * <pre>{@code
     * List<HostIdentity> targets = op.targetResolver().resolve(config);
     * }</pre>
     * <p>
     * 实现: 查 DB / 取传入的 identities / 按标签筛选等. 不得修改 host.status
     * 等业务字段 — 那是 {@link ResultHandler} 的职责.
     *
     * @return 目标解析器, 不允许返回 null
     * @see TargetResolver
     */
    TargetResolver<C> targetResolver();

    /**
     * 业务侧结果处理器 SPI.
     * <p>
     * Pipeline 在每个 {@link TaskOutcome} 产出后回调:
     * <pre>{@code
     * ResultHandler<C> h = op.resultHandler();
     * if (h != null) {
     *     if (outcome.result().success()) h.onSuccess(outcome, config);
     *     else                          h.onFailure(outcome, config);
     * }
     * }</pre>
     * <p>
     * 默认 null — Operation 若仅做只读查询可不提供. 业务侧写库 (e.g.
     * {@code hostService.markVerified}) 应通过此 SPI 完成, 而非在 Task
     * 内直接 {@code hostMapper.updateById}.
     *
     * @return 结果处理器; null 表示 Operation 不做写库
     * @see ResultHandler
     */
    @SuppressWarnings("unused")
    default ResultHandler<C> resultHandler() {
        return null;
    }

    /**
     * Op 自定义 item 落库 SPI.
     * <p>
     * Worker 执行完 Pipeline 后调用, 替代原来的通用 writeItems().
     * 默认 null — 不写 item (DEMO / 只读 op).
     *
     * @return item 写入器; null 表示不写 item
     * @see TaskItemWriter
     */
    @SuppressWarnings("unused")
    default TaskItemWriter<C> itemWriter() {
        return null;
    }

    /**
     * 为单个主机创建执行任务 (旧签名, 兼容路径).
     * <p>
     * 一个 Operation 对应 N 个 SshTask (N = 主机数). 适用于 identity 天然唯一
     * 的 op (账号类); Pipeline 经 {@link #createTask(ResolvedTarget, SshOperationConfig)}
     * 默认委托调用本方法.
     */
    SshTask createTask(HostIdentity identity, C config);

    /**
     * 为单个已解析目标创建执行任务 (批量签名, 2026-09-08 SPI 扩展).
     * <p>
     * Pipeline 实际调用此方法. 默认实现委托 {@link #createTask(HostIdentity, SshOperationConfig)} ——
     * 旧 op 不 override 零改动兼容 (targetId 仍由 task 自行从 config 取, 与旧行为一致).
     * <p>
     * 需要 targetId 的 op (纳管场景: 同主机多业务对象 identity 重复) override 本方法,
     * 从 {@code target.targetId()} 取业务标识查 DB 拿 op 执行所需信息, 而非从 config.
     * 这避免 "config 持单值 serviceId 但批量解析出 N target" 的冲突.
     */
    default SshTask createTask(ResolvedTarget target, C config) {
        return createTask(target.identity(), config);
    }

    /**
     * 是否启用 TCP 预检 (两阶段校验, 2026-09-11 SPI 扩展).
     * <p>
     * 启用后 Pipeline 在提交 SSH 任务前, 先对去重后的 (ip, port) 做一轮裸 TCP 连接探测
     * (3s 超时, 失败重试 1 次). 探测不可达的主机, 其全部目标不提交 SSH 任务, 直接以
     * {@link FailureCategory#CONNECT_TIMEOUT} / {@link FailureCategory#NETWORK_ERROR}
     * 快速失败 — 省掉每目标 10s 的 JSch 连接超时等待.
     * <p>
     * 语义依据: 传输层可达性是主机属性而非账号属性, 同主机所有目标共享同一预检结论.
     * <p>
     * 默认 false — 现有 op 零改动, 行为与扩展前完全一致. 账号类批量 op
     * (checkSsh / getExpireTime / resetExpiry) override 返回 true.
     */
    default boolean tcpPrecheck() {
        return false;
    }

    /**
     * 是否按主机 (ip, port) 轮转重排提交顺序 — 打散同主机目标, 避开 sshd MaxStartups.
     * <p>
     * 批量 op 的目标若按 DB 顺序提交, 同一台主机的多个目标会连排在一起; 100 并发下
     * 同主机瞬时连接数可能逼近 sshd 的默认未认证窗口 ({@code MaxStartups 10:30:100}),
     * 触发随机断连 (尤其探活这类"同主机多业务对象"的纳管场景: 一台机器上十几个进程).
     * 开启后 Pipeline 在提交前把目标按 (ip, port) 分组、组间轮转重排 (每波各取一个),
     * 同 IP 并发降到 ~2 (组数 ≥ 并发时 ~1).
     * <p>
     * <b>默认 true — 所有 op 默认启用</b>: 该重排只改提交顺序, 不改 identity / targetId /
     * 结果归属, 对单目标 op (每主机仅一个目标) 行为完全不变, 属无害的保守保护.
     * 个别 op 若有必须保持 DB 提交顺序的语义 (极少), override 返回 false 即可 opt-out.
     * <p>
     * 注: 这是排序启发式而非硬性并发闸 — 极端情况 (慢主机占住线程) 同 IP 并发仍可能
     * 短暂 >2. 需硬性上限的场景应另设 per-host 信号量.
     */
    default boolean interleaveByHost() {
        return true;
    }

    /**
     * 是否启用结果并行分发 (2026-11-19 SPI 扩展).
     * <p>
     * 默认 false — 现有 op 全部走 Pipeline 逐条 dispatch (完成即写), 行为与扩展前一致.
     * <p>
     * 开启后 Pipeline 不再逐条调 {@link ResultHandler#onSuccess}/{@code onFailure},
     * 而是把单 task 的全部 outcome 攒起来, 在汇总前一次性交给
     * {@link ResultHandler#dispatch(List, SshOperationConfig)}. 适合"单 task 海量目标、
     * 每目标写库是一次独立事务"的 op (典型: 定时探活 947 个纳管, 每目标一次
     * {@code applyHealthCheckAlive} 独立事务 — 逐条串行 ~23s, 并行可压到数秒).
     * <p>
     * <b>前置条件</b>: 各 outcome 必须写不同行 (无乐观锁竞争), 且 handler 的写库方法
     * 自带 {@code @Transactional}、单条失败不影响其他. 探活满足 (每纳管一行); 账号类
     * 同主机多账号写 host 表可能竞争, 不要开.
     *
     * @see ResultHandler#dispatch(List, SshOperationConfig)
     */
    default boolean parallelResultDispatch() {
        return false;
    }

    /**
     * 单目标执行耗时预算 (ms), 供提交侧派生 {@code task.timeout_sec} 使用.
     * <p>
     * 取值 = 该 op 单目标的现实最坏耗时: JSch 连接 10s + 认证读 10s + 全部命令 exec 超时之和.
     * 这是估算参数 (安全网预算), 不是运行时强制 — 运行时封顶由 JSch 自带超时承担.
     * <p>
     * 默认 30s (覆盖单命令 op); 多命令串行的 op (如 resetExpiry 的 listSudo+chage+chpasswd
     * 三条 15s) override 为自身上限.
     */
    default long perItemBudgetMillis() {
        return 30_000;
    }

    /**
     * 该 op 的失败任务是否允许 retry (2026-09-17 SPI 扩展).
     * <p>
     * 默认 true —— 现有 op 全部是"幂等或至少重放无害"的只读/状态收敛类操作
     * (checkSsh / getExpireTime / resetExpiry / collectHostInfo / process* / systemd*
     * 的重试都是"再跑一遍当前状态"), 行为与扩展前完全一致.
     * <p>
     * override 返回 false 的典型场景: {@code changePassword} ——
     * {@link io.github.alablan.stoneplus.task.service.impl.TaskServiceImpl#retry} 原样复制
     * {@code task.config_json}, 而改密的 config 里带的是当次要设置的新密码; 重试等于
     * <b>把旧密码再设一遍</b> (用户以为在"重试失败的那次", 实际回滚了后来手工改成的密码).
     * <p>
     * 由 {@code TaskServiceImpl.retry} 经 {@link SshOperationRegistry} 反查本方法判定,
     * 因此业务侧不需要在 task 层硬编码 op 名字符串 (op 名单一真相源仍是 {@link #name()}).
     */
    default boolean retryable() {
        return true;
    }

    /**
     * 汇总所有任务的执行结果.
     * <p>
     * 默认实现: 返回一个仅包含 outcomes 的基础 {@link OperationSummary}.
     * 需要携带业务字段 (如 ResetPasswordSummary) 的 Operation 自行 override.
     * <p>
     * 入参是 {@code List<TaskOutcome>}: 业务字段访问走 {@code o.result().xxx},
     * 时间字段走 {@code o.elapsed() / o.startTime() / o.endTime()}.
     */
    default R aggregate(List<TaskOutcome> outcomes, C config, OperationContext context) {
        @SuppressWarnings("unchecked")
        R summary = (R) new OperationSummary() {};
        summary.setTaskResults(outcomes);
        return summary;
    }
}

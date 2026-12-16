package io.github.alablan.stoneplus.ssh.core;

import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Operation 汇总基类.
 * <p>
 * 所有 Operation 的执行结果汇总继承此类. 提供:
 * <ul>
 *     <li>任务级结果 {@link #outcomes} (List&lt;{@link TaskOutcome}&gt;)</li>
 *     <li>聚合统计 (成功/失败/总数)</li>
 *     <li>耗时统计</li>
 *     <li>告警消息构建</li>
 * </ul>
 * <p>
 * 时间信息统一从 outcome 派生: 调用方访问 result 业务字段用 {@code o.result().xxx},
 * 访问时间字段用 {@code o.elapsed() / o.startTime() / o.endTime()}.
 *
 * @author Yanglf
 */
public abstract class OperationSummary implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 所有单任务结果 (含 timing) */
    protected List<TaskOutcome> outcomes;

    /** 触发上下文 */
    protected OperationContext context;

    /** 开始时间 (整个 Operation 粒度, 不是单 task 粒度) */
    protected Instant startTime;

    /** 结束时间 (整个 Operation 粒度, 不是单 task 粒度) */
    protected Instant endTime;

    public List<TaskOutcome> getTaskResults() {
        return outcomes;
    }

    public void setTaskResults(List<TaskOutcome> outcomes) {
        this.outcomes = outcomes;
    }

    public OperationContext getContext() {
        return context;
    }

    public void setContext(OperationContext context) {
        this.context = context;
    }

    public Instant getStartTime() {
        return startTime;
    }

    public void setStartTime(Instant startTime) {
        this.startTime = startTime;
    }

    public Instant getEndTime() {
        return endTime;
    }

    public void setEndTime(Instant endTime) {
        this.endTime = endTime;
    }

    // ============== 聚合方法 ==============

    public int total() {
        return outcomes == null ? 0 : outcomes.size();
    }

    public long successCount() {
        return outcomes == null ? 0 : outcomes.stream().filter(o -> o.result().success()).count();
    }

    public long failedCount() {
        return total() - successCount();
    }

    public boolean allSuccess() {
        return total() > 0 && failedCount() == 0;
    }

    public boolean anyFailed() {
        return failedCount() > 0;
    }

    /** 整个 Operation 耗时 (从 summary.startTime 到 endTime) */
    public Duration totalElapsed() {
        if (startTime == null || endTime == null) return Duration.ZERO;
        return Duration.between(startTime, endTime);
    }

    /** 单 task 耗时累加 (Pipeline 端逐个 task 的 elapsed 之和) */
    public Duration perTaskTotalElapsed() {
        if (outcomes == null) return Duration.ZERO;
        return outcomes.stream()
                .map(TaskOutcome::elapsed)
                .reduce(Duration.ZERO, Duration::plus);
    }

    public List<TaskOutcome> failedOutcomes() {
        return outcomes == null ? List.of()
                : outcomes.stream().filter(o -> !o.result().success()).toList();
    }

    public List<TaskOutcome> successOutcomes() {
        return outcomes == null ? List.of()
                : outcomes.stream().filter(o -> o.result().success()).toList();
    }

    /** 返回失败 outcome 的 result 列表. 后续可考虑改用 {@link #failedOutcomes} 直接拿 timing. */
    public List<TaskResult> failedItems() {
        return failedOutcomes().stream().map(TaskOutcome::result).toList();
    }

    /** 返回成功 outcome 的 result 列表. 后续可考虑改用 {@link #successOutcomes} 直接拿 timing. */
    public List<TaskResult> successItems() {
        return successOutcomes().stream().map(TaskOutcome::result).toList();
    }

    public Optional<TaskOutcome> findByIpAndUser(String ip, String user) {
        if (outcomes == null) return Optional.empty();
        return outcomes.stream()
                .filter(o -> o.result().identity().ip().equals(ip)
                        && o.result().identity().user().equals(user))
                .findFirst();
    }

    /** 仅返回 result 维度, 略过 timing. */
    public TaskResult findByIpAndUserResult(String ip, String user) {
        return findByIpAndUser(ip, user).map(TaskOutcome::result).orElse(null);
    }

    /** 构造告警消息, 子类可覆盖 */
    public String buildAlarmMessage() {
        return String.format("[%s] %s成功 / %s失败 / 总计%s / 耗时%sms",
                this.getClass().getSimpleName(),
                successCount(), failedCount(), total(), totalElapsed().toMillis());
    }
}

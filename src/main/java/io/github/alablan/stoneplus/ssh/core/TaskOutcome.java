package io.github.alablan.stoneplus.ssh.core;

import java.io.Serial;
import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * 一次 SshTask 执行的"结果 + 时间"包装.
 * <p>
 * 关注点分离:
 * <ul>
 *     <li>{@link TaskResult} 描述"发生了什么" (success / failureReason / data / category).</li>
 *     <li>{@code TaskOutcome} 描述"什么时候发生", 把 startTime / endTime / elapsed 一起带出
 *         Pipeline 给 Worker 写进 {@code task_item.elapsed_ms} / started_at / finished_at.</li>
 * </ul>
 * <p>
 * 设计要点:
 * <ul>
 *     <li>时间由 Pipeline 入口统一填, 不依赖 Operation 内部是否计时.</li>
 *     <li>成功 / 失败两条路径对称, 统一为 {@code new TaskOutcome(result, start, end)}.</li>
 *     <li>elapsed 由 startTime / endTime 派生 (无独立字段), 避免三元同步.</li>
 * </ul>
 * <p>
 * 不可变性: record 不可变, 但允许 {@code startTime / endTime} 之一为 null,
 * {@link #elapsed()} 在 null 入参时返回 {@link Duration#ZERO}. 生产路径
 * ({@code SshTaskPipeline.runSingle}) 保证两者都非 null.
 *
 * @param result    任务执行结果, 一定非 null
 * @param startTime 任务开始时间 (UTC, 由 Pipeline 入口 {@code Instant.now()} 决定); 可为 null
 * @param endTime   任务结束时间 (UTC, 由 Pipeline 出口 {@code Instant.now()} 决定); 可为 null
 * @param commandLog 命令日志 (由 {@link LoggingSshConnection} 采集); 可为 null (连接未建立时)
 *
 * @author Yanglf
 */
public record TaskOutcome(
        TaskResult result,
        Instant startTime,
        Instant endTime,
        List<CommandRecord> commandLog
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 2L;

    public TaskOutcome {
        Objects.requireNonNull(result, "result 不能为 null");
        commandLog = commandLog == null ? List.of() : List.copyOf(commandLog);
    }

    /** 兼容旧签名: 无 commandLog */
    public TaskOutcome(TaskResult result, Instant startTime, Instant endTime) {
        this(result, startTime, endTime, List.of());
    }

    /**
     * 耗时: {@code Duration.between(startTime, endTime)}.
     * <p>
     * startTime / endTime 任一为 null 时返回 {@link Duration#ZERO} (防御性兜底,
     * 生产路径不会出现此情况).
     */
    public Duration elapsed() {
        if (startTime == null || endTime == null) return Duration.ZERO;
        return Duration.between(startTime, endTime);
    }
}

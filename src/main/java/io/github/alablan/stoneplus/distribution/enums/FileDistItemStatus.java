package io.github.alablan.stoneplus.distribution.enums;

/**
 * 文件分发行状态 (SPEC_FILE_DISTRIBUTION §3.2).
 * <p>
 * INVALID = 静态校验失败或预检失败 (两种失败同池, 统一"跳过无效行"门槛);
 * PENDING = 可执行且在 DB 里排队 (准入信号量拿到前一直停在这里 — 行永远在 DB 排队,
 * 任意多任务并发都不会触发线程池拒绝).
 *
 * @author Yanglf
 */
public enum FileDistItemStatus {
    INVALID,
    PENDING,
    RUNNING,
    SUCCESS,
    SKIPPED,
    FAILED,
    CANCELLED;

    /** 是否终态 (崩溃恢复时只重置非终态行) */
    public boolean isTerminal() {
        return this == INVALID || this == SUCCESS || this == SKIPPED
                || this == FAILED || this == CANCELLED;
    }
}

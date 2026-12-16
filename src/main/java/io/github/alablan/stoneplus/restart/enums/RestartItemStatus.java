package io.github.alablan.stoneplus.restart.enums;

/**
 * 重启行状态 (restart_item.status, SPEC_RESTART §3.2).
 * <p>
 * 行执行器单写者模型 (镜像 {@code ReleaseItem}): 终态一次性写 command_log /
 * duration_ms 等收尾列. 无 DISTRIBUTED 静止态 (无分发段).
 *
 * @author Yanglf
 */
public enum RestartItemStatus {
    PENDING,
    RUNNING,
    SUCCESS,
    FAILED,
    SKIPPED,
    CANCELLED;

    /** 是否终态 (崩溃恢复时只重置非终态行) */
    public boolean isTerminal() {
        return this == SUCCESS || this == FAILED || this == SKIPPED || this == CANCELLED;
    }
}

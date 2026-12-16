package io.github.alablan.stoneplus.restart.enums;

/**
 * 重启批次状态 (restart_batch.status, SPEC_RESTART §3.1).
 * <p>
 * {@link #SKIPPED} = 取消时未跑到的整批. 批间无闸门 (单元间并行推进),
 * 对齐发版 2026-11-25 简化后的语义.
 *
 * @author Yanglf
 */
public enum RestartBatchStatus {
    PENDING,
    RUNNING,
    DONE,
    FAILED,
    SKIPPED;

    /** 是否终态 (崩溃恢复时只重置非终态批) */
    public boolean isTerminal() {
        return this == DONE || this == FAILED || this == SKIPPED;
    }
}

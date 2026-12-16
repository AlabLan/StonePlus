package io.github.alablan.stoneplus.release.enums;

/**
 * 批次状态 (release_batch.status, SPEC_RELEASE_ROLLBACK §6.1).
 * <p>
 * {@link #SKIPPED} = 取消时未跑到的整批. 批间无闸门 (单元间并行推进,
 * 2026-11-25 简化删除 MANUAL gate).
 *
 * @author Yanglf
 */
public enum ReleaseBatchStatus {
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

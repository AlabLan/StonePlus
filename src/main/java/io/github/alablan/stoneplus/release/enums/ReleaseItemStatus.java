package io.github.alablan.stoneplus.release.enums;

/**
 * 实例行状态 (release_item.status, SPEC_RELEASE_ROLLBACK_V2 §2.3).
 * <p>
 * v2 两阶段: DISTRIBUTED = 分发完成待重启的静止态 (TRANSFER 成功后置位;
 * 重启开始回 RUNNING)。行执行器单写者模型 (镜像 {@code FileDistItem}):
 * 无乐观锁需求, 终态一次性写 command_log / duration_ms 等收尾列.
 *
 * @author Yanglf
 */
public enum ReleaseItemStatus {
    PENDING,
    RUNNING,
    /** 分发完成待重启 (静止态; 重启开始时回 RUNNING) */
    DISTRIBUTED,
    SUCCESS,
    FAILED,
    SKIPPED,
    CANCELLED;

    /** 是否终态 (崩溃恢复时只重置非终态行; SUCCESS 行是版本账本 I4 的派生源) */
    public boolean isTerminal() {
        return this == SUCCESS || this == FAILED || this == SKIPPED || this == CANCELLED;
    }
}

package io.github.alablan.stoneplus.release.enums;

/**
 * 发布单状态 (release_task.status, SPEC_RELEASE_ROLLBACK_V2 §5.1).
 * <p>
 * v2 两阶段: 创建即冻结 (DRAFT) → 用户点「分发文件」(CAS DRAFT→DISTRIBUTING,
 * 全部行 TRANSFER 终态后 → DISTRIBUTED 或失败回 DRAFT) → 用户点「开始重启」
 * (CAS DISTRIBUTED→RESTARTING) → 批循环 → 终态.
 * v1 的 PENDING/RUNNING 合并为 DISTRIBUTING/RESTARTING 两段 (无 Worker 认领).
 * 无停等态: 批内失败直接落终态 (PARTIAL/FAILED, 爆炸半径由滚动 break 收敛到
 * 单台), 失败处置 = 回滚或重建发布单 (2026-11-25 简化拍板, 删 PAUSE/WAIT_GATE).
 *
 * @author Yanglf
 */
public enum ReleaseTaskStatus {
    DRAFT,
    DISTRIBUTING,
    DISTRIBUTED,
    RESTARTING,
    SUCCESS,
    PARTIAL,
    FAILED,
    CANCELLED;

    /** 是否终态 (终态单不可取消/分发/重启, 仅可删除或被回滚单回填 rolled_back_by) */
    public boolean isTerminal() {
        return this == SUCCESS || this == PARTIAL || this == FAILED || this == CANCELLED;
    }

    /** 是否在途 (I3 在途互斥集合: 分发段 + 重启段) */
    public boolean isActive() {
        return this == DISTRIBUTING || this == DISTRIBUTED || this == RESTARTING;
    }

    /** 是否执行中 (协调者在跑) */
    public boolean isDispatching() {
        return this == DISTRIBUTING || this == RESTARTING;
    }
}

package io.github.alablan.stoneplus.restart.enums;

/**
 * 重启单状态 (restart_task.status, SPEC_RESTART §3.1) — 单段模型.
 * <p>
 * 与发布单两段式不同: 重启单没有分发段, 创建即冻结 (DRAFT) → 用户点「开始重启」
 * (CAS DRAFT→RUNNING) → 批循环 → 终态. 无停等态 (对齐发版 2026-11-25 简化):
 * 批内失败直接落终态 (PARTIAL/FAILED, 爆炸半径由滚动 break 收敛到单台).
 *
 * @author Yanglf
 */
public enum RestartTaskStatus {
    DRAFT,
    RUNNING,
    SUCCESS,
    PARTIAL,
    FAILED,
    CANCELLED;

    /** 是否终态 (终态单不可取消/重启, 仅可删除) */
    public boolean isTerminal() {
        return this == SUCCESS || this == PARTIAL || this == FAILED || this == CANCELLED;
    }

    /** 是否在途 (I3-R 在途互斥集合) */
    public boolean isActive() {
        return this == RUNNING;
    }
}

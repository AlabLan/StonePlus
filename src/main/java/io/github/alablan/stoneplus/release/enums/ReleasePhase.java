package io.github.alablan.stoneplus.release.enums;

/**
 * 发布单当前相位 (release_task.current_phase, SPEC_RELEASE_ROLLBACK_V2 §2.2).
 * <p>
 * 两阶段列表筛选与详情页总进度带的数据源; DISTRIBUTED 单保留最后相位
 * (停在 DISTRIBUTION 与 RESTART 之间, phase 记 DISTRIBUTION — 分发已完成、
 * 重启未开始).
 *
 * @author Yanglf
 */
public enum ReleasePhase {
    /** 分发段 (DRAFT→DISTRIBUTING→DISTRIBUTED) */
    DISTRIBUTION,
    /** 重启段 (RESTARTING→终态) */
    RESTART
}

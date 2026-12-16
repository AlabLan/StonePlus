package io.github.alablan.stoneplus.restart.enums;

/**
 * 重启行执行阶段 (restart_item.stage / fail_stage / stage_states_json,
 * SPEC_RESTART §4) — 发版重启段的后三段: STOP → START → VERIFY.
 * <p>
 * 与 {@code ReleaseItemStage} 的 STOP/START/VERIFY 同名同义 (枚举名按
 * name() 对齐, 便于复用 release 域结局映射与失败信号); BACKUP/REPLACE/
 * RESOLVE/TRANSFER 是发版专属, 本域不出现 — 重启不动远端任何文件.
 *
 * @author Yanglf
 */
public enum RestartItemStage {
    /** 优雅/强杀停止 (ProcessStopSupport; 六态非 {STOPPED, ALREADY_DEAD} → 行失败) */
    STOP,
    /** 启动 (ProcessStartSupport; START_PRE_MATCH_READY → FAILED, D13) */
    START,
    /** 探活验证 (probe ×N 连续 ALIVE → SUCCESS) */
    VERIFY;
}

package io.github.alablan.stoneplus.release.enums;

import java.util.Set;

/**
 * 行执行阶段 (release_item.stage / fail_stage / stage_states_json,
 * SPEC_RELEASE_ROLLBACK_V2 §4.2/§5).
 * <p>
 * 两段管线: 分发段 RESOLVE→TRANSFER (服务不中断, 可提前点);
 * 重启段 STOP→BACKUP→REPLACE→START→VERIFY (服务不可用窗口).
 * RUNNING 期间 {@code stage} 展示"当前走到哪一步", {@code fail_stage} 记录失败阶段
 * (回滚候选判定 §7: fail_stage ≥ REPLACE 即已动文件 → 可回滚).
 *
 * @author Yanglf
 */
public enum ReleaseItemStage {
    /** 终解析: 逐文件解析 targetDir + pattern 命中清单 + 验账比对 (RESTORE_MANIFEST 在此校验备份齐备) */
    RESOLVE,
    /** 逐文件传输 (tmp 落地 + 目标机 sha256sum 对库中指纹) */
    TRANSFER,
    /** 优雅停止 (ProcessStopSupport; 停止未验证绝不进入落位 — 红线 I6) */
    STOP,
    /** 备份 (逐文件 cp -p 原名记 backup_manifest_json, 与制品名解耦 — D8) */
    BACKUP,
    /** 落位 (逐文件 mv tmp → 目标名; 多文件失败走 I12 行内补偿) */
    REPLACE,
    /** 启动 (ProcessStartSupport; START_PRE_MATCH_READY → FAILED, D13) */
    START,
    /** 探活验证 (probe ×N 连续 ALIVE → SUCCESS, 写 to_version 生效) */
    VERIFY;

    /** 是否分发段 (RESOLVE/TRANSFER; 崩溃恢复按段复位 §5.2) */
    public boolean isDistribution() {
        return this == RESOLVE || this == TRANSFER;
    }

    /** 是否重启段 (STOP..VERIFY) */
    public boolean isRestart() {
        return this == STOP || this == BACKUP || this == REPLACE || this == START || this == VERIFY;
    }

    /** 已触碰目标文件的阶段 (机械回放候选判定: fail_stage ∈ 本集合 = 目标文件已动) */
    public static final Set<ReleaseItemStage> FILE_TOUCHED_STAGES =
            Set.of(REPLACE, START, VERIFY);
}

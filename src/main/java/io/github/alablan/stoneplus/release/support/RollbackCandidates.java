package io.github.alablan.stoneplus.release.support;

import io.github.alablan.stoneplus.release.enums.ReleaseItemStage;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStatus;

import java.util.List;

/**
 * 回滚候选判定纯函数 — 机械回放语义 (v2 2026-11-27 重写)。
 *
 * <h2>判定模型</h2>
 * 回滚 = 按源行的两份账本逆放「本次发版触碰过的全部文件」:
 * <ul>
 *     <li>{@code backup_manifest_json} — 被覆盖的旧文件 (cp -p bakPath → 原名恢复);</li>
 *     <li>{@code after_snapshot_json} — 本次落位的新文件
 *     (name ∉ manifest names → 删除; 版本改名的新文件与纯新增都在这里)。</li>
 * </ul>
 * 名字来自账本而非制品包 — 与包内文件命名无关, 多文件天然支持。
 *
 * <h2>行级候选判定</h2>
 * <pre>
 * SUCCESS                          → 候选 (manifest 或 after_snapshot 至少一者非空)
 * FAILED 且 fail_stage ∈ {REPLACE, START, VERIFY} → 候选 (尽力回放, 已恢复文件幂等无害)
 * FAILED 且 fail_stage ∈ {RESOLVE, TRANSFER, STOP, BACKUP} → 排除
 *   (RESOLVE/TRANSFER/STOP = 文件未动, I6 红线;
 *    BACKUP = 只 cp 到备份根, 目标文件未动, 无需回滚)
 * FAILED 且 fail_stage = NULL → 排除 (未进入任何阶段即中断)
 * SKIPPED / CANCELLED / PENDING / RUNNING / DISTRIBUTED → 排除
 * </pre>
 * SUCCESS 行两账皆空 (直改型: 未备份未落位) → 不可回滚 (无账可逆放)。
 *
 * @author Yanglf
 */
public final class RollbackCandidates {

    private RollbackCandidates() {
    }

    /** 单行回滚结论 */
    public enum RollbackMethod {
        /** 机械回放: 按 backup_manifest + after_snapshot 逆放本次发版触碰的文件 */
        RESTORE_MANIFEST,
        /** 不可回滚 */
        NONE
    }

    /** 单行判定输出: rollbackable=false 时 method=NONE, reason 给确认页点名文案 */
    public record RollbackDecision(boolean rollbackable, RollbackMethod method, String reason) {

        public static RollbackDecision candidate() {
            return new RollbackDecision(true, RollbackMethod.RESTORE_MANIFEST, null);
        }

        public static RollbackDecision excluded(String reason) {
            return new RollbackDecision(false, RollbackMethod.NONE, reason);
        }
    }

    /**
     * 判定一行是否回滚候选。
     *
     * @param status           行状态 (release_item.status)
     * @param failStage        失败阶段 (fail_stage; 非 FAILED 行传 null)
     * @param hasLedger        本次发版触碰过文件 (backup_manifest_json 或
     *                         after_snapshot_json 至少一者非空)
     */
    public static RollbackDecision decide(ReleaseItemStatus status, ReleaseItemStage failStage,
                                          boolean hasLedger) {
        if (!isCandidateRow(status, failStage)) {
            return RollbackDecision.excluded(excludeReason(status, failStage));
        }
        if (hasLedger) {
            return RollbackDecision.candidate();
        }
        return RollbackDecision.excluded("本次发版无文件账本记录 (未触碰任何文件), 无可回放内容");
    }

    /** 状态/失败阶段分界 (文件是否已动) */
    public static boolean isCandidateRow(ReleaseItemStatus status, ReleaseItemStage failStage) {
        if (status == ReleaseItemStatus.SUCCESS) {
            return true;
        }
        if (status == ReleaseItemStatus.FAILED) {
            // 已动文件的分界 = REPLACE 起 (BACKUP 只写备份根, 目标文件未动 — I6)
            return failStage == ReleaseItemStage.REPLACE
                    || failStage == ReleaseItemStage.START || failStage == ReleaseItemStage.VERIFY;
        }
        return false;
    }

    /** 批量: 有任一候选行? (回滚入口按钮态 / 30_168 前置判定) */
    public static boolean anyRollbackable(List<RollbackDecision> decisions) {
        return decisions != null && decisions.stream().anyMatch(RollbackDecision::rollbackable);
    }

    private static String excludeReason(ReleaseItemStatus status, ReleaseItemStage failStage) {
        return switch (status) {
            case SUCCESS -> "不可达分支"; // isCandidateRow 已放行, 防御性兜底
            case FAILED -> switch (failStage) {
                case RESOLVE, TRANSFER, STOP -> "失败于文件触碰前 (" + failStage + "), 无需回滚";
                case BACKUP -> "失败于备份阶段, 目标文件未触碰, 无需回滚";
                case null, default -> "失败于管线开始前, 目标文件未触碰";
            };
            case PENDING -> "行尚未执行";
            case RUNNING -> "行执行中, 不在可回滚范围";
            case SKIPPED -> "行已跳过, 未做任何变更";
            case CANCELLED -> "行已取消, 未做任何变更";
            default -> "行状态不可回滚";
        };
    }
}

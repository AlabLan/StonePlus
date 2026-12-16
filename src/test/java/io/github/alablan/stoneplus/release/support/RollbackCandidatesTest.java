package io.github.alablan.stoneplus.release.support;

import io.github.alablan.stoneplus.release.enums.ReleaseItemStage;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStatus;
import io.github.alablan.stoneplus.release.support.RollbackCandidates.RollbackDecision;
import io.github.alablan.stoneplus.release.support.RollbackCandidates.RollbackMethod;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link RollbackCandidates} 单测 (机械回放语义, 2026-11-27 重写):
 * 判定输入只有 行状态 + fail_stage + 是否有账本 (manifest/after_snapshot 至少一者),
 * 与 from 制品是否有文件无关 (回滚不重传制品包)。
 *
 * @author Yanglf
 */
class RollbackCandidatesTest {

    private static RollbackDecision decide(ReleaseItemStatus status, ReleaseItemStage failStage,
                                           boolean hasLedger) {
        return RollbackCandidates.decide(status, failStage, hasLedger);
    }

    // ---- SUCCESS 全分支 ----

    @Test
    void success_withLedger_rollbackable() {
        // 有备份 manifest (覆盖型) 或 只有 after_snapshot (纯新增型) 都可回滚
        assertThat(decide(ReleaseItemStatus.SUCCESS, null, true))
                .satisfies(d -> {
                    assertThat(d.rollbackable()).isTrue();
                    assertThat(d.method()).isEqualTo(RollbackMethod.RESTORE_MANIFEST);
                });
        RollbackDecision d2 = decide(ReleaseItemStatus.SUCCESS, null, true);
        assertThat(d2.reason()).isNull();
    }

    @Test
    void success_noLedger_notRollbackable() {
        // 两账皆空 (无备份无落位 — 直改型行) → 无账可逆放
        RollbackDecision d = decide(ReleaseItemStatus.SUCCESS, null, false);
        assertThat(d.rollbackable()).isFalse();
        assertThat(d.method()).isEqualTo(RollbackMethod.NONE);
        assertThat(d.reason()).contains("账本");
    }

    // ---- FAILED: fail_stage 分界 (机械回放视角: REPLACE 起才碰目标文件) ----

    @Test
    void failed_fileTouchedStages_candidates() {
        // REPLACE/START/VERIFY = 已动目标文件 → 候选 (尽力回放)
        for (ReleaseItemStage stage : List.of(ReleaseItemStage.REPLACE,
                ReleaseItemStage.START, ReleaseItemStage.VERIFY)) {
            RollbackDecision d = decide(ReleaseItemStatus.FAILED, stage, true);
            assertThat(d.rollbackable()).as("failStage=%s", stage).isTrue();
            assertThat(d.method()).isEqualTo(RollbackMethod.RESTORE_MANIFEST);
        }
    }

    @Test
    void failed_untouchedStages_excluded() {
        // RESOLVE/TRANSFER/STOP = 文件未动 (I6 红线) → 排除;
        // BACKUP 只写备份根, 目标文件未动 → 排除 (无需回滚)
        for (ReleaseItemStage stage : List.of(ReleaseItemStage.RESOLVE, ReleaseItemStage.TRANSFER,
                ReleaseItemStage.STOP, ReleaseItemStage.BACKUP)) {
            RollbackDecision d = decide(ReleaseItemStatus.FAILED, stage, true);
            assertThat(d.rollbackable()).as("failStage=%s", stage).isFalse();
        }
    }

    @Test
    void failed_backupFailStage_reasonMentionsNoRollback() {
        RollbackDecision d = decide(ReleaseItemStatus.FAILED, ReleaseItemStage.BACKUP, true);
        assertThat(d.reason()).contains("备份阶段");
    }

    @Test
    void failed_nullFailStage_excluded() {
        assertThat(decide(ReleaseItemStatus.FAILED, null, true).rollbackable()).isFalse();
    }

    // ---- 非终态行排除 ----

    @Test
    void nonTerminalRows_excluded() {
        for (ReleaseItemStatus status : List.of(ReleaseItemStatus.PENDING, ReleaseItemStatus.RUNNING,
                ReleaseItemStatus.SKIPPED, ReleaseItemStatus.CANCELLED,
                ReleaseItemStatus.DISTRIBUTED)) {
            RollbackDecision d = decide(status, null, true);
            assertThat(d.rollbackable()).as("status=%s", status).isFalse();
            assertThat(d.method()).isEqualTo(RollbackMethod.NONE);
        }
    }

    // ---- 批量入口 ----

    @Test
    void anyRollbackable_mixedList_true() {
        List<RollbackDecision> mixed = List.of(
                decide(ReleaseItemStatus.FAILED, ReleaseItemStage.TRANSFER, true),
                decide(ReleaseItemStatus.SUCCESS, null, true));
        assertThat(RollbackCandidates.anyRollbackable(mixed)).isTrue();
        assertThat(RollbackCandidates.anyRollbackable(List.of(
                decide(ReleaseItemStatus.SKIPPED, null, true)))).isFalse();
        assertThat(RollbackCandidates.anyRollbackable(List.of())).isFalse();
        assertThat(RollbackCandidates.anyRollbackable(null)).isFalse();
    }
}

package io.github.alablan.stoneplus.release.service;

import io.github.alablan.stoneplus.release.enums.ReleaseErrorCategory;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStage;

/**
 * 发版行级失败/取消异常族 (v2 双执行器共用).
 * <p>
 * {@link RowFail} — category/文案给用户, stage 落 fail_stage (回滚候选判定 §7 的依据);
 * {@link RowCancelled} — 与失败分开: 行状态写 CANCELLED 而非 FAILED.
 * <p>
 * public (2026-11-26): restart 域 (发版重启段的独立复刻) 复用本信号族 —
 * {@code RestartItemStage} 与 {@code ReleaseItemStage} 的 STOP/START/VERIFY
 * 同名同义, {@code RowFail.stage()} 的 name() 可直接映射回 restart 行的 fail_stage.
 *
 * @author Yanglf
 */
public final class ReleaseRowSignals {

    private ReleaseRowSignals() {
    }

    /** 行级失败 — category/文案给用户, stage 落 fail_stage (回滚候选判定 §7 的依据) */
    public static final class RowFail extends RuntimeException {
        private final ReleaseItemStage stage;
        private final ReleaseErrorCategory category;

        public RowFail(ReleaseItemStage stage, ReleaseErrorCategory category, String message) {
            super(message);
            this.stage = stage;
            this.category = category;
        }

        public ReleaseItemStage stage() {
            return stage;
        }

        public ReleaseErrorCategory category() {
            return category;
        }
    }

    /** 取消 — 与失败分开: 行状态写 CANCELLED 而非 FAILED */
    public static final class RowCancelled extends RuntimeException {
    }

    /** 滚动间隔等待 (harness 调; 可中断; restart 域滚动批共用) */
    public static void sleepPublic(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }
}

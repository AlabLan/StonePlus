package io.github.alablan.stoneplus.release.support;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.release.entity.ReleaseTask;
import io.github.alablan.stoneplus.release.enums.ReleaseStopMode;

/**
 * 发布单级停止策略解析 (纯函数) — 单值真相源, 执行器与时间预算共用.
 * <p>
 * 语义: 发布单显式值优先; NULL = 跟随系统默认 (优雅 / {@code stop-revive-watch-seconds}).
 * 回滚单/重建单继承源单的显式值 (见 ReleaseTaskService), 因此这里只需处理
 * task 为 null 或字段为 null 的回退.
 *
 * @author Yanglf
 */
public final class ReleaseStopPolicy {

    private ReleaseStopPolicy() {
    }

    /** 是否强杀: FORCE=true, GRACEFUL/NULL=跟随默认(优雅)=false. */
    public static boolean isForce(ReleaseTask task) {
        return task != null && task.getStopMode() == ReleaseStopMode.FORCE;
    }

    /**
     * 生效拉起观察窗秒数: 单级显式值 (0=单轮) 优先; NULL=取全局配置.
     * 创建时已校验 0-120, 这里只做回退不做重复校验.
     * (2026-11-27 由 effectiveObserveSeconds 改名; DB 列 stop_observe_seconds 不动)
     */
    public static int effectiveReviveWatchSeconds(ReleaseTask task, StonePlusProperties.Process proc) {
        Integer override = task == null ? null : task.getStopObserveSeconds();
        return override != null ? override : proc.getStopReviveWatchSeconds();
    }
}

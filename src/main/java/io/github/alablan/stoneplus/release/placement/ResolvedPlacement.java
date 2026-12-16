package io.github.alablan.stoneplus.release.placement;

import java.util.List;

/**
 * 共享子形状 (v2 收窄): {@link FileHit} 与 {@link VersionCheck} 由
 * ResolvedFile / 回滚展示复用; 旧的整行 ResolvedPlacement 已被逐文件形状
 * ({@link ResolvedFiles}/{@link ResolvedFile}) 取代.
 *
 * @author Yanglf
 */
public final class ResolvedPlacement {

    private ResolvedPlacement() {
    }

    /** 目录内一个文件的实况元数据 */
    public record FileHit(String name, long size, long mtimeMillis) {
    }

    /** 版本验账结论 (与上次 SUCCESS 行 after_snapshot_json 的 size/mtime 比对) */
    public enum VersionCheck {
        /** 命中文件与上次快照 size/mtime 全一致 */
        CONSISTENT,
        /** 有基线但有命中文件 size/mtime 漂移 (外部改动, 只告警不阻断) */
        DRIFT,
        /** 无上次快照 / 无命中可比 */
        NO_BASELINE
    }
}

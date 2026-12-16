package io.github.alablan.stoneplus.release.placement;

import java.util.List;

/**
 * 包内单文件解析结论 (DESIGN_RELEASE_PLACEMENT_UX §3.2, D2 单值化) —
 * {@link PlacementResolver} 逐文件输出.
 *
 * @param artifactFile    包内文件名 (落位名 = 本名)
 * @param targetDir       解析出的落位目录 (绝对路径); 未解析 null
 * @param targetDirSource 目录结论来源 (EXPLICIT 单值显式目录 / NONE 未解析;
 *                        CANDIDATE/FIND 已随 D2 候选与 find 兜底删除)
 * @param hitFiles        pattern/confirmedFiles 在目标目录内的实况命中 (name+size+mtime);
 *                        空表 + 已解析 = 新增文件 (P5/D8: 不备份、回滚删除)
 * @param multiHit        命中 ≥2 且未经 confirmedFiles 确认 — 待确认队列 (D7/D9)
 * @param coExistWarn     共存检测告警: 目标目录内与本文件基名同族、但不被命中的文件
 * @param fromVersionCheck 验账结论: 与上次 SUCCESS 行 after_snapshot 比对
 * @param unresolvedReason 未解析原因; null = 已解析 (有目录; 命中可空 = 新增)
 * @author Yanglf
 */
public record ResolvedFile(
        String artifactFile,
        String targetDir,
        TargetDirSource targetDirSource,
        List<ResolvedPlacement.FileHit> hitFiles,
        boolean multiHit,
        List<String> coExistWarn,
        ResolvedPlacement.VersionCheck fromVersionCheck,
        String unresolvedReason
) {

    public ResolvedFile {
        hitFiles = hitFiles == null ? List.of() : List.copyOf(hitFiles);
        coExistWarn = coExistWarn == null ? List.of() : List.copyOf(coExistWarn);
    }

    /** 已解析 (有目录; 命中可空 = 新增文件落位) */
    public boolean resolved() {
        return unresolvedReason == null;
    }

    /** 目录结论来源 (D2 单值化: 仅显式目录与未解析两态) */
    public enum TargetDirSource {
        /** 用户指定的单值落位目录 (包级或文件级覆盖) */
        EXPLICIT,
        /** 未解析 (目录不存在 / 读不了 / 确认清单缺一) */
        NONE
    }
}

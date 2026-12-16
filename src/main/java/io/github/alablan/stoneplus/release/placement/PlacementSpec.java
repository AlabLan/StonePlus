package io.github.alablan.stoneplus.release.placement;

import java.util.List;

/**
 * 落位计划 (DESIGN_RELEASE_PLACEMENT_UX §3.1, D2 单值化) — 包级默认 targetDir +
 * 逐文件覆盖 (artifactFile / patterns / confirmedFiles).
 * <p>
 * v2 record 形状: {@code files} 非空 = 冻结到行的逐文件计划
 * (FilePlacement 每包内文件一项); files 为空 = 包级默认计划
 * (只有 targetDir, 向导试算/预演阶段用, pattern 由前端按文件名显式下发).
 * <p>
 * 字段语义:
 * <ul>
 *     <li>{@code targetDir} — 落位目录<b>单值</b> (相对 deploy_path 的子目录,
 *     {@code "."} = 部署目录根; null/空 = 未指定, 仅回滚 RESTORE 行出现).
 *     条目可绝对路径 ({@code /opt/app/lib}), 解析时 join 成绝对路径.</li>
 *     <li>{@code files} — 逐文件计划 (包内每文件一项):
 *     artifactFile = 包内文件名; targetDir = 该文件落位目录覆盖
 *     (逐实例整台覆盖的冻结载体 — D4, 未覆盖实例恒 null);
 *     patterns = 该文件旧文件匹配式 (缺省按文件名精确匹配);
 *     confirmedFiles = 多命中确认后的显式清单 (D7 pattern 降维).</li>
 * </ul>
 * <p>record 不可变, 规范化 (targetDir trim / 空串归一 null / files null → 空表)
 * 在紧凑构造器完成; 合法性校验在 {@link PlacementSpecValidator} (构造与校验分离).
 *
 * @author Yanglf
 */
public record PlacementSpec(
        String targetDir,
        List<FilePlacement> files
) {

    public PlacementSpec {
        targetDir = targetDir == null || targetDir.isBlank() ? null : targetDir.trim();
        files = files == null || files.isEmpty()
                ? List.of() : List.copyOf(files);
    }

    /** 便捷: 包级默认计划 (无逐文件覆盖) */
    public static PlacementSpec ofDir(String targetDir) {
        return new PlacementSpec(targetDir, List.of());
    }
}

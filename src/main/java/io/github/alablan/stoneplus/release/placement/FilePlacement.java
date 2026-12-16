package io.github.alablan.stoneplus.release.placement;

import java.util.List;

/**
 * 单文件落位计划 (SPEC_RELEASE_ROLLBACK_V2 §4.1 逐文件项) — 包内一个文件
 * 的落位声明, 冻结进 release_item.placement_json.files[].
 *
 * @param artifactFile   包内文件名 (manifest.files[].fileName, 唯一键)
 * @param targetDir      落位目录 (相对 deploy_path 或绝对路径; 空 = 跟随包级候选列表)
 * @param patterns       旧文件匹配式 (fnmatch, 空 = 按 artifactFile 精确匹配)
 * @param confirmedFiles 多命中人工确认后的显式清单 (空 = 未发生确认)
 * @author Yanglf
 */
public record FilePlacement(
        String artifactFile,
        String targetDir,
        List<String> patterns,
        List<String> confirmedFiles
) {

    public FilePlacement {
        artifactFile = artifactFile == null ? null : artifactFile.trim();
        targetDir = targetDir == null || targetDir.isBlank() ? null : targetDir.trim();
        patterns = normalize(patterns);
        confirmedFiles = normalize(confirmedFiles);
    }

    private static List<String> normalize(List<String> in) {
        if (in == null || in.isEmpty()) {
            return List.of();
        }
        return in.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(String::trim)
                .distinct()
                .toList();
    }
}

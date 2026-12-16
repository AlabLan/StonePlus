package io.github.alablan.stoneplus.release.placement;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;

/**
 * 落位计划合法性校验 (DESIGN_RELEASE_PLACEMENT_UX §3.1/§3.3) — 试算端点与创建冻结共用一道门.
 * <p>
 * 双入口 (D2 单值化):
 * <ul>
 *     <li>{@link #validateRequired} — probe/preview/创建冻结用: targetDir 必填
 *     (null/blank → 10_001「请先填写落位目录」).</li>
 *     <li>{@link #validateOptional} — 回滚 RESTORE 行 / listDirs 逐目录用:
 *     targetDir 允许 null (回滚恢复行无落位声明).</li>
 * </ul>
 * 规则清单 (违反即 {@code 10_001 VALIDATION_ERROR}):
 * <ol>
 *     <li>{@code targetDir} 单值: 禁 {@code ..} 段与双斜杠 (落位目录不得逃出
 *     deploy_path 子树); 整条 {@code .} = 部署路径根 (合法), 内嵌 {@code ./} 段拒绝;
 *     相对条目由解析侧 join, 绝对条目须以 {@code /} 开头.</li>
 *     <li>{@code files[]} 逐文件计划: artifactFile 必填纯文件名;
 *     targetDir 可空 (跟随包级) / 给了走同款目录校验;
 *     patterns 禁裸 {@code *} / 禁绝对路径 / 禁含 {@code /};
 *     confirmedFiles 条目须是纯文件名.</li>
 * </ol>
 * v2 无 action 字段: 正向恒 REPLACE_FILE (RESTORE_MANIFEST 只出现在回滚单,
 * 由回滚行构造直接落 placement_json, 不经本校验入口).
 * <p>
 * {@link #checkTargetDirSyntax} / {@link #checkPatternSyntax} 是不抛版本的规则出口 —
 * {@link PlacementOverrides} 的 confirms 语法校验共用同一套规则 (防规则漂移).
 *
 * @author Yanglf
 */
public final class PlacementSpecValidator {

    private PlacementSpecValidator() {
    }

    /**
     * 校验并原样返回 spec (targetDir 必填入口 — probe/preview/创建冻结).
     *
     * @throws BusinessException 10_001 参数非法 (targetDir 缺失 / 目录或 pattern 非法)
     */
    public static PlacementSpec validateRequired(PlacementSpec spec) {
        requireNonNullSpec(spec);
        if (spec.targetDir() == null) {
            throw bad("请先填写落位目录");
        }
        String problem = checkTargetDirSyntax(spec.targetDir(), "落位目录");
        if (problem != null) {
            throw bad(problem);
        }
        validateFiles(spec);
        return spec;
    }

    /**
     * 校验并原样返回 spec (targetDir 可空入口 — 回滚 RESTORE 行 / listDirs 逐目录).
     *
     * @throws BusinessException 10_001 参数非法 (仅目录/pattern 语法, 不查 targetDir 缺失)
     */
    public static PlacementSpec validateOptional(PlacementSpec spec) {
        requireNonNullSpec(spec);
        if (spec.targetDir() != null) {
            String problem = checkTargetDirSyntax(spec.targetDir(), "落位目录");
            if (problem != null) {
                throw bad(problem);
            }
        }
        validateFiles(spec);
        return spec;
    }

    private static void requireNonNullSpec(PlacementSpec spec) {
        if (spec == null) {
            throw bad("落位计划不能为空");
        }
    }

    private static void validateFiles(PlacementSpec spec) {
        for (FilePlacement f : spec.files()) {
            if (f.artifactFile() == null || f.artifactFile().isBlank()) {
                throw bad("逐文件计划缺少 artifactFile (包内文件名)");
            }
            validatePlainName(f.artifactFile(), "artifactFile");
            if (f.targetDir() != null) {
                String problem = checkTargetDirSyntax(f.targetDir(), "落位目录 " + f.artifactFile());
                if (problem != null) {
                    throw bad(problem);
                }
            }
            f.patterns().forEach(p -> {
                String problem = checkPatternSyntax(p, f.artifactFile());
                if (problem != null) {
                    throw bad(problem);
                }
            });
            f.confirmedFiles().forEach(n -> validatePlainName(n, "confirmedFiles"));
        }
    }

    // ============== 语法规则出口 (抛 / 不抛双形态, PlacementOverrides 共用) ==============

    /**
     * 目录语法校验 (不抛形态): 返回错误文案, 合法返回 null.
     * 规则: 禁 .. 段 / 双斜杠 / 内嵌 . 段; 整条 "." 合法; ./ 前缀拒绝.
     */
    static String checkTargetDirSyntax(String dir, String label) {
        if (dir == null || dir.isBlank()) {
            return label + "不能为空";
        }
        if (dir.equals(".")) {
            return null;   // 整条 "." = deploy_path 根 (合法条目)
        }
        if (dir.contains("//") && !dir.equals("/")) {
            return label + " " + dir + " 含空段 (双斜杠)";
        }
        for (String seg : dir.split("/")) {
            if ("..".equals(seg)) {
                return label + " " + dir + " 不得包含 .. 段 (禁逃出部署路径子树)";
            }
            if (".".equals(seg)) {
                return label + " " + dir + " 不得内嵌 . 段 (当前目录请整条写 \".\")";
            }
        }
        if (!dir.startsWith("/") && dir.startsWith("./")) {
            return label + " " + dir + " 请写相对条目 (如 lib) 而不是 ./ 前缀";
        }
        return null;
    }

    /** pattern 语法校验 (不抛形态): 返回错误文案, 合法返回 null */
    static String checkPatternSyntax(String pattern, String owner) {
        if ("*".equals(pattern)) {
            return "识别特征禁止裸 * (会命中目录内全部文件), 请写具体前缀如 app-*.jar";
        }
        if (pattern.startsWith("/")) {
            return "识别特征 " + pattern + " (" + owner + ") 必须是文件名匹配式, 不接受绝对路径";
        }
        if (pattern.contains("/")) {
            return "识别特征 " + pattern + " (" + owner + ") 不得包含 / (只匹配目标目录内文件名)";
        }
        for (String seg : pattern.split("/")) {
            if ("..".equals(seg)) {
                return "识别特征 " + pattern + " 不得包含 ..";
            }
        }
        return null;
    }

    /** 纯文件名: 禁 / 与 .. (confirmedFiles / artifactFile 共用) */
    private static void validatePlainName(String name, String label) {
        if (name.contains("/") || name.contains("\\") || "..".equals(name) || ".".equals(name)) {
            throw bad(label + " " + name + " 必须是纯文件名 (不含路径分隔符)");
        }
    }

    private static BusinessException bad(String message) {
        return new BusinessException(ResultCode.VALIDATION_ERROR, message);
    }
}

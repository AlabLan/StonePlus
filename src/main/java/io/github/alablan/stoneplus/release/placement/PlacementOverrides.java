package io.github.alablan.stoneplus.release.placement;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;

import java.util.ArrayList;
import java.util.List;

/**
 * 逐实例目录覆盖的纯函数收口 (DESIGN_RELEASE_PLACEMENT_UX §3.3) —
 * create / probe / resolveRow 共用同一套规则, 防三处漂移.
 * <p>
 * 两个职责:
 * <ol>
 *     <li>{@link #validateConsistency} — 一致性扫描 (纯内存, 不碰远端):
 *     按「生效目录」{@code effective = coalesce(file.targetDir, globalDir)} 逐实例
 *     比对全等 (D4 整台粒度: null = 跟随全局, 混合 null/覆盖即同机文件落两目录);
 *     顺带做目录/识别特征语法校验 (补 confirms 通道绕过 Validator 的现存缺口).
 *     返回冲突清单, 由调用方决定抛 10_001 (create) 还是落该实例 unresolved (probe).</li>
 *     <li>{@link #merge} — 包级缺省 + 逐文件覆盖 → 冻结计划 (与旧 resolveRow
 *     内联合并同语义 + 语法校验前置).</li>
 * </ol>
 * 输入用中立 record ({@link FileOverride}/{@link InstanceOverride}), 不依赖 dto 包 —
 * 调用方各做一次字段映射.
 *
 * @author Yanglf
 */
public final class PlacementOverrides {

    private PlacementOverrides() {
    }

    /** 逐实例覆盖的中立输入 (dto.InstanceConfirm 的投影) */
    public record InstanceOverride(String processId, List<FileOverride> files,
                                   boolean multiHitConfirmed) {
    }

    /** 单文件覆盖的中立输入 (dto.FileConfirm 的投影) */
    public record FileOverride(String fileName, String targetDir,
                               List<String> patterns, List<String> confirmedFiles) {
    }

    /** 一致性冲突点名 (create 抛 10_001 / probe 落 unresolved 的共同数据源) */
    public record Conflict(String processId, String reason) {
    }

    /**
     * 一致性扫描: 逐实例 ① 语法校验 (目录禁 ..、pattern 禁裸星号或含斜杠 —
     * 与 PlacementSpecValidator 同规则) ② 生效目录全等
     * ({@code effective = coalesce(file.targetDir, globalDir)}, null 跟随全局).
     *
     * @param confirms  逐实例覆盖 (可空项跳过)
     * @param globalDir 包级单值目录 (必填 — 调用方已过 validateRequired)
     */
    public static List<Conflict> validateConsistency(List<InstanceOverride> confirms,
                                                     String globalDir) {
        List<Conflict> out = new ArrayList<>();
        if (confirms == null || confirms.isEmpty()) {
            return out;
        }
        for (InstanceOverride c : confirms) {
            if (c == null || c.processId() == null || c.files() == null || c.files().isEmpty()) {
                continue;
            }
            String conflict = scanInstance(c, globalDir);
            if (conflict != null) {
                out.add(new Conflict(c.processId(), conflict));
            }
        }
        return out;
    }

    /** 单实例扫描: 语法 + 生效目录全等; 返回冲突原因, 合法返回 null */
    private static String scanInstance(InstanceOverride confirm, String globalDir) {
        String effective = null;
        for (FileOverride f : confirm.files()) {
            if (f == null || f.fileName() == null || f.fileName().isBlank()) {
                continue;
            }
            // ① 语法校验 (确认清单同理 — 只查目录与 pattern, 名字类由 Validator 管)
            if (f.targetDir() != null && !f.targetDir().isBlank()) {
                String problem = PlacementSpecValidator.checkTargetDirSyntax(
                        f.targetDir(), "落位目录");
                if (problem != null) {
                    return problem;
                }
            }
            if (f.patterns() != null) {
                for (String p : f.patterns()) {
                    String problem = PlacementSpecValidator.checkPatternSyntax(p, f.fileName());
                    if (problem != null) {
                        return problem;
                    }
                }
            }
            // ② 生效目录全等 (null/blank = 跟随全局 — 混合覆盖即同机文件落两目录)
            String dir = f.targetDir() == null || f.targetDir().isBlank()
                    ? globalDir : f.targetDir().trim();
            if (effective == null) {
                effective = dir;
            } else if (!effective.equals(dir)) {
                return "这台机器的落位目录填了多个值: " + effective + " 与 " + dir;
            }
        }
        return null;
    }

    /**
     * 冻结合并: 包级缺省 + 逐文件覆盖 → 逐文件计划 (语义与旧 resolveRow 内联合并一致):
     * targetDir/patterns 覆盖值非空才生效; confirmedFiles 须 multiHitConfirmed=true
     * 且覆盖清单非空 (D7 pattern 降维).
     *
     * @throws BusinessException 10_001 覆盖值语法非法 (调用方前置扫描后不可达;
     *                         此处再拦一道, 防绕过扫描的调用点)
     */
    public static List<FilePlacement> merge(List<FilePlacement> base,
                                            List<FileOverride> overrides,
                                            boolean multiHitConfirmed) {
        java.util.Map<String, FileOverride> byFile = new java.util.HashMap<>();
        if (overrides != null) {
            for (FileOverride o : overrides) {
                if (o != null && o.fileName() != null) {
                    byFile.put(o.fileName(), o);
                }
            }
        }
        List<FilePlacement> frozen = new ArrayList<>(base.size());
        for (FilePlacement def : base) {
            FileOverride o = byFile.get(def.artifactFile());
            if (o == null) {
                frozen.add(def);
                continue;
            }
            String targetDir = o.targetDir() != null && !o.targetDir().isBlank()
                    ? o.targetDir() : def.targetDir();
            if (targetDir != null) {
                String problem = PlacementSpecValidator.checkTargetDirSyntax(targetDir, "落位目录");
                if (problem != null) {
                    throw new BusinessException(ResultCode.VALIDATION_ERROR, problem);
                }
            }
            List<String> patterns = o.patterns() != null && !o.patterns().isEmpty()
                    ? o.patterns() : def.patterns();
            for (String p : patterns) {
                String problem = PlacementSpecValidator.checkPatternSyntax(p, def.artifactFile());
                if (problem != null) {
                    throw new BusinessException(ResultCode.VALIDATION_ERROR, problem);
                }
            }
            List<String> confirmed = o.confirmedFiles() != null && multiHitConfirmed
                    && !o.confirmedFiles().isEmpty() ? o.confirmedFiles() : def.confirmedFiles();
            frozen.add(new FilePlacement(def.artifactFile(), targetDir, patterns, confirmed));
        }
        return frozen;
    }
}

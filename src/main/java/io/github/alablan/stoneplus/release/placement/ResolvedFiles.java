package io.github.alablan.stoneplus.release.placement;

import java.util.List;

/**
 * 逐文件落位解析结论 (SPEC_RELEASE_ROLLBACK_V2 §4) — v2 主形状:
 * 包内每文件一项 {@link ResolvedFile} + 两项汇总.
 * 序列化进 {@code release_item.resolved_json} 与 preview HTTP 出参 —
 * 字段名即 JSON 契约, 改名须同步前端 (§10.7 gen:api).
 *
 * @param files      逐文件结论 (顺序 = placement_json.files 顺序)
 * @param allResolved 全部文件已解析 (true = 可进 TRANSFER)
 * @param anyMultiHit 存在未确认多命中 (待 D7 确认)
 * @author Yanglf
 */
public record ResolvedFiles(
        List<ResolvedFile> files,
        boolean allResolved,
        boolean anyMultiHit
) {

    public ResolvedFiles {
        files = files == null ? List.of() : List.copyOf(files);
    }
}

package io.github.alablan.stoneplus.release.dto;

import io.github.alablan.stoneplus.release.placement.ResolvedFiles;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 无状态试算出参 (SPEC_RELEASE_ROLLBACK_V2 §4 契约, v2 逐文件).
 *
 * @param items  逐实例解析结论 (顺序 = 范围解析顺序)
 * @param groups 汇总分组 (向导步骤③分组 chip + StatusChipBar 筛选)
 * @author Yanglf
 */
public record ReleasePreviewVO(List<Item> items, Groups groups) {

    /**
     * 单实例行 (resolved 含 ResolvedFiles 全部字段 — JSON 契约即 record 形状).
     * <p>
     * openapi 组件名显式定为 {@code ReleasePreviewItem}: 裸名 {@code Item} 与
     * permission 域 {@code DraftDiffVO.Item} 撞 springdoc 组件名 (后扫描者被改名,
     * 前者抢占裸名会让 permission.ts 按 {@code schemas['Item']} 派生的类型漂移).
     */
    @Schema(name = "ReleasePreviewItem")
    public record Item(String processId, String processName, String ip, String deployPath,
                       List<String> clusterNames, ResolvedFiles resolved) {
    }

    /** 分组汇总: resolved=就绪台数, 多命中/未解析/漂移为 processId 点名 */
    public record Groups(long resolvedCount,
                         List<String> multiHit, List<String> unresolved, List<String> drift) {
    }
}

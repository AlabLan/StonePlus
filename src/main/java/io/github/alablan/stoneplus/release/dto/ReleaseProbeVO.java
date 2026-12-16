package io.github.alablan.stoneplus.release.dto;

import io.github.alablan.stoneplus.release.dto.ReleasePreviewVO.Groups;
import io.github.alablan.stoneplus.release.placement.PlacementResolver.DirProbe;
import io.github.alablan.stoneplus.release.placement.PlacementResolver.ProbeFileHit;
import io.github.alablan.stoneplus.release.placement.ResolvedFiles;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

/**
 * 统一探测出参 (DESIGN_RELEASE_PLACEMENT_UX §3.4) — 逐实例三件事结论:
 * 目录清单 / 落位解析 / 侦察命中.
 *
 * @param items    逐实例结论 (顺序 = 范围解析顺序)
 * @param groups   汇总分组 (FIND_ONLY 返回空 Groups, 不是 null)
 * @param probedAt 探测时间戳 (UI 展示「上次探测 HH:mm:ss」)
 * @author Yanglf
 */
public record ReleaseProbeVO(List<Item> items, Groups groups, Instant probedAt) {

    /**
     * 单实例行 (dir/resolved/findHits 直接复用 placement 包 record —
     * JSON 契约即 record 形状). openapi 组件名显式定为 {@code ReleaseProbeItem}
     * (裸名 {@code Item} 与其他域 VO 撞 springdoc 组件名).
     */
    @Schema(name = "ReleaseProbeItem")
    public record Item(
            String processId, String processName, String ip, String deployPath,
            List<String> clusterNames,
            DirProbe dir,                       // FIND_ONLY / 行级降级时为 null
            ResolvedFiles resolved,             // FIND_ONLY / 解析降级时为 null
            List<ProbeFileHit> findHits,        // 侦察命中 (元数据; 空表 = 扑空/降级)
            boolean findTruncated,              // true = 仅显示前 50 条
            String ledgerDir,                   // 平台记录的当前安装目录 (相对部署路径; null = 无成功账本/多值无法唯一判定)
            Boolean ledgerDirExists             // 探测时校验目录仍存在 (null = 未校验/行级降级)
    ) {
    }
}

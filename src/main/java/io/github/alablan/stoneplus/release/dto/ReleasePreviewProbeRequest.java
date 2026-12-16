package io.github.alablan.stoneplus.release.dto;

import io.github.alablan.stoneplus.release.dto.ReleasePreviewRequest.ScopeSpec;
import io.github.alablan.stoneplus.release.placement.PlacementSpec;
import io.github.alablan.stoneplus.release.dto.ReleaseTaskCreateRequest.InstanceConfirm;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * 统一探测请求 (DESIGN_RELEASE_PLACEMENT_UX §3.4, D11 一次调用做三件事:
 * 目录清单 + 落位解析 + 侦察).
 *
 * @param serviceId      服务集
 * @param scope          范围 (三档, 与试算同构; FIND_ONLY 由前端收敛为单实例 CUSTOM)
 * @param artifactId     目标版本包 (须 FINALIZED 且 file_count ≥ 1, I10)
 * @param placementDraft 落位计划草稿 — targetDir 全局单值 + files[].patterns
 *                       (侦察过滤式的唯一来源; 后端按 derivePlacements 补缺省后取并集)
 * @param confirms       逐实例 targetDir 覆盖 (复用创建请求的 InstanceConfirm record)
 * @param mode           FULL (缺省) / FIND_ONLY (单实例重侦察, 只做 find)
 * @author Yanglf
 */
public record ReleasePreviewProbeRequest(
        @NotBlank String serviceId,
        @NotNull ScopeSpec scope,
        @NotBlank String artifactId,
        PlacementSpec placementDraft,
        List<InstanceConfirm> confirms,
        ProbeMode mode
) {

    public enum ProbeMode { FULL, FIND_ONLY }

    public ReleasePreviewProbeRequest {
        confirms = confirms == null ? List.of() : confirms;
        mode = mode == null ? ProbeMode.FULL : mode;
    }
}

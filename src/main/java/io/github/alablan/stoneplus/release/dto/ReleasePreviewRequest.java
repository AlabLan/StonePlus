package io.github.alablan.stoneplus.release.dto;

import io.github.alablan.stoneplus.release.enums.ReleaseScopeType;
import io.github.alablan.stoneplus.release.placement.PlacementSpec;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * 无状态试算请求 (SPEC_RELEASE_ROLLBACK_V2 §4, D11 — 可重复, 不落库).
 *
 * @param serviceId      服务集
 * @param scope          范围 (三档; CLUSTER 档 clusterIds 支持多选)
 * @param placementDraft 落位计划草稿 (v2: 包级 targetDirs + 可选逐文件覆盖,
 *                       patterns 可空 = 按文件名精确匹配)
 * @param artifactId     目标版本包 (须 FINALIZED 且 file_count ≥ 1, I10)
 * @author Yanglf
 */
public record ReleasePreviewRequest(
        @NotBlank String serviceId,
        @NotNull ScopeSpec scope,
        PlacementSpec placementDraft,
        @NotBlank String artifactId
) {

    /**
     * 范围声明 (与 release_task.scope_json 同构): type=ALL 时其余字段忽略;
     * CLUSTER 携带 clusterIds (≥1); CUSTOM 携带 processIds (≥1).
     */
    public record ScopeSpec(ReleaseScopeType type, List<String> clusterIds, List<String> processIds) {

        public ScopeSpec {
            clusterIds = clusterIds == null ? List.of() : clusterIds.stream()
                    .filter(s -> s != null && !s.isBlank()).map(String::trim).distinct().toList();
            processIds = processIds == null ? List.of() : processIds.stream()
                    .filter(s -> s != null && !s.isBlank()).map(String::trim).distinct().toList();
        }
    }
}

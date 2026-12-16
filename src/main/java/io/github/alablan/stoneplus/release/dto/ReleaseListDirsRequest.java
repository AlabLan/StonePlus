package io.github.alablan.stoneplus.release.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * 分发前预演的「一次探测」请求 (SPEC_RELEASE_ROLLBACK_V2 §7/§9.2).
 * <p>
 * 只依赖范围 + 候选目录, 不传 artifactId (目录清单与制品无关);
 * 合法性 ({@code ..} / 双斜杠等) 在 service 层复用 {@code PlacementSpecValidator}
 * 同一道门, 与 preview/resolve 和创建冻结保持一致.
 *
 * @param serviceId 服务集
 * @param scope     范围 (三档, 与试算同构)
 * @param targetDirs 待探测目录 (相对 deploy_path 或绝对路径; 整条 "." = 部署根)
 * @author Yanglf
 */
public record ReleaseListDirsRequest(
        @NotBlank String serviceId,
        @NotNull ReleasePreviewRequest.ScopeSpec scope,
        @NotNull List<@NotBlank String> targetDirs
) {

    public ReleaseListDirsRequest {
        targetDirs = targetDirs == null ? List.of() : targetDirs.stream()
                .filter(s -> s != null && !s.isBlank()).map(String::trim).distinct().toList();
    }
}

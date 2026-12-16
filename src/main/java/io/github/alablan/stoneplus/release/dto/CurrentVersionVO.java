package io.github.alablan.stoneplus.release.dto;

import io.github.alablan.stoneplus.release.enums.ReleaseArtifactSource;

/**
 * 台账「当前版本」反查单行 (SPEC_RELEASE_ROLLBACK §8, I4 派生:
 * 该实例最新 SUCCESS 行的 to_version + 制品来源)。
 * 无账本 / to_version 为空 (回退至未登记) 的实例不出现在 map — 前端显示「未登记」。
 *
 * @param version    当前版本号
 * @param source     制品来源 (UPLOADED 正式 / DISCOVERED·MANUAL 存量影子; 制品被删时 null)
 * @param artifactId 制品 id (制品被删时 null)
 * @author Yanglf
 */
public record CurrentVersionVO(String version, ReleaseArtifactSource source, String artifactId) {
}

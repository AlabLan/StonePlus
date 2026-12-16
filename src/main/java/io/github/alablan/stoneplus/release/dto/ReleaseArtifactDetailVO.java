package io.github.alablan.stoneplus.release.dto;

/**
 * 制品包详情 VO (GET /release/artifacts/{id}, 2026-11-24 新增)。
 * <p>
 * 基本信息复用 {@link ReleaseArtifactVO} (含 serviceName/domainName 批量反查
 * 与完整 manifestJson), 追加引用状态两计数 — 删除拦截 (I9) 的透明化:
 * 用户在详情页直接看到「为什么删不掉 / 谁还在用」。
 *
 * @param artifact            包基本信息 (manifestJson 完整返回)
 * @param activeTaskCount     引用本包的在途发布单数 (DRAFT/DISTRIBUTING/DISTRIBUTED/
 *                            RESTARTING; > 0 删除拦截 30_162)
 * @param currentVersionCount 引用本包为现行版本的账本 SUCCESS 行数
 *                            (I4 派生; > 0 删除拦截 30_162)
 * @author Yanglf
 */
public record ReleaseArtifactDetailVO(
        ReleaseArtifactVO artifact,
        long activeTaskCount,
        long currentVersionCount
) {
}

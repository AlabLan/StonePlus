package io.github.alablan.stoneplus.release.dto;

/**
 * 行详情 VO (SPEC_RELEASE_ROLLBACK §8: commandLog/resolved/manifest 全量).
 * 在 {@link ReleaseItemVO} 全部字段之上补齐执行期大列 (详情页展开行消费)。
 *
 * @param item                 行基础 VO
 * @param placementJson        冻结落位计划 JSON 串
 * @param resolvedJson         执行时 RESOLVE 实况 JSON 串
 *                             (DistributionRowExecutor.ResolvedPlan 执行账本形状:
 *                             files[{artifactFile,targetDir,willBackupNames,isNewFile}];
 *                             非 preview 的 ResolvedFiles 展示形状 — 无 hitFiles 等字段)
 * @param backupRoot           备份根路径 (快照)
 * @param backupManifestJson   备份清单 JSON 串 (D8 原名记账)
 * @param afterSnapshotJson    落位完成实况 JSON 串 (验账基线)
 * @param commandLog           命令日志 JSON (USER 脱敏 / PLATFORM 不脱敏)
 * @author Yanglf
 */
public record ReleaseItemDetailVO(
        ReleaseItemVO item,
        String placementJson,
        String resolvedJson,
        String backupRoot,
        String backupManifestJson,
        String afterSnapshotJson,
        String commandLog
) {
}

package io.github.alablan.stoneplus.restart.dto;

/**
 * 重启行详情全量 VO (SPEC_RESTART §5) — 镜像 {@code ReleaseItemDetailVO}
 * (只留命令日志; 无 resolvedJson/backupManifestJson/afterSnapshotJson).
 *
 * @author Yanglf
 */
public record RestartItemDetailVO(
        RestartItemVO item,
        String commandLog
) {
}

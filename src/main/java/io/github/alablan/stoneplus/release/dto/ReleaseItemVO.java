package io.github.alablan.stoneplus.release.dto;

import io.github.alablan.stoneplus.release.enums.ReleaseErrorCategory;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStage;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStatus;

import java.time.Instant;
import java.util.List;

/**
 * 发布单实例行 VO (行分页列表, SPEC_RELEASE_ROLLBACK §8/§10.3 行状态表).
 * 全量列 (placementJson/resolvedJson/backup/commandLog) 走 {@link ReleaseItemDetailVO}。
 *
 * @param id               行 id
 * @param releaseId        发布单 id
 * @param batchId          批次 id
 * @param rowNum           行号
 * @param processId        进程 id (V31 锚点)
 * @param processName      进程名 (联查富化, 纳管记录被删时 null)
 * @param ip               主机 IP 快照
 * @param username         账号快照
 * @param deployPath       部署路径快照
 * @param clusterNames     提交时所在集群名 (快照)
 * @param status           行状态
 * @param stage            当前阶段 (RUNNING 时展示)
 * @param failStage        失败阶段 (回滚候选判定依据 §7)
 * @param errorCategory    错误分类
 * @param errorMessage     错误文案
 * @param stageStatesJson  阶段全景 JSON 串 ({stage:{status,startedAt,finishedAt}}; 详情页胶囊链)
 * @param fromArtifactId   发布前版本包 (null = 未登记)
 * @param fromVersion      发布前版本 (null = 未登记)
 * @param toArtifactId     目标版本制品 (RESTORE_MANIFEST 回退至未登记时 null)
 * @param toVersion        目标版本
 * @param bytesTransferred 传输字节数
 * @param durationMs       行耗时毫秒
 * @param startedAt        行开始时间
 * @param finishedAt       行结束时间
 * @param createTime       创建时间
 * @author Yanglf
 */
public record ReleaseItemVO(
        String id,
        String releaseId,
        String batchId,
        Integer rowNum,
        String processId,
        String processName,
        String ip,
        String username,
        String deployPath,
        List<String> clusterNames,
        ReleaseItemStatus status,
        ReleaseItemStage stage,
        ReleaseItemStage failStage,
        ReleaseErrorCategory errorCategory,
        String errorMessage,
        String stageStatesJson,
        String fromArtifactId,
        String fromVersion,
        String toArtifactId,
        String toVersion,
        Long bytesTransferred,
        Long durationMs,
        Instant startedAt,
        Instant finishedAt,
        Instant createTime
) {
}

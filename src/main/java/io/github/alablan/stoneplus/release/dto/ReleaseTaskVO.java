package io.github.alablan.stoneplus.release.dto;

import io.github.alablan.stoneplus.release.enums.ReleasePhase;
import io.github.alablan.stoneplus.release.enums.ReleaseScopeType;
import io.github.alablan.stoneplus.release.enums.ReleaseStopMode;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskKind;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskStatus;

import java.time.Instant;

/**
 * 发布单 VO (列表页 + 详情页共用, SPEC_RELEASE_ROLLBACK §8/§10.1).
 *
 * @param id                发布单 id
 * @param serviceId         服务集 id
 * @param serviceName       服务集名 (联查富化, 服务集被删时 null)
 * @param name              发布单名 (可空)
 * @param artifactId        目标制品 id (kind=ROLLBACK 时 = 回退目标制品, 可为影子)
 * @param artifactVersion   目标制品版本号 (联查富化; 制品被删时 null)
 * @param kind              DEPLOY / ROLLBACK
 * @param sourceReleaseId   kind=ROLLBACK: 源发布单 id
 * @param rolledBackBy      被哪张回滚单回滚 (非空 = 「已被回滚」徽标)
 * @param scopeType         ALL / CLUSTER / CUSTOM
 * @param scopeJson         冻结范围声明 JSON 串 ({type, clusterIds[], processIds[]})
 * @param placementDefaultJson 落位计划默认值快照 JSON 串
 * @param batchCount        批次数
 * @param verifyProbeCount  VERIFY 连续 probe 次数
 * @param rollingIntervalSeconds 批内滚动间隔秒 (0=并行; I13 档位)
 * @param stopMode          停止类型 GRACEFUL/FORCE (null=跟随默认)
 * @param stopObserveSeconds 停止后观察窗秒 (null=跟随配置)
 * @param currentPhase      当前相位 DISTRIBUTION / RESTART (总进度带数据源)
 * @param status            状态机 (§5.1 v2 两阶段)
 * @param resolveStatus     RESOLVED / STALE (展示态)
 * @param totalCount        行总数
 * @param successCount      成功行数
 * @param failedCount       失败行数
 * @param skippedCount      跳过行数
 * @param cancelledCount    取消行数
 * @param distributionDoneCount 分发完成行数 (TRANSFER SUCCESS / DISTRIBUTED; 总进度带第一段)
 * @param restartDoneCount  重启完成行数 (VERIFY SUCCESS / SUCCESS; 总进度带第二段)
 * @param errorMessage      任务级错误
 * @param startedAt         开始时间
 * @param finishedAt        结束时间
 * @param durationMs        耗时毫秒
 * @param operator          操作人
 * @param createTime        创建时间
 * @author Yanglf
 */
public record ReleaseTaskVO(
        String id,
        String serviceId,
        String serviceName,
        String name,
        String artifactId,
        String artifactVersion,
        ReleaseTaskKind kind,
        String sourceReleaseId,
        String rolledBackBy,
        ReleaseScopeType scopeType,
        String scopeJson,
        String placementDefaultJson,
        Integer batchCount,
        Integer verifyProbeCount,
        Integer rollingIntervalSeconds,
        ReleaseStopMode stopMode,
        Integer stopObserveSeconds,
        ReleasePhase currentPhase,
        ReleaseTaskStatus status,
        String resolveStatus,
        Integer totalCount,
        Integer successCount,
        Integer failedCount,
        Integer skippedCount,
        Integer cancelledCount,
        Integer distributionDoneCount,
        Integer restartDoneCount,
        String errorMessage,
        Instant startedAt,
        Instant finishedAt,
        Long durationMs,
        String operator,
        Instant createTime
) {
}

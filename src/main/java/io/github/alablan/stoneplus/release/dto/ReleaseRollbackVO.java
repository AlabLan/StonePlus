package io.github.alablan.stoneplus.release.dto;

import io.github.alablan.stoneplus.release.support.RollbackCandidates;

import java.util.List;

/**
 * 回滚单生成出参 (机械回放, 2026-11-27) — 回滚单 id + 逐台候选表 + 排除行点名.
 * 抽屉汇总「将回滚 X 台 · 无法回滚 Z 台」= rollback/excluded 两档计数。
 *
 * @param rollbackTaskId  新生成的回滚单 id (kind=ROLLBACK, 已自动提交执行)
 * @param sourceReleaseId 源发布单 id
 * @param candidates      候选行 (method = RESTORE_MANIFEST, 按账本机械回放)
 * @param excluded        排除行点名 (method = NONE, 将在回滚单中建为 SKIPPED 行)
 * @author Yanglf
 */
public record ReleaseRollbackVO(
        String rollbackTaskId,
        String sourceReleaseId,
        List<RowRollback> candidates,
        List<RowRollback> excluded
) {

    /**
     * 单行回滚结论.
     *
     * @param itemId         源行 id
     * @param processId      进程 id
     * @param processName    进程名 (联查富化)
     * @param ip             主机 IP 快照
     * @param currentVersion 当前版本 (源行 to_version = 回滚的起点)
     * @param targetVersion  回退至版本 (源行 from_version; 未登记时 null)
     * @param method         RESTORE_MANIFEST 按账本机械回放 / NONE 不可回滚
     * @param reason         method=NONE 的点名原因; 候选行 null
     */
    public record RowRollback(String itemId, String processId, String processName, String ip,
                              String currentVersion, String targetVersion,
                              RollbackCandidates.RollbackMethod method, String reason) {
    }
}

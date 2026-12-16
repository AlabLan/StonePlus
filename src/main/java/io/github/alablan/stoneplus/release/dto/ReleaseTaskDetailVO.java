package io.github.alablan.stoneplus.release.dto;

import java.util.List;

/**
 * 发布单详情 VO (SPEC_RELEASE_ROLLBACK §8 详情三读 / §10.3 详情页).
 *
 * @param task     发布单主 VO
 * @param batches  批次列表 (seq 升序)
 * @param rollback 回滚上下文 (操作条「回滚本次发版」按钮态 + §10.4 抽屉预汇总)
 * @author Yanglf
 */
public record ReleaseTaskDetailVO(ReleaseTaskVO task, List<ReleaseBatchVO> batches, RollbackSummary rollback) {

    /**
     * 回滚上下文汇总 (机械回放判定的只读投影, 生成回滚单走 POST /{id}/rollback).
     *
     * @param allowed             是否允许回滚 (终态 + 未被回滚过 + 有候选行)
     * @param rollbackCount       可机械回放的行数 (有备份/落位账本)
     * @param excludedCount       不可回滚行数 (将建为 SKIPPED 行点名)
     * @param blockedReason       allowed=false 时的原因文案 (已被回滚 / 状态不可 / 全行不可回滚)
     */
    public record RollbackSummary(boolean allowed, int rollbackCount,
                                  int excludedCount, String blockedReason) {
    }
}

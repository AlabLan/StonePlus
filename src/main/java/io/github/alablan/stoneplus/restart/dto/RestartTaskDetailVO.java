package io.github.alablan.stoneplus.restart.dto;

import java.time.Instant;
import java.util.List;

/**
 * 重启单详情 VO (task + 批次列表, SPEC_RESTART §5) — 镜像
 * {@code ReleaseTaskDetailVO} (无 rollback 上下文 — 重启单无回滚).
 *
 * @author Yanglf
 */
public record RestartTaskDetailVO(
        RestartTaskVO task,
        List<RestartBatchVO> batches
) {
}

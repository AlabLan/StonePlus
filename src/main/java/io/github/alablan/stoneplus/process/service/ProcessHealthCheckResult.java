package io.github.alablan.stoneplus.process.service;

import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker;

/**
 * 手动探活 (同步) 结果 — {@code POST /process/{id}/health-check} 返回给 Controller 组装 VO.
 *
 * @param process 更新后的纳管记录 (SKIPPED 时为原记录)
 * @param status  探活状态判定 (ALIVE / REBIND / FAILED / DRIFT_MULTI / SKIPPED)
 * @param message 人类可读说明 (已写入 last_change_message 或探活诊断)
 */
public record ProcessHealthCheckResult(
        ProcessManaged process,
        ProcessHealthChecker.HealthStatus status,
        String message
) {}

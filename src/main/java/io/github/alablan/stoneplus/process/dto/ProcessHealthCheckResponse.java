package io.github.alablan.stoneplus.process.dto;

import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker;

/**
 * 手动探活响应 — {@code POST /process/{id}/health-check}.
 * <p>
 * status 改用 {@link ProcessHealthChecker.HealthStatus} 枚举, Jackson 默认序列化为
 * {@code name()} 字符串 (与改前完全一致, 前端零感知); 替代原
 * {@code String status + Controller 内 .name() 转换} 的间接模式.
 *
 * @param process 更新后的纳管详情
 * @param status  探活状态 (ALIVE / REBIND / FAILED / DRIFT_MULTI / SKIPPED)
 * @param message 探活说明
 */
public record ProcessHealthCheckResponse(
        ProcessManagedVO process,
        ProcessHealthChecker.HealthStatus status,
        String message
) {}

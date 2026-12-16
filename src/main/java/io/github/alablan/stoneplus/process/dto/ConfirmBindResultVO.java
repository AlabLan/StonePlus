package io.github.alablan.stoneplus.process.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * confirm-bind / 强绑结果 VO (v3 强绑扩展, 2026-09-09) — 由 Service 层
 * {@code ConfirmBindResult} 组装.
 *
 * @param process 绑定后的纳管记录 (no-op 时为绑定前原值)
 * @param noop    true = 无实质操作 (特征命中的就是当前追踪进程, 未落库)
 * @param message 用户可读的结果说明 (前端直接 toast, 不再拼接 lastChangeCode 枚举名)
 */
@Schema(description = "confirm-bind/强绑结果")
public record ConfirmBindResultVO(
        @Schema(description = "绑定后的纳管记录 (no-op 时为绑定前原值)") ProcessManagedVO process,
        @Schema(description = "true=无实质操作 (未落库)") boolean noop,
        @Schema(description = "用户可读的结果说明") String message) {}

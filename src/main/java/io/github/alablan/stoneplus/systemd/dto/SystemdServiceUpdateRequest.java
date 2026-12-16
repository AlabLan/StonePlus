package io.github.alablan.stoneplus.systemd.dto;

import jakarta.validation.constraints.Size;

/**
 * 更新 systemd 服务纳管 Request.
 * <p>
 * 字段白名单: 仅允许改 {@code accountId} / {@code unitName}.
 * {@code hostId} 不可改 (改归属 = 删了重建).
 * <p>
 * 所有字段可选; null = 该字段不动.
 * <ul>
 *     <li>{@code accountId} — 切换 SSH 执行账号 (需归属同 host)</li>
 *     <li>{@code unitName} — 纠正录入错误; 改动后快照字段 (状态) 指向旧 unit,
 *     前端应提示用户重新同步</li>
 * </ul>
 *
 * @author Yanglf
 */
public record SystemdServiceUpdateRequest(
        @Size(max = 20) String accountId,
        @Size(max = 255) String unitName
) {}

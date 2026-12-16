package io.github.alablan.stoneplus.host.dto.account;

import jakarta.validation.constraints.NotBlank;

/**
 * 批量改密中的单个目标 (账号 + 该账号要设置的新密码).
 * <p>
 * <b>按 accountId 而不是按 ip/username</b>: 同主机多账号在 SSH 层会落到同一个执行身份
 * (identity 碰撞), 只有 accountId 能唯一确定"改谁的密码" (SPEC §1.3 P0-1).
 *
 * @param accountId   目标账号 ID
 * @param newPassword 该账号的新密码明文
 * @author Yanglf
 */
public record ChangePasswordTarget(
        @NotBlank(message = "accountId 必填")
        String accountId,
        @NotBlank(message = "新密码必填")
        String newPassword
) {
}

package io.github.alablan.stoneplus.host.dto.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 账号改密 Request.
 * <p>
 * 用于 {@code PUT /accounts/{id}/password} 接口入参.
 * <p>
 * 密码只约束上限 (128 字符) 防异常输入, <strong>刻意不设下限</strong> —— 这是目标机器上
 * 既有的登录口令, 长度由那台机器决定, 平台不应规定. 空 / 纯空白由
 * {@code HostCredentialService.encrypt} 收口点统一拒绝.
 *
 * @author Yanglf
 */
public record AccountPasswordRequest(
        /**
         * 空值 message 与 {@code ResultCode.HOST_ACCOUNT_PASSWORD_BLANK} 同文案 ——
         * 让"空密码"无论被 DTO 还是被 {@code HostCredentialService.encrypt} 拦下,
         * 用户看到的都是同一句中文 (不写 message 会落到默认英文 "must not be blank")。
         */
        @NotBlank(message = "密码不能为空或仅含空白字符")
        @Size(max = 128, message = "密码长度不能超过 128 个字符")
        String newPassword
) {}

package io.github.alablan.stoneplus.host.dto.account;

import io.github.alablan.stoneplus.host.entity.AccountType;
import jakarta.validation.constraints.Size;

import java.time.Instant;

/**
 * 更新主机账号 Request.
 * <p>
 * 字段白名单: password / accountType / passwordExpireTime / passwordExpirePending.
 * 全部可选 - null 表示不改.
 * <p>
 * <strong>不暴露</strong> username / ip / hostId / lastCheckTime / lastCheckResult.
 * username 是自然键, ip/hostId 是机器身份, 这三个改了就走"删除后新建"流程.
 *
 * @author Yanglf
 */
public record HostAccountUpdateRequest(
        /**
         * 刻意不设长度下限 —— 目标机器上既有的登录口令, 长度由那台机器决定.
         * null = 不改密码; 非 null 时空 / 纯空白由 {@code HostCredentialService.encrypt} 拒绝
         * (文案 {@code ResultCode.HOST_ACCOUNT_PASSWORD_BLANK}, 与本注解的 @Size message 同风格)。
         */
        @Size(max = 128, message = "密码长度不能超过 128 个字符")
        String password,
        AccountType accountType,
        Instant passwordExpireTime,
        Boolean passwordExpirePending
) {}

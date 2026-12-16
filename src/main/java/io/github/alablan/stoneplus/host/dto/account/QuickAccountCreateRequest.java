package io.github.alablan.stoneplus.host.dto.account;

import io.github.alablan.stoneplus.host.entity.AccountType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 单条快速创建账号 Request (按 ip 自动 upsert host, 无需 hostId).
 * <p>
 * 字段白名单: 仅 ip / username / password / accountType / labelIds.
 * <p>
 * <strong>不暴露</strong> hostId (按 ip 自动 upsert) / ip 来源 (host.ip 自动填) /
 * passwordExpireTime (走 getExpireTime Operation 异步回填) /
 * lastCheckTime / lastCheckResult (走 checkSsh Operation 异步写入) /
 * BaseEntity 审计字段.
 * <p>
 * <strong>ip 合法性</strong> 不在 DTO 上加 {@code @Pattern}: Service 层用
 * {@link java.net.InetAddress#getByName(String)} 校验, 准确拒绝 {@code 999.0.0.1} 这类
 * regex 误判合法的串.
 *
 * @author Yanglf
 */
public record QuickAccountCreateRequest(
        @NotBlank String ip,
        @NotBlank @Size(max = 64) String username,
        /**
         * 刻意不设长度下限 —— 目标机器上既有的登录口令, 长度由那台机器决定;
         * 空 / 纯空白由 {@code HostCredentialService.encrypt} 收口点统一拒绝.
         * <p>
         * message 措辞与 {@code ResultCode.HOST_ACCOUNT_PASSWORD_BLANK} 保持一致,
         * 避免空密码被 DTO 拦下时落到默认英文 "must not be blank"。
         */
        @NotBlank(message = "密码不能为空或仅含空白字符")
        @Size(max = 128, message = "密码长度不能超过 128 个字符")
        String password,
        @NotNull AccountType accountType,
        /** 可选: 创建时打的账号标签 id 列表 (null/空 = 不打标签) */
        List<String> labelIds
) {
}
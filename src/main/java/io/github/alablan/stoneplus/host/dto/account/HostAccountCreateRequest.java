package io.github.alablan.stoneplus.host.dto.account;

import io.github.alablan.stoneplus.host.entity.AccountType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 创建主机账号 Request.
 * <p>
 * 字段白名单: 仅 username / password / accountType.
 * <p>
 * <strong>不暴露</strong> hostId (来自 path / query) / ip (从 host.ip 自动填) /
 * passwordExpireTime (走 getExpireTime Operation 异步回填) /
 * lastCheckTime / lastCheckResult (走 checkSsh Operation 异步写入) /
 * BaseEntity 审计字段.
 *
 * @author Yanglf
 */
public record HostAccountCreateRequest(
        @NotBlank @Size(max = 64) String username,
        /**
         * 刻意不设长度下限 —— 这是目标机器上既有的登录口令, 长度由那台机器决定,
         * 平台不应规定 (真实环境存在不足 8 位的口令). 只保留上限防异常输入;
         * 空 / 纯空白由 {@code HostCredentialService.encrypt} 收口点统一拒绝.
         * <p>
         * message 的措辞与 {@code ResultCode.HOST_ACCOUNT_PASSWORD_BLANK} 保持一致:
         * 这样"空密码"无论被 DTO 拦下还是被 Service 收口点拦下, 用户看到的都是同一句话
         * (不写 message 会落到 Bean Validation 的默认英文 "must not be blank")。
         */
        @NotBlank(message = "密码不能为空或仅含空白字符")
        @Size(max = 128, message = "密码长度不能超过 128 个字符")
        String password,
        @NotNull AccountType accountType
) {}

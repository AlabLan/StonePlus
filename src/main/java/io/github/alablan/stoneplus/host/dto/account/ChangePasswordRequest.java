package io.github.alablan.stoneplus.host.dto.account;

import jakarta.validation.constraints.NotBlank;

/**
 * 单台改密请求 (E2 账号清单 / E3 账号详情 → 单台弹窗).
 * <p>
 * 只收明文密码本身; 策略校验由 {@code PasswordPolicy} 在服务层做 (不在这里用 @Pattern ——
 * "四类字符各 ≥1" 写不进简单正则, 且失败原因要能具体到"缺哪一类", 那是策略类的职责).
 *
 * @param newPassword 新密码明文
 * @author Yanglf
 */
public record ChangePasswordRequest(
        @NotBlank(message = "新密码必填")
        String newPassword
) {
}

package io.github.alablan.stoneplus.process.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 部署目录检测请求 (2026-09-10, 表单辅助能力).
 * <p>
 * 结果仅用于返回用户可读提示, <strong>不影响保存</strong> — create/update 保存链路不做该探测,
 * 是否校验、何时校验完全由用户点击「检测目录」按钮决定.
 *
 * @author Yanglf
 */
public record DeployPathCheckRequest(
        @NotBlank String hostId,
        @NotBlank String accountId,
        @NotBlank String deployPath
) {}

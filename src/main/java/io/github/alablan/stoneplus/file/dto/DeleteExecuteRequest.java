package io.github.alablan.stoneplus.file.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * DELETE /files 请求 — 执行删除.
 *
 * @param hostId    主机 id
 * @param accountId SSH 账号 id
 * @param scope     HOST | PROCESS_DEPLOY
 * @param scopeId   服务入口时的 processManagedId
 * @param path      待删路径 (绝对, 过 PathGuard)
 * @param confirm   必须为「删除」— 防绕过 UI 直接调 API
 * @author Yanglf
 */
public record DeleteExecuteRequest(
        @NotBlank String hostId,
        @NotBlank String accountId,
        @NotBlank String scope,
        String scopeId,
        @NotBlank String path,
        @NotBlank String confirm
) {
}

package io.github.alablan.stoneplus.file.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * POST /files/delete-preview 请求.
 *
 * @param hostId    主机 id
 * @param accountId SSH 账号 id
 * @param scope     HOST | PROCESS_DEPLOY
 * @param scopeId   服务入口时的 processManagedId
 * @param path      待删路径 (绝对, 过 PathGuard)
 * @author Yanglf
 */
public record DeletePreviewRequest(
        @NotBlank String hostId,
        @NotBlank String accountId,
        @NotBlank String scope,
        String scopeId,
        @NotBlank String path
) {
}

package io.github.alablan.stoneplus.file.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * POST /files/mkdir 请求.
 *
 * @param hostId    主机 id
 * @param accountId SSH 账号 id
 * @param scope     HOST | PROCESS_DEPLOY
 * @param scopeId   服务入口时的 processManagedId
 * @param parent    父目录 (绝对路径, 过 PathGuard)
 * @param name      新目录名 (不得含路径分隔符)
 * @author Yanglf
 */
public record MkdirRequest(
        @NotBlank String hostId,
        @NotBlank String accountId,
        @NotBlank String scope,
        String scopeId,
        @NotBlank String parent,
        @NotBlank String name
) {
}

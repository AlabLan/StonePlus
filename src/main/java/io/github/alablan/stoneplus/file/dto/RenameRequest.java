package io.github.alablan.stoneplus.file.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * POST /files/rename 请求.
 *
 * @param hostId    主机 id
 * @param accountId SSH 账号 id
 * @param scope     HOST | PROCESS_DEPLOY
 * @param scopeId   服务入口时的 processManagedId
 * @param path      原路径 (绝对, 过 PathGuard)
 * @param newName   新名称 (不得含路径分隔符 — 重命名不移动目录层级)
 * @author Yanglf
 */
public record RenameRequest(
        @NotBlank String hostId,
        @NotBlank String accountId,
        @NotBlank String scope,
        String scopeId,
        @NotBlank String path,
        @NotBlank String newName
) {
}

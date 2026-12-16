package io.github.alablan.stoneplus.file.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * POST /files/chmod 请求 — 权限变更 (SPEC_FILE_MANAGEMENT §4.5).
 * <p>
 * 前端 9 宫格复选框与数字输入框双向绑定, 提交统一为 8 进制字符串.
 * 属主/组变更 (chown) v1 不支持 — 需要 root 且风险显著.
 *
 * @param hostId      主机 id
 * @param accountId   SSH 账号 id
 * @param scope       HOST | PROCESS_DEPLOY
 * @param scopeId     服务入口时的 processManagedId
 * @param path        目标路径 (绝对, 过 PathGuard)
 * @param permissions 8 进制权限串 ("644" / "0755")
 * @author Yanglf
 */
public record ChmodRequest(
        @NotBlank String hostId,
        @NotBlank String accountId,
        @NotBlank String scope,
        String scopeId,
        @NotBlank String path,
        @NotBlank String permissions
) {
}

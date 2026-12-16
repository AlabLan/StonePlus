package io.github.alablan.stoneplus.file.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * POST /files/copy 与 POST /files/move 的共用请求体.
 * <p>
 * 两个端点用同一形状: 复制与移动的<b>参数、校验、冲突语义完全一致</b> (差别只在远端命令
 * 是 {@code cp -a -f} 还是 {@code mv -f}), 拆成两个 DTO 只会让两侧规则各自漂移.
 *
 * @param hostId    主机 id
 * @param accountId SSH 账号 id
 * @param scope     HOST | PROCESS_DEPLOY
 * @param scopeId   服务入口时的 processManagedId
 * @param path      源路径 (绝对, 过 PathGuard; 文件或目录皆可)
 * @param targetDir 目标所在目录 (绝对, 过 PathGuard; 必须已存在且是目录)
 * @param newName   目标名称 — 留空则沿用源文件的名称 (即"原地不动只换位置")
 * @param overwrite 目标已存在时是否覆盖; 目标同名项是<b>目录</b>时无论本值如何都拒绝
 *                  (cp / mv 遇到已存在目录会把它塞进去, 语义必然让人误解)
 * @author Yanglf
 */
public record CopyMoveRequest(
        @NotBlank String hostId,
        @NotBlank String accountId,
        @NotBlank String scope,
        String scopeId,
        @NotBlank String path,
        @NotBlank String targetDir,
        String newName,
        boolean overwrite
) {
}

package io.github.alablan.stoneplus.file.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * POST /files/upload-precheck 请求 — 上传前同名预检 (SPEC_FILE_MANAGEMENT §4.3.7).
 * <p>
 * <b>只提交文件名, 不提交任何文件内容</b> —— 这是整套预检机制成立的前提:
 * 用户在浪费带宽之前就能知道远端有没有同名, 并决定覆盖 / 跳过.
 * <p>
 * 与 {@code POST /files/upload} 是两个独立请求 (HTTP 无法"发一半 body 停下来问用户"),
 * 因此预检到真正上传之间存在窗口期, 兜底仍由 {@code upload} 的 exists 预判承担.
 *
 * @param hostId    主机 id
 * @param accountId SSH 账号 id
 * @param scope     HOST | PROCESS_DEPLOY
 * @param scopeId   服务入口时的 processManagedId
 * @param targetDir 目标目录 (绝对路径)
 * @param names     待上传文件名 (浏览器给的 basename; 服务端会再 sanitize 一次, 与上传同口径)
 * @author Yanglf
 */
public record UploadPrecheckRequest(
        @NotBlank String hostId,
        @NotBlank String accountId,
        @NotBlank String scope,
        String scopeId,
        @NotBlank String targetDir,
        @NotEmpty(message = "待预检文件名不能为空")
        // 上限 = 一次拖拽的合理规模. 超限返回校验错误, 前端把"预检失败"一律降级为直接上传,
        // 所以极端批量不会因此传不了, 只是失去提前提示的能力
        @Size(max = 500, message = "单次预检的文件数不能超过 500")
        List<@NotBlank(message = "文件名不能为空") String> names
) {
}

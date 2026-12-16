package io.github.alablan.stoneplus.file.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * PUT /files/content 请求 — 在线编辑保存 (CAS, SPEC_FILE_MANAGEMENT §4.6).
 *
 * @param hostId       主机 id
 * @param accountId    SSH 账号 id
 * @param scope        HOST | PROCESS_DEPLOY
 * @param scopeId      服务入口时的 processManagedId
 * @param path         文件路径 (绝对)
 * @param content      编辑后的文本内容
 * @param encoding     打开时探测到的编码 — 服务端按它回写, 防止 GBK 文件被 UTF-8 重写
 * @param lineEnding   "LF" | "CRLF" — 保存时按原始风格还原换行
 * @param baselineMd5  <b>必填</b>, 打开时刻的 md5 — 与远端当前 md5 不一致即 409 冲突.
 *                     必填原因: 缺失意味着无法做 CAS, 静默保存 = 多人编辑时后保存者覆盖前者
 *                     (SPEC §4.6 硬约束 2, Review P0-1)
 * @param elevated     V13.5 sudo 高权限通道: true = 以 sudo/root 身份写入, 供解锁只有 root
 *                     能改的文件 (如 600 root 的 /etc/ssh/sshd_config). <b>只是"换个身份",
 *                     不放松任何校验</b> —— CAS / 编码 / 原地覆盖三条约束照旧.
 *                     缺省 false (兼容老客户端); 后端会按 host_account.account_type 独立复核,
 *                     前端传 true 而无 sudo 能力时一律 30_125 拒绝
 * @author Yanglf
 */
public record SaveContentRequest(
        @NotBlank String hostId,
        @NotBlank String accountId,
        @NotBlank String scope,
        String scopeId,
        @NotBlank String path,
        @NotBlank String content,
        String encoding,
        String lineEnding,
        @NotBlank String baselineMd5,
        boolean elevated
) {
}

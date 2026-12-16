package io.github.alablan.stoneplus.file.dto;

/**
 * GET /files/download-ticket 响应.
 *
 * @param ticket        一次性票据 (60 秒 TTL + 单次使用)
 * @param expiresInSec  有效秒数 (前端倒计时提示)
 * @param filename      下载展示文件名
 * @author Yanglf
 */
public record DownloadTicketResponse(String ticket, int expiresInSec, String filename) {
}

package io.github.alablan.stoneplus.file.dto;

/**
 * GET /files/preview 响应 — 探测 + 内容 (intent=preview|edit 共用).
 * <p>
 * {@code md5} 是打开时刻的远端校验和, 保存时作为 {@code baselineMd5} 回传做 CAS
 * (SPEC_FILE_MANAGEMENT §4.6). 预览截断 (truncated=true) 时前端只读 — 截断内容
 * 保存会静默损坏文件, 后端同样拒绝 (edit + 超限直接报 FILE_TOO_LARGE).
 *
 * @param kind        TEXT / BINARY / UNKNOWN (非 TEXT 直接被后端拒绝, 不会出现在响应里)
 * @param encoding    探测到的编码 ("utf-8" / "gbk" / null=未识别按 UTF-8 打开)
 * @param lineEnding  "LF" | "CRLF" — 保存时按原始风格回写
 * @param size        文件字节数
 * @param md5         打开时刻的远端 md5 (hex)
 * @param content     解码后的文本内容
 * @param truncated   内容被截断 (仅预览, 仅展示)
 * @author Yanglf
 */
public record PreviewResponse(
        TextKind kind,
        String encoding,
        String lineEnding,
        long size,
        String md5,
        String content,
        boolean truncated
) {
}

package io.github.alablan.stoneplus.file.dto;

/**
 * GET /files/tail 响应 — 大日志末尾快照 (PROPOSAL_FILE_TAIL §9, 融合版一期).
 * <p>
 * 一期是<b>纯快照 + 前端手动刷新</b>: 每次请求都重新 stat + 读尾部窗口,
 * 没有跨请求状态. {@code cursor} 契约一次冻结 — 二期加 {@code fromOffset}
 * 请求参数做增量跟进时, 本响应形状不变, 前端把 {@code cursor} 原样回传即可.
 *
 * <h2>两个不变量</h2>
 * <ul>
 *   <li>{@code truncated ≡ offset > 0} — 前面还有内容 (本次只取了尾部 N 字节)</li>
 *   <li>{@code partialLine ≡ size > cursor} — 文件末尾有未写完的半行
 *       (content 永远止于完整行, 半行留给下一次刷新; 二期增量从 cursor 续读
 *       时当前行补完不会被跳过)</li>
 * </ul>
 * 例外: 窗口内完全没有 {@code \n} (超长行碎片) 时, content 原样展示该碎片,
 * {@code cursor} 停在 {@code offset} 不前进 — 那半行本来就不完整, 消费不动.
 *
 * @param kind        一期恒 TEXT (BINARY/UNKNOWN 在 service 已拒绝)
 * @param encoding    探测到的编码 ("utf-8" / "gbk" / null=未识别按 UTF-8 打开)
 * @param size        stat 时刻的文件大小 (全文件字节)
 * @param offset      content 的起始字节偏移 (首残行裁掉后, 可能大于计算的 start)
 * @param cursor      已消费到的字节位置 (最后一个完整行之后) = 二期 fromOffset
 * @param content     解码后的文本内容 (完整行)
 * @param truncated   前面还有更多内容
 * @param partialLine 文件末尾有未写完的半行 (刷新后补全)
 * @param reset       一期恒 false; 二期轮转 (size < fromOffset) 时置 true 并回落首快照
 * @author Yanglf
 */
public record TailResponse(
        TextKind kind,
        String encoding,
        long size,
        long offset,
        long cursor,
        String content,
        boolean truncated,
        boolean partialLine,
        boolean reset
) {
}

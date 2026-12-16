package io.github.alablan.stoneplus.file.dto;

/**
 * 文本探测三态 (SPEC_FILE_MANAGEMENT §3.1).
 * <p>
 * BINARY 与 UNKNOWN 必须分开: 前者是"我判断过了, 是二进制", 后者是"探测命令自己挂了".
 * 合并成一种, 用户会误以为系统认定了他的文件是二进制.
 *
 * @author Yanglf
 */
public enum TextKind {

    /** 判定为文本 — 可编辑可预览 */
    TEXT,

    /** 判定为二进制 (或非普通文件) — 拒绝 */
    BINARY,

    /** 探测失败无法判定 — 拒绝, 文案与 BINARY 不同 */
    UNKNOWN
}

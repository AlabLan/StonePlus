package io.github.alablan.stoneplus.distribution.enums;

/**
 * 行错误分类 (SPEC_FILE_DISTRIBUTION §5) — 双侧对称三要素 (账号/路径/远端原因),
 * 让用户一眼看出该修哪头.
 *
 * @author Yanglf
 */
public enum FileDistErrorCategory {
    // ---- 源侧 (远端) ----
    SOURCE_CONNECT,
    SOURCE_AUTH,
    SOURCE_NOT_FOUND,
    /** 源路径是目录 (文件模式) / 不是目录 (目录模式) — 仅支持单文件/单目录 */
    SOURCE_NOT_FILE,
    SOURCE_PERMISSION,
    SOURCE_DISK_FULL,
    SOURCE_READ,
    // ---- 源侧 (平台本机) ----
    SOURCE_LOCAL_NOT_FOUND,
    SOURCE_LOCAL_PERMISSION,
    SOURCE_LOCAL_READ,
    // ---- 打包 ----
    PACK_FAILED,
    // ---- 目标侧 ----
    TARGET_CONNECT,
    TARGET_AUTH,
    TARGET_NOT_FOUND,
    TARGET_PERMISSION,
    TARGET_DISK_FULL,
    TARGET_READ,
    TARGET_DIR,
    // ---- 传输与落位 ----
    TRANSFER_INTERRUPTED,
    VERIFY_MISMATCH,
    BACKUP_FAILED,
    /** 文件模式 mv 落位失败 */
    MOVE_FAILED,
    UNPACK_FAILED,
    MKDIR_FAILED,
    PRE_FAILED,
    POST_FAILED,
    /** 执行期复核失败 (主机/账号被禁用等) */
    RECHECK_FAILED,
    /** 行级超时 */
    TIMEOUT,
    /** 未预期内部错误 (兜底, 文案不含堆栈细节) */
    INTERNAL
}

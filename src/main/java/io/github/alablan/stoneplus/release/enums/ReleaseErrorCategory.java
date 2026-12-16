package io.github.alablan.stoneplus.release.enums;

/**
 * 行错误分类 (release_item.error_category, SPEC_RELEASE_ROLLBACK §6.2/§9.3).
 * <p>
 * 独立于 {@code FileDistErrorCategory} (两域失败面不同: 发版多停止/启动/验证段,
 * 少源侧打包段); 兜底 {@link #INTERNAL} 文案不含堆栈细节.
 *
 * @author Yanglf
 */
public enum ReleaseErrorCategory {
    // ---- RESOLVE ----
    /** 验账漂移 (与上次 SUCCESS 行 after_snapshot 比对不一致; 只告警不阻断的漂移不落此分类) */
    RESOLVE_DRIFT,
    /** 落位目录/文件未解析 (候选全未命中且 find 兜底无果) */
    RESOLVE_UNRESOLVED,
    // ---- 目标机连接面 ----
    TARGET_CONNECT,
    TARGET_AUTH,
    TARGET_NOT_FOUND,
    TARGET_DISK_FULL,
    // ---- 传输 ----
    TRANSFER_INTERRUPTED,
    /** 目标机 sha256sum 与库中指纹不符 (D9: 防传坏 + 防发错版本) */
    HASH_MISMATCH,
    // ---- 停止 (红线 I6: 停止未验证绝不落位) ----
    /** 停止失败 (ALIVE — 进程仍在运行) */
    STOP_FAILED,
    /** 停止结局不可信 (REBIND/DRIFT_MULTI/UNVERIFIABLE — 文件零改动) */
    STOP_VERIFY_FAILED,
    // ---- 备份 / 落位 ----
    BACKUP_FAILED,
    REPLACE_FAILED,
    // ---- 启动 ----
    START_FAILED,
    /** 预匹配发现疑似旧进程仍在运行 (START_PRE_MATCH_READY, D13: 平台未停的旧进程还在跑 = 未达成) */
    START_PRE_MATCH_OCCUPIED,
    /** 特征候选数 != 1 (无法唯一定位进程) */
    START_AMBIGUOUS,
    // ---- 验证 ----
    VERIFY_FAILED,
    // ---- 兜底 ----
    /** 行级超时 (deadline 命中) */
    TIMEOUT,
    /** 未预期内部错误 (兜底, 文案不含堆栈细节) */
    INTERNAL
}

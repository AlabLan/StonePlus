package io.github.alablan.stoneplus.release.enums;

/**
 * 发布单级停止类型 (release_task.stop_mode) — 发版重启段 STOP 的策略选择.
 * <p>
 * NULL (列不填) = 跟随系统默认 {@code graceful} — 与发域既有行为一致;
 * 显式值 = 本次发布单覆盖, 与 {@code stop_observe_seconds} 一样随单冻结 (D14).
 * <p>
 * 与通用进程纳管 {@code processStop} 的 force 开关语义对齐:
 * GRACEFUL = TERM + exec_stop 脚本 + 等死轮询 (到点升级 KILL);
 * FORCE = 直接 KILL (跳过 TERM/脚本/等死, 但死后观察窗照跑).
 *
 * @author Yanglf
 */
public enum ReleaseStopMode {
    /** 优雅停止 (默认) */
    GRACEFUL,
    /** 强制停止 (直接 KILL) */
    FORCE
}

package io.github.alablan.stoneplus.distribution.enums;

/**
 * 预检状态 (file_dist_task.preflight_status).
 * <p>
 * 提交执行的门槛: NONE (从未预检) → submit 拒绝; FAILED → 可执行行数为 0 时拒绝,
 * 否则确认框明示跳过 N 行无效行.
 *
 * @author Yanglf
 */
public enum FileDistPreflightStatus {
    NONE,
    PASSED,
    FAILED
}

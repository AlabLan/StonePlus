package io.github.alablan.stoneplus.task.enums;

/**
 * task 与 task_item 共用同一枚举 (粒度统一, 避免状态机分裂).
 * <p>
 * 与 ImportTaskStatus 的差异: ImportTaskStatus 包含 PROCESSING (导入业务专用),
 * 这里统一用 RUNNING (SSH op 通用). 与 HostStatus (UNVERIFIED/VERIFIED/...) 不同,
 * 那是 host 生命周期, 不是 task 状态.
 *
 * @author Yanglf
 */
public enum TaskStatus {

    /** 已提交, 等待 Worker 拉取 */
    PENDING,

    /** Worker 已抢到, 正在执行 */
    RUNNING,

    /** 全部 item 成功 */
    SUCCESS,

    /** 部分 item 成功 (有 SKIPPED 或 FAILED 但 SUCCESS > 0) */
    PARTIAL,

    /** 全部 item 失败 / 系统异常 (反序列化失败 / SSH 外围异常) */
    FAILED,

    /** 用户取消 */
    CANCELLED,

    /**
     * task_item 用: TargetResolver 主动跳过该 host (如 DISABLED / 无账号);
     * 定时调度空集直接落 task 终态也用本值 (submitScheduledSkipped, 每次触发可见).
     */
    SKIPPED
}
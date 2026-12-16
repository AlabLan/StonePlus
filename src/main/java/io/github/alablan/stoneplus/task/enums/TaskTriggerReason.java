package io.github.alablan.stoneplus.task.enums;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 任务触发原因 (细粒度, 写入 {@code task.trigger_reason} 列).
 * <p>
 * 与 {@link TaskTriggerType} 正交: 一个写 {@code task.trigger_type} 列 (粗粒度),
 * 一个写 {@code task.trigger_reason} (细粒度, 用于审计).
 * <p>
 * 触发原因按 op 维度聚合, 同一 op 的单 / 批 / 全入口共用一个枚举值; 自动触发的
 * 路径 (账号创建、改密、批量导入) 各自独立值, 便于审计还原任务来源.
 *
 * @author Yanglf
 */
public enum TaskTriggerReason {

    /** 用户手动提交 checkSsh 任务 (单/批/全统一) */
    MANUAL_CHECK_SSH,

    /** 用户手动提交 getExpireTime 任务 (单/批/全统一) */
    MANUAL_GET_EXPIRE_TIME,

    /** 用户手动提交 collectHostInfo 任务 (单/批/全统一) */
    MANUAL_COLLECT_HOST_INFO,

    /** 用户手动提交 resetExpiry 任务 (单/批/全统一) */
    MANUAL_RESET_EXPIRY,

    /**
     * 用户手动提交 changePassword 任务 (主机侧改密: 单台 / 批量向导).
     * <p>
     * 与 {@link #PASSWORD_CHANGE_AUTO} 严格区分: 后者是<b>库内</b>密码变更后的自动
     * fan-out (过期时间重查), 前者是<b>主机侧</b>真实改密 (改的是远端 /etc/shadow).
     * 两者语义不同方向, 不复用同一枚举值.
     */
    MANUAL_HOST_CHANGE_PASSWORD,

    /**
     * 用户手动提交 process 启停/重启任务 (单/批/全统一).
     * <p>
     * code 显式大写: 兼容生产历史 {@code task.trigger_reason = "MANUAL_PROCESS_OP"}
     * (该值早于本枚举存在, 数据是事实, 代码迁就数据, 不做数据迁移).
     */
    MANUAL_PROCESS_OP("MANUAL_PROCESS_OP"),

    /**
     * 用户手动提交 systemd 启停/重启任务 (单/批/全统一).
     * <p>
     * code 显式大写: 与 {@link #MANUAL_PROCESS_OP} 同风格, 保证"手动 op"类记录
     * 在 {@code task.trigger_reason} 列可 grep 一致 (systemd 为新建功能, 无历史包袱).
     */
    MANUAL_SYSTEMD_OP("MANUAL_SYSTEMD_OP"),

    /**
     * 账号创建后自动触发 (OpOrchestrationHelper).
     * <p>
     * 涵盖 {@code create} + {@code quickCreate} 两条路径, 每个新账号 fan-out 3 条 op:
     * checkSsh + getExpireTime + (host UNVERIFIED 时) collectHostInfo.
     */
    ACCOUNT_CREATED_AUTO,

    /**
     * 账号密码修改后自动触发 (OpOrchestrationHelper).
     * <p>
     * updatePassword 后重置 {@code password_expire_pending=true} 并异步重查 expire_time.
     */
    PASSWORD_CHANGE_AUTO,

    /** 批量导入 stage 1 完成后自动分发 checkSsh */
    IMPORT_AUTO_CHECK_SSH,

    /** 批量导入 stage 1 完成后自动分发 getExpireTime */
    IMPORT_AUTO_GET_EXPIRE_TIME,

    /** 批量导入 stage 1 完成后自动分发 collectHostInfo (仅 hostCreated=true 的 host) */
    IMPORT_AUTO_COLLECT,

    /**
     * 用户自定义定时调度触发 (Quartz 闹钟 → task 链路).
     * <p>
     * 单值覆盖全部定时路径: op 维度已有 {@code task.op_name} 列, 不按 op 拆分枚举,
     * 避免 4 个 op × 调度维度枚举膨胀; 调度实例靠 {@code task.scheduled_task_id} 反查.
     */
    SCHEDULED_CRON;

    /**
     * 落库 / JSON 序列化 code.
     * <p>
     * 默认 snake_case 小写 (与 attributes 字符串值统一, 一次性计算); 个别值
     * ({@link #MANUAL_PROCESS_OP} / {@link #MANUAL_SYSTEMD_OP}) 通过带参构造器
     * 显式指定大写, 兼容生产历史 — 数据是事实, 代码迁就数据.
     */
    private final String code;

    TaskTriggerReason() {
        this.code = name().toLowerCase();
    }

    TaskTriggerReason(String code) {
        this.code = code;
    }

    /** JSON 序列化输出 */
    @JsonValue
    public String code() {
        return code;
    }
}

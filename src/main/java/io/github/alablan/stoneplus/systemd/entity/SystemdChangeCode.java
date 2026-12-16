package io.github.alablan.stoneplus.systemd.entity;

import io.github.alablan.stoneplus.ssh.core.FailureCategory;

/**
 * systemd 服务纳管 last_change_code 枚举 (30 值, 替代原 3 层散落字符串).
 * <p>
 * 写入 {@code systemd_service.last_change_code} 列 (VARCHAR(32)), 用于:
 * <ul>
 *     <li>UI 详情页"变更原因"展示 (前端按 {@link #businessState()} + {@link #message()} 渲染)</li>
 *     <li>工作台"最近变更原因 Top N"聚合 ({@link io.github.alablan.stoneplus.systemd.mapper.SystemdServiceMapper#countTopChangeCodes})</li>
 *     <li>运维排障 (grep 某段时间内的失败原因)</li>
 * </ul>
 *
 * <h2>分组</h2>
 * <ul>
 *     <li>{@code START_*} — 启动路径 4 值: onActive=START_OK, onInactive=START_INACTIVE_UNEXPECTED,
 *         onFailed=START_UNIT_FAILED, onTransient=START_TRANSIENT_TIMEOUT
 *         (与 systemctl start 后 systemctl show 回查的 ActiveState 一一对应)</li>
 *     <li>{@code STOP_*} — 停止路径 4 值 (与 START 对称, onActive=STOP_STILL_ACTIVE 特殊 — stop 后还在跑)</li>
 *     <li>{@code RESTART_*} — 重启路径 4 值 (与 START 同语义, onTransient 放行 = restart 正是收敛瞬态手段)</li>
 *     <li>{@code SYNC_*} — 探活<strong>成功</strong>路径 2 值: SYNC_OK (正常) / SYNC_UNTRACKED
 *         (LoadState=not-found 追踪丢失). 探活失败另有 4 值 ({@code SYNC_AUTH_FAILED} /
 *         {@code SYNC_NO_PRIVILEGE} / {@code SYNC_CMD_FAILED} / {@code SYNC_REJECTED}), 归在下面的失败族里,
 *         故 {@code SYNC_*} 前缀实际共 <strong>6 值</strong> — 上面 START/STOP/RESTART 同理各有 4 个失败值</li>
 *     <li><strong>失败族 16 值</strong>: 4 op × 4 后缀 ({@code AUTH_FAILED} / {@code NO_PRIVILEGE} /
 *         {@code CMD_FAILED} / {@code REJECTED}) — 通过 {@link #fromFailure} 工厂方法生成, 替代原
 *         {@code SystemdOpSupport.failureCode(prefix, category)} 字符串拼接.
 *         <strong>注意: 后缀名 ≠ {@link FailureCategory} 枚举名</strong> — 9 个 {@link FailureCategory}
 *         按 {@link #fromFailure} 归并成这 4 个后缀:
 *         {@code AUTH_FAIL} + {@code TOO_MANY_AUTH_FAILURES} → {@code AUTH_FAILED};
 *         {@code NO_PRIVILEGED_ACCOUNT} → {@code NO_PRIVILEGE};
 *         {@code COMMAND_FAILED} → {@code CMD_FAILED};
 *         其余 ({@code CONNECT_TIMEOUT} / {@code COMMAND_TIMEOUT} / {@code PASSWORD_EXPIRED} /
 *         {@code NETWORK_ERROR} / {@code UNKNOWN} / null) 一律 {@code REJECTED}.
 *         失败族 {@link #businessState()} 为 null (失败不改业务态, 等下次同步自愈).</li>
 * </ul>
 *
 * <h2>与原字符串的对应</h2>
 * DB 列与 JSON 序列化统一用 {@link #name()} (e.g. {@code "START_OK"} / {@code "SYNC_CMD_FAILED"}),
 * 与原硬编码字符串 1:1 对应, 行为完全不变.
 *
 * <h2>{@code businessState()} 字段语义</h2>
 * <ul>
 *     <li>变更结果 12 值 (START_/STOP_/RESTART_): 对应 systemctl 后真实业务态</li>
 *     <li>{@link #SYNC_OK} / {@link #SYNC_UNTRACKED}: 业务态由 {@link SystemdCommands#mapState} 算, 本枚举不携带
 *         (避免与 mapState 重复, 也避免 sync 路径与 action 路径耦合)</li>
 *     <li>失败族 16 值: 始终 null (失败时业务态保持原值, 由 ResultHandler 走
 *         {@code applyActionResult} / {@code markSyncFailure} 决定是否改)</li>
 * </ul>
 *
 * <h2>{@code message()} 字段语义</h2>
 * <ul>
 *     <li>变更结果 12 值: 人类可读 message, 由 ResultHandler 写 {@code last_change_message} 列
 *         (2026-09-01 用户化: 不再附 {@code (ActiveState=...)} 原始拼接)</li>
 *     <li>{@link #SYNC_OK} / {@link #SYNC_UNTRACKED}: 只携带<strong>静态基句</strong>, 动态上下文
 *         (追踪丢失原因) 由 {@code SystemdStatusSyncResultHandler} 拼后缀附加 —
 *         枚举不能携带快照入参, 故走「基句 + 动态后缀」模式. <strong>这 2 值 message 不可为 null</strong>
 *         (handler 用裸字符串拼接, null 会落库成字面量 {@code "null (ActiveState=...)"})</li>
 *     <li>失败族 16 值: 始终 null (失败时 ResultHandler 走 {@code r.failureReason()} 写库, 不再二次包装)</li>
 * </ul>
 *
 * @author Yanglf
 */
public enum SystemdChangeCode {

    // ============ START_* 启动路径 4 值 ============
    /** 启动成功: systemctl start 退出 0 且 systemctl show 回查 ActiveState=active → RUNNING */
    START_OK(SystemdServiceState.RUNNING, "启动成功，服务已进入运行状态"),
    /** 启动意外: systemctl start 退出 0 但 ActiveState=inactive → STOPPED (系统环境问题, 非用户期望) */
    START_INACTIVE_UNEXPECTED(SystemdServiceState.STOPPED, "启动命令返回成功，但服务未进入运行状态"),
    /** 启动失败: ActiveState=failed → FAILED (systemd failed 态, 进程崩溃/启动失败) */
    START_UNIT_FAILED(SystemdServiceState.FAILED, "启动后服务进入失败状态"),
    /** 启动瞬态: 操作后 4×1.5s 短轮询未收敛 (activating/deactivating/reloading 或回查全失败) → TRANSIENT */
    START_TRANSIENT_TIMEOUT(SystemdServiceState.TRANSIENT, "启动后状态尚未收敛，待下次同步确认"),

    // ============ STOP_* 停止路径 4 值 ============
    /** 停止成功: ActiveState=inactive → STOPPED */
    STOP_OK(SystemdServiceState.STOPPED, "停止成功，服务已停止"),
    /** 停止意外: systemctl stop 退出 0 但 ActiveState=active → RUNNING (与 START 的 onInactive 语义对称) */
    STOP_STILL_ACTIVE(SystemdServiceState.RUNNING, "停止命令返回成功，但服务仍在运行"),
    /** 停止后 failed 态: ActiveState=failed → FAILED (systemctl 报 failed 不常见, 但要保留) */
    STOP_UNIT_FAILED(SystemdServiceState.FAILED, "停止后服务进入失败状态"),
    /** 停止瞬态: 同 START_TRANSIENT_TIMEOUT → TRANSIENT */
    STOP_TRANSIENT_TIMEOUT(SystemdServiceState.TRANSIENT, "停止后状态尚未收敛，待下次同步确认"),

    // ============ RESTART_* 重启路径 4 值 ============
    /** 重启成功: ActiveState=active → RUNNING (重启运行中服务是常态, 不拒状态) */
    RESTART_OK(SystemdServiceState.RUNNING, "重启成功，服务已进入运行状态"),
    /** 重启意外: ActiveState=inactive → STOPPED */
    RESTART_INACTIVE_UNEXPECTED(SystemdServiceState.STOPPED, "重启命令返回成功，但服务未进入运行状态"),
    /** 重启后 failed 态: ActiveState=failed → FAILED */
    RESTART_UNIT_FAILED(SystemdServiceState.FAILED, "重启后服务进入失败状态"),
    /** 重启瞬态: 同 START_TRANSIENT_TIMEOUT → TRANSIENT */
    RESTART_TRANSIENT_TIMEOUT(SystemdServiceState.TRANSIENT, "重启后状态尚未收敛，待下次同步确认"),

    // ============ SYNC_* 探活路径 2 值 (无业务态变迁, 由 mapState 算) ============
    /** 同步成功: 拿到权威答案 (LoadState ∈ loaded 且 ActiveState 任意已知值) — 业务态由调用方 mapState 算 */
    SYNC_OK(null, "状态同步成功"),
    /** 追踪丢失: LoadState ∈ {not-found, masked} — 远端 unit 已被删除/改名/屏蔽, 探测本身成功但答案是 UNTRACKED */
    SYNC_UNTRACKED(null, "追踪丢失"),

    // ============ 失败族 16 值: 4 op × 4 FailureCategory 派生 ============
    // 失败族 businessState 与 message 都为 null — 失败不改业务态 (自愈), 失败 message 走 r.failureReason().
    // 通过 fromFailure(prefix, category) 工厂方法生成, 替代原字符串拼接 failureCode(prefix, category).
    START_AUTH_FAILED(null, null),
    START_NO_PRIVILEGE(null, null),
    START_CMD_FAILED(null, null),
    START_REJECTED(null, null),
    STOP_AUTH_FAILED(null, null),
    STOP_NO_PRIVILEGE(null, null),
    STOP_CMD_FAILED(null, null),
    STOP_REJECTED(null, null),
    RESTART_AUTH_FAILED(null, null),
    RESTART_NO_PRIVILEGE(null, null),
    RESTART_CMD_FAILED(null, null),
    RESTART_REJECTED(null, null),
    SYNC_AUTH_FAILED(null, null),
    SYNC_NO_PRIVILEGE(null, null),
    SYNC_CMD_FAILED(null, null),
    SYNC_REJECTED(null, null);

    /**
     * 变更后业务态; 失败族 / SYNC_OK / SYNC_UNTRACKED 为 null.
     * <p>
     * 失败族 null 表示"失败时不改业务态" (由 ResultHandler 走 {@code markSyncFailure} 不动 serviceState);
     * SYNC_OK / SYNC_UNTRACKED null 表示"业务态由 {@link SystemdCommands#mapState} 算, 本枚举不携带
     * 避免与 mapState 重复逻辑".
     */
    private final SystemdServiceState businessState;

    /**
     * 人类可读 message; 失败族为 null (失败时 ResultHandler 走 {@code r.failureReason()} 写库, 不再二次包装).
     */
    private final String message;

    SystemdChangeCode(SystemdServiceState businessState, String message) {
        this.businessState = businessState;
        this.message = message;
    }

    /** 变更后业务态; null = 失败族 / SYNC 类 (见类 javadoc). */
    public SystemdServiceState businessState() {
        return businessState;
    }

    /** 人类可读 message; null = 失败族 (失败时走 {@code r.failureReason()}). */
    public String message() {
        return message;
    }

    /**
     * 失败族工厂方法 (替代原 {@code SystemdOpSupport.failureCode(prefix, category)} 字符串拼接).
     * <p>
     * 例: {@code fromFailure("START", AUTH_FAIL)} → {@link #START_AUTH_FAILED};
     * {@code fromFailure("SYNC", COMMAND_FAILED)} → {@link #SYNC_CMD_FAILED};
     * {@code fromFailure("STOP", null)} → {@link #STOP_REJECTED} (无法归类 / 门禁拒绝 / UNKNOWN 兜底).
     *
     * @param prefix   业务前缀 (START / STOP / RESTART / SYNC); 必须大写
     * @param category 失败分类; null 按 {@link FailureCategory#UNKNOWN} 处理
     * @return 对应的 {@link SystemdChangeCode} 枚举值
     * @throws IllegalArgumentException 前缀非法 (如写错大小写) — 编译期无法拦截
     */
    public static SystemdChangeCode fromFailure(String prefix, FailureCategory category) {
        String suffix = switch (category == null ? FailureCategory.UNKNOWN : category) {
            case AUTH_FAIL, TOO_MANY_AUTH_FAILURES -> "AUTH_FAILED";
            case NO_PRIVILEGED_ACCOUNT -> "NO_PRIVILEGE";
            case COMMAND_FAILED -> "CMD_FAILED";
            // UNKNOWN 及未来新增分类: 兜底为"平台侧拒绝/无法归类"
            default -> "REJECTED";
        };
        return SystemdChangeCode.valueOf(prefix + "_" + suffix);
    }
}

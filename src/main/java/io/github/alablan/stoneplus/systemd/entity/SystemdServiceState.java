package io.github.alablan.stoneplus.systemd.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * systemd 服务纳管业务状态 (7 态).
 * <p>
 * 与 {@code ProcessBusinessState} (特征匹配纳管) 语义对齐但状态机独立 —
 * systemd 是权威真相源, 无 草稿/待绑定 概念, 但<strong>有追踪丢失</strong>:
 * <ul>
 *     <li>{@link #UNKNOWN} - 未探测 (TO_INSTALL 入口的初始态; 或从未成功同步过)</li>
 *     <li>{@link #RUNNING} - ActiveState=active</li>
 *     <li>{@link #STOPPED} - ActiveState=inactive (含用户主动停止; ≠ FAILED)</li>
 *     <li>{@link #FAILED} - ActiveState=failed (systemd failed 态: 进程崩溃/启动失败, 区别于主动停止)</li>
 *     <li>{@link #TRANSIENT} - activating/deactivating/reloading 瞬态, 下次同步收敛</li>
 *     <li>{@link #AUTO_RESTARTING} - SubState=auto-restart (Restart=always 且进程反复崩溃的
 *         自动重启循环), 与普通 TRANSIENT 严格区分 — 前者是"短暂过渡会收敛", 后者是"持续不稳定需人工干预"</li>
 *     <li>{@link #UNTRACKED} - <strong>追踪丢失</strong>: LoadState=not-found/masked,
 *         远端 unit 已被删除或改名. 与 STOPPED 严格区分 — STOPPED 是"服务在但没跑",
 *         UNTRACKED 是"服务本身没了"</li>
 * </ul>
 *
 * <h2>为什么 AUTO_RESTARTING 必须独立成态</h2>
 * systemd 中 {@code Restart=always} 且进程反复崩溃时, SubState=auto-restart 而
 * ActiveState 仍是 activating — 若并入 TRANSIENT, 用户看到"变更中"会一直等它收敛,
 * 但自动重启循环<strong>永远不会收敛</strong> (拉起即崩), 造成"平台是不是坏了"的误判.
 * 独立成态后: 操作按钮隐藏 (仅可探活), 前端给明确警示"服务可能处于崩溃-自动重启循环",
 * 引导用户查看日志定位崩溃原因.
 *
 * <h2>为什么 UNTRACKED 必须独立成态</h2>
 * {@code systemctl show} 对不存在的 unit 仍返回 <strong>exit 0</strong>, 且
 * {@code ActiveState=inactive}. 若只看 ActiveState 映射, 删除 unit 会静默变成
 * STOPPED — 用户看到"已停止"会误判为正常停止. 故映射必须以 LoadState 优先.
 *
 * <h2>正交维度不进状态机</h2>
 * {@code unit_file_state} (enabled/disabled/masked/static) 是原值快照列, 不与业务态耦合.
 * 注意 {@code load_state} 的 not-found/masked <strong>会</strong>映射到 {@link #UNTRACKED},
 * 其余原值仅作为快照展示.
 *
 * <h2>SSH 失败不改业务态</h2>
 * 探测/操作 SSH 失败时保持原态 (同 processHealthCheck 原则), 等下次同步自愈;
 * 失败原因写 {@code last_sync_success=false} + {@code last_sync_error} 供前端告警.
 *
 * <h2>序列化策略</h2>
 * {@link JsonValue} 与 {@link EnumValue} 同时绑定到 {@link #code}, DB 列与 HTTP 出入参
 * 统一为语义化字符串.
 *
 * @author Yanglf
 */
public enum SystemdServiceState {

    /** 未探测 (TO_INSTALL 入口初始态; 或从未成功同步过) */
    UNKNOWN,
    /** ActiveState=active, 运行中 */
    RUNNING,
    /** ActiveState=inactive, 已停止 (含用户主动停止; ≠ FAILED) */
    STOPPED,
    /** ActiveState=failed, systemd failed 态 (进程崩溃/启动失败) */
    FAILED,
    /** activating/deactivating/reloading 瞬态, 下次同步收敛 */
    TRANSIENT,
    /** SubState=auto-restart (Restart=always 进程反复崩溃的自动重启循环; ≠ TRANSIENT, 永不收敛需人工干预) */
    AUTO_RESTARTING,
    /** LoadState=not-found/masked, 远端 unit 已删除或改名 (追踪丢失; ≠ STOPPED) */
    UNTRACKED;

    /**
     * 是否可执行变更操作 (start / stop / restart).
     * <p>
     * {@code false} 的三个态<strong>仅可探活</strong>:
     * <ul>
     *     <li>{@link #UNKNOWN} — 服务尚未安装 (TO_INSTALL 入口), 启停无对象</li>
     *     <li>{@link #AUTO_RESTARTING} — 自动重启循环中, 启停/重启均无意义 (systemd 正在反复拉起),
     *         且重启无法打断循环, 应先定位崩溃原因</li>
     *     <li>{@link #UNTRACKED} — unit 已不存在, 启停必然失败</li>
     * </ul>
     * 探活始终允许: 它是用户确认"服务装好没有 / unit 回来了没有"的唯一手段.
     * <p>
     * 注意 {@link #TRANSIENT} 返回 {@code true} — 瞬态的细粒度放行策略
     * (restart 放行 / start·stop 拒绝) 由 op 各自的 {@code allowTransient} 开关决定,
     * 本方法只做"是否完全不可操作"的大门槛判定.
     */
    public boolean actionable() {
        return this == RUNNING || this == STOPPED || this == FAILED || this == TRANSIENT;
    }

    @EnumValue
    @JsonValue
    private final String code;

    SystemdServiceState() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}

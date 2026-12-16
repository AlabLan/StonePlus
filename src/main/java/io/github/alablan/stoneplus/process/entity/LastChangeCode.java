package io.github.alablan.stoneplus.process.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 进程纳管状态变更 code (17 种, 含 v1 遗留 {@code @Deprecated START_MATCH_READY}, 详见 {@code docs/SPEC_PROCESS_MANAGEMENT.md §2.3}).
 * <p>
 * 写入 {@code process_managed.last_change_code} 列, 用于:
 * <ul>
 *     <li>UI 详情页"变更原因"展示</li>
 *     <li>运维排障 (grep 某段时间内的失败原因)</li>
 *     <li>v2 漂移检测审计</li>
 * </ul>
 *
 * <h2>分组速记</h2>
 * <ul>
 *     <li>{@code START_*} — 启动路径 (3 种匹配结果 + 1 种执行失败)</li>
 *     <li>{@code BIND_*} — confirm-bind 路径 (首次 / 再次)</li>
 *     <li>{@code STOPPED_*} / {@code STOP_*} — 停止路径 (优雅 / 强制 / 已死 / 超时 / 失败 / 停止后验证失败)</li>
 *     <li>{@code PROCESS_DIED} — 探活发现 PID 死 (v2)</li>
 *     <li>{@code PROCESS_DRIFT_MULTI} — 探活 PID 死 + 候选=N 漂移检测 (v2)</li>
 *     <li>{@code BIND_REBIND_DRIFT} — 探活漂移自动重绑, PID 死 + 候选=1 (v2)</li>
 * </ul>
 *
 * <h2>序列化策略</h2>
 * {@link JsonValue} 与 {@link EnumValue} 同时绑定到 {@link #code}, DB 列与 HTTP 出入参统一为语义化字符串.
 *
 * @author Yanglf
 */
public enum LastChangeCode {

    // ===== START_* 启动路径 =====
    /** 启动命令执行后特征匹配候选=1 → 自动绑定 → ACTIVE (运行态, v2: 不再进 READY 等用户确认) */
    START_MATCH_ACTIVE,
    /** 启动前预匹配发现候选=1 (进程已在运行, 未执行启动命令) → READY 等用户确认绑定 */
    START_PRE_MATCH_READY,
    /** 启动后候选=N (DRAFT/STOPPED/FAILED + start → DRAFT, 多匹配) */
    START_MATCH_MULTI,
    /** 启动后候选=0 (DRAFT/STOPPED/FAILED + start → FAILED, 轮询窗口内仍无候选) */
    START_NO_MATCH_TIMEOUT,
    /** exec_start 命令本身执行失败 */
    START_EXEC_FAILED,
    /** @deprecated v1 遗留: 启动后候选=1 → READY (v2 已拆分为 START_MATCH_ACTIVE / START_PRE_MATCH_READY); 保留枚举值兼容存量 last_change_code 数据 */
    @Deprecated
    START_MATCH_READY,

    // ===== BIND_* confirm-bind 路径 =====
    /** 首次 confirm-bind (main_pid 由 null 变成有值) */
    BIND_FIRST,
    /** 再次 confirm-bind (main_pid 已有值, 重新绑) */
    BIND_REBIND,

    // ===== STOPPED_* / STOP_* 停止路径 =====
    /** 优雅停止 (ACTIVE + stop 默认) */
    STOPPED_BY_USER,
    /** 强制停止 (ACTIVE + stop?force=true) */
    STOPPED_FORCE,
    /** stop 时 PID 已死 (先 kill -0 探测) */
    STOP_ALREADY_DEAD,
    /** stop 总超时 (>10s) */
    STOP_TIMEOUT,
    /** exec_stop 执行失败 */
    STOP_EXEC_FAILED,
    /**
     * 停止后验证失败: stop 命令执行成功 (exit=0), 但重新特征匹配仍发现进程存活
     * (可能被 systemctl / 守护脚本自动拉起, 或 stop 命令未真正生效).
     * 业务态保持 ACTIVE, 不标 STOPPED — 防止"以为停了实际没停"的假象.
     */
    STOP_VERIFY_FAILED,

    // ===== 探活 (v2) =====
    /** 探活发现 PID 死 (且特征匹配候选=0, 转 FAILED) */
    PROCESS_DIED,
    /** 探活发现 PID 死 + 特征匹配候选=N (漂移检测, 转 DRAFT) */
    PROCESS_DRIFT_MULTI,
    /** 探活漂移自动重绑: PID 死 + 特征匹配候选=1 → 自动绑新 PID (保持 ACTIVE) */
    BIND_REBIND_DRIFT;

    @EnumValue
    @JsonValue
    private final String code;

    LastChangeCode() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}
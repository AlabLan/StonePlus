package io.github.alablan.stoneplus.process.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 进程纳管业务状态 (6 态状态机).
 * <p>
 * 详见 {@code docs/SPEC_PROCESS_MANAGEMENT.md §1} — 5 态压到极致 + UNTRACKED 追踪丢失:
 * <ul>
 *     <li>{@link #DRAFT} - 未绑 PID (用户在配置/调特征/准备启动)</li>
 *     <li>{@link #READY} - 启动候选=1, 待 confirm-bind</li>
 *     <li>{@link #ACTIVE} - 已绑 PID, 运行中</li>
 *     <li>{@link #UNTRACKED} - 追踪丢失: 曾经 ACTIVE, 漂移/重启后候选=N, 失去唯一追踪目标 (语义区别于 DRAFT, 转移与 DRAFT 一致)</li>
 *     <li>{@link #STOPPED} - 用户主动停止 (≠ FAILED)</li>
 *     <li>{@link #FAILED} - 异常失败 (启动失败 / 进程意外死 / 探活失败)</li>
 * </ul>
 *
 * <h2>UNTRACKED vs DRAFT (2026-08-28 决策)</h2>
 * DRAFT 的语义是"用户创建的草稿" (配置中/没启动过); UNTRACKED 是"曾经追踪正常, 现在
 * 候选分裂失去唯一目标" (探活漂移 PROCESS_DRIFT_MULTI / 重启后 START_MATCH_MULTI).
 * 两者运维含义完全不同, 分开避免列表里 DRAFT 误导用户 "我什么时候建了个草稿?".
 * <strong>状态转移完全一致</strong>: 可 start (重新拉起) / 可 confirm-bind (候选唯一直接绑回) /
 * restart 拒绝 / 探活 SKIPPED (非 ACTIVE 不探).
 *
 * <h2>为什么没有 STARTING / FINDING 等瞬时态</h2>
 * 瞬时过渡态由 task 框架追踪, 不污染业务状态机 — UI 按钮可用性只看 {@code business_state}.
 *
 * <h2>序列化策略</h2>
 * {@link JsonValue} 与 {@link EnumValue} 同时绑定到 {@link #code}, DB 列与 HTTP 出入参统一为语义化字符串,
 * 前端可"复制粘贴回填" (例如 VO 的 {@code "DRAFT"} 直接作为 query 参数回传).
 *
 * @author Yanglf
 */
public enum ProcessBusinessState {

    /** 未绑 PID (用户在配置/调特征/准备启动) */
    DRAFT,
    /** 启动候选=1, 待 confirm-bind */
    READY,
    /** 已绑 PID, 运行中 */
    ACTIVE,
    /** 追踪丢失: 曾经 ACTIVE, 漂移/重启后候选=N, 失去唯一追踪目标 (转移与 DRAFT 一致) */
    UNTRACKED,
    /** 用户主动停止 (≠ FAILED) */
    STOPPED,
    /** 异常失败 (启动失败 / 进程意外死 / 探活失败) */
    FAILED;

    @EnumValue
    @JsonValue
    private final String code;

    ProcessBusinessState() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}
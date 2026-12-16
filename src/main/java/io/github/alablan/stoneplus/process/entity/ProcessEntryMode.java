package io.github.alablan.stoneplus.process.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 进程纳管入口模式 (创建维度, 与 {@link ProcessBusinessState} 正交).
 * <p>
 * 详见 {@code docs/SPEC_PROCESS_MANAGEMENT.md §2.2} — 仅记录"用户创建时选的入口",
 * <strong>不影响后续状态转移</strong>. 两种入口进入 DRAFT 后行为完全一致.
 *
 * <h2>两种入口</h2>
 * <ul>
 *     <li>{@link #RUNNING} - 纳管已在跑的服务 (execStart 选填, 可后补)</li>
 *     <li>{@link #PENDING} - 纳管后启动 (execStart 必填)</li>
 * </ul>
 *
 * <h2>序列化策略</h2>
 * {@link JsonValue} 与 {@link EnumValue} 同时绑定到 {@link #code}, DB 列与 HTTP 出入参统一为语义化字符串.
 *
 * @author Yanglf
 */
public enum ProcessEntryMode {

    /** 纳管已在跑的服务 (execStart 选填, 可后补) */
    RUNNING,
    /** 纳管后启动 (execStart 必填) */
    PENDING;

    @EnumValue
    @JsonValue
    private final String code;

    ProcessEntryMode() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}
package io.github.alablan.stoneplus.systemd.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * systemd 服务纳管入口模式 (创建维度, 与 {@link SystemdServiceState} 正交).
 * <p>
 * 镜像 {@code ProcessEntryMode}: 仅记录"用户创建时选的入口", 后续状态一律由
 * {@code systemctl show} 查询结果刷新, 不因入口不同而走不同状态机.
 *
 * <h2>两种入口</h2>
 * <ul>
 *     <li>{@link #EXISTING} - 纳管远端<strong>已存在</strong>的 unit:
 *         创建页先拉远端 unit 列表供选择, 选中后纳管并<strong>立即触发一次探活</strong>,
 *         直接落真实业务态 (RUNNING / STOPPED / FAILED ...)</li>
 *     <li>{@link #TO_INSTALL} - <strong>先录入、后装服务</strong>:
 *         用户手填 unit 名, 纳管即落 {@link SystemdServiceState#UNKNOWN}.
 *         该态下<strong>不可启停重启, 探活必然失败</strong> (服务还没装),
 *         等用户去机器上装好后探活即转真实态</li>
 * </ul>
 *
 * <h2>为什么 UNKNOWN 必须区别于 STOPPED</h2>
 * STOPPED = "服务在, 但没跑" (可启动); UNKNOWN = "服务还没装 / 从没同步成功过"
 * (启动无意义). 两者在前端必须给出不同的提示与可用操作, 否则用户会对着
 * 一个根本不存在的服务点"启动".
 *
 * <h2>序列化策略</h2>
 * {@link JsonValue} 与 {@link EnumValue} 同时绑定到 {@link #code}, DB 列与 HTTP 出入参
 * 统一为语义化字符串.
 *
 * @author Yanglf
 */
public enum SystemdEntryMode {

    /** 纳管远端已存在的 unit (选 unit → 纳管 → 立即探活落真实态) */
    EXISTING,
    /** 先录入后装服务 (手填 unit 名 → 纳管即 UNKNOWN, 仅可探活) */
    TO_INSTALL;

    @EnumValue
    @JsonValue
    private final String code;

    SystemdEntryMode() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}

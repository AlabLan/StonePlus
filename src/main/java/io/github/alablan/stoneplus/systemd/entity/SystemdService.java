package io.github.alablan.stoneplus.systemd.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;
import java.time.Instant;

/**
 * systemd 服务纳管主表 (1 行 = 1 个被纳管的远端 systemd unit).
 * <p>
 * 与 {@code process_managed} (特征匹配纳管) 并行的独立业务域:
 * systemd 是权威真相源, 无特征匹配/绑定流程 — 录入 主机+账号+unit 名,
 * 通过解析 {@code systemctl show} 输出刷新状态快照.
 *
 * <h2>字段分组</h2>
 * <ul>
 *     <li>归属: {@code hostId} / {@code accountId}</li>
 *     <li>用户配置: {@code unitName} / {@code entryMode}</li>
 *     <li>业务状态: {@code serviceState} (6 态, 详见 {@link SystemdServiceState})</li>
 *     <li>systemctl 快照 (正交维度, 原值落库): {@code loadState} /
 *     {@code unitFileState} / {@code subState} / {@code mainPid} / {@code description}</li>
 *     <li>审计: {@code lastChangeCode} / {@code lastChangeMessage} / {@code lastSyncAt}</li>
 *     <li>同步结果 (与业务态正交): {@code lastSyncSuccess} / {@code lastSyncError}</li>
 * </ul>
 *
 * <h2>同步结果与业务态正交</h2>
 * 探测/命令失败<strong>不改 {@code serviceState}</strong> (保"下次同步自愈"语义),
 * 但写 {@code lastSyncSuccess=false} + {@code lastSyncError}, 让前端能明确告诉用户
 * "上次同步失败: SSH 认证失败" — 失败可见, 状态不乱.
 *
 * <h2>字段策略</h2>
 * 快照字段全部 {@link FieldStrategy#ALWAYS}: 每次 applySnapshot 全量刷新,
 * 允许"清空"语义 (如停止后 main_pid 归空). 归属字段 (hostId/accountId/unitName)
 * 用默认策略防止误清空.
 *
 * <h2>不维护外键</h2>
 * 无外键约束, 级联删除在 {@code @Transactional} 业务层手工保证
 * (host 删 / account 删 → 级联清本表; 本表删 → 清 systemd_label_relation).
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("systemd_service")
public class SystemdService extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 所属 host.id (逻辑外键) */
    @TableField("host_id")
    private String hostId;

    /** 所属 host_account.id (逻辑外键, SSH 执行账号; 启停需特权账号, 探测任意账号) */
    @TableField("account_id")
    private String accountId;

    /** systemd unit 名 (同 host 下唯一; 校验字符集后直接拼命令, 不 shellQuote) */
    @TableField("unit_name")
    private String unitName;

    /**
     * 纳管入口 (详见 {@link SystemdEntryMode}).
     * <p>
     * 仅记录用户创建时选的入口, 不影响后续状态刷新逻辑;
     * 前端据此在创建完成页给出差异化提示 (TO_INSTALL 需告知"装好服务后再来探活").
     */
    @TableField("entry_mode")
    private SystemdEntryMode entryMode;

    /** systemctl show 的 Description 快照 (字段策略 ALWAYS: 重新同步允许清空) */
    @TableField(value = "description", updateStrategy = FieldStrategy.ALWAYS)
    private String description;

    /** 6 业务态 (详见 {@link SystemdServiceState}) */
    @TableField("service_state")
    private SystemdServiceState serviceState;

    /** LoadState 原值快照 (loaded / not-found / masked / error; ALWAYS: 同步全量刷新) */
    @TableField(value = "load_state", updateStrategy = FieldStrategy.ALWAYS)
    private String loadState;

    /** UnitFileState 原值快照 (enabled / disabled / masked / static) */
    @TableField(value = "unit_file_state", updateStrategy = FieldStrategy.ALWAYS)
    private String unitFileState;

    /** SubState 原值快照 (running / dead / failed / activating ...) */
    @TableField(value = "sub_state", updateStrategy = FieldStrategy.ALWAYS)
    private String subState;

    /** MainPID 快照 (0 落 NULL; 停止后清空; ALWAYS 保证 setNull 生效) */
    @TableField(value = "main_pid", updateStrategy = FieldStrategy.ALWAYS)
    private Integer mainPid;

    /** 最近一次变更 code (START_OK / STOP_OK / SYNC_OK / *_CMD_FAILED 等, 字符串非枚举) */
    @TableField("last_change_code")
    private String lastChangeCode;

    /** 最近一次变更 message (ALWAYS: 允许刷新为空) */
    @TableField(value = "last_change_message", updateStrategy = FieldStrategy.ALWAYS)
    private String lastChangeMessage;

    /**
     * 最近一次成功探测时间 UTC (失败<strong>不刷新</strong>, 保留上次成功时刻).
     * <p>
     * 写入用 {@link io.github.alablan.stoneplus.common.handler.UtcInstantTypeHandler}.
     */
    @TableField("last_sync_at")
    private Instant lastSyncAt;

    /**
     * 最近一次同步是否成功 ({@code null} = 从未同步过).
     * <p>
     * 与 {@code serviceState} 正交: 失败只标这里, 不动业务态, 保自愈语义的同时让失败可见.
     * 成功同步后置 {@code true} 并清空 {@link #lastSyncError}.
     */
    @TableField(value = "last_sync_success", updateStrategy = FieldStrategy.ALWAYS)
    private Boolean lastSyncSuccess;

    /**
     * 最近一次同步失败原因 (SSH 连不上 / 非 systemd 主机 / systemctl 报错等).
     * <p>
     * 成功同步时清空 (ALWAYS 策略保证 setNull 生效). 前端据此展示告警条.
     */
    @TableField(value = "last_sync_error", updateStrategy = FieldStrategy.ALWAYS)
    private String lastSyncError;
}

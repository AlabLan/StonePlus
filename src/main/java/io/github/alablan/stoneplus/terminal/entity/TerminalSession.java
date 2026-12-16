package io.github.alablan.stoneplus.terminal.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;

/**
 * WebShell 终端会话审计实体.
 * <p>
 * 一行 = 一次浏览器终端会话. 字段与 {@code terminal_session} 表一一对应,
 * 设计取舍见迁移脚本 V12 头部注释.
 * <p>
 * {@code endedAt == null} 即会话进行中 — 不设独立 status 列, 单一事实来源.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("terminal_session")
public class TerminalSession extends BaseEntity {

    @TableField("user_id")
    private String userId;

    /** 冗余登录名快照 — 用户改名不影响历史 */
    @TableField("username")
    private String username;

    /** 当时的角色快照 (角色码逗号拼接, g 行现查快照) */
    @TableField("user_role")
    private String userRole;

    @TableField("client_ip")
    private String clientIp;

    @TableField("host_id")
    private String hostId;

    @TableField("host_ip")
    private String hostIp;

    @TableField("ssh_port")
    private Integer sshPort;

    /** 可为 null (账号已删除) */
    @TableField("host_account_id")
    private String hostAccountId;

    @TableField("ssh_username")
    private String sshUsername;

    @TableField("started_at")
    private Instant startedAt;

    /** null = 进行中 */
    @TableField("ended_at")
    private Instant endedAt;

    @TableField("duration_ms")
    private Long durationMs;

    @TableField("command_count")
    private Integer commandCount;

    /** CloseReason.name(); null = 进行中 */
    @TableField("end_reason")
    private String endReason;
}

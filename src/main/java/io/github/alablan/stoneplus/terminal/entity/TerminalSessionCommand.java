package io.github.alablan.stoneplus.terminal.entity;

import io.github.alablan.stoneplus.common.base.CreateOnlyBaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;

/**
 * WebShell 会话内命令审计实体 — insert-only.
 * <p>
 * 一行 = 会话内执行的一条命令. {@code command} 已经过脱敏链
 * (疑似密码替换为 ******), {@code redacted=1} 标记发生过替换.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("terminal_session_command")
public class TerminalSessionCommand extends CreateOnlyBaseEntity {

    @TableField("session_id")
    private String sessionId;

    /** 会话内第几条, 从 1 开始 */
    @TableField("seq")
    private Integer seq;

    /** 相对会话开始的时间偏移 (毫秒) */
    @TableField("elapsed_ms")
    private Long elapsedMs;

    /** 命令文本 (疑似密码已脱敏, 超 4KB 截断) */
    @TableField("command")
    private String command;

    @TableField("redacted")
    private Boolean redacted;
}

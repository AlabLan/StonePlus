package io.github.alablan.stoneplus.terminal.audit;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.ssh.shell.CloseReason;
import io.github.alablan.stoneplus.terminal.ManagedSession;
import io.github.alablan.stoneplus.terminal.entity.TerminalSession;
import io.github.alablan.stoneplus.terminal.entity.TerminalSessionCommand;
import io.github.alablan.stoneplus.terminal.mapper.TerminalSessionCommandMapper;
import io.github.alablan.stoneplus.terminal.mapper.TerminalSessionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * 终端审计持久化 — {@code ShellSessionListener} 的落地端.
 * <p>
 * 由 {@code AuditShellSessionListener} 调用, 业务层不直接使用.
 * 写入失败由 Listener 侧兜底 (吞掉 + 告警日志) — <b>审计失败绝不影响终端可用性</b>,
 * 但日志会留痕, 便于发现"审计悄悄失效"这类问题.
 *
 * <h2>乐观锁</h2>
 * <p>
 * {@code recordClosed} 走 selectById → 改字段 → updateById,
 * version 由查询结果带回 — 与项目"更新时同步 existing.getVersion()"约定一致.
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
// 跟随功能开关: 仅被 AuditShellSessionListener (同条件) 引用
@ConditionalOnProperty(name = "stone-plus.terminal.enabled", havingValue = "true", matchIfMissing = false)
public class TerminalAuditService {

    private final TerminalSessionMapper sessionMapper;
    private final TerminalSessionCommandMapper commandMapper;
    private final StonePlusProperties properties;
    /** v3: 角色快照改从 g 行现查 (CurrentUser 不再携带主角色; 多角色逗号拼接) */
    private final io.github.alablan.stoneplus.permission.service.IUserRoleBindingService bindingService;

    /** 会话建立时刻的角色快照 (g 行现查, 逗号拼接; 无绑定 = 空串). */
    private String roleSnapshot(io.github.alablan.stoneplus.auth.CurrentUser user) {
        return String.join(",", bindingService.getUserRoleCodes(user.userId()));
    }

    /** 会话建立 — 建连成功后立即落一条 ended_at=NULL 的进行中记录 */
    public void recordOpened(ManagedSession ms) {
        TerminalSession e = new TerminalSession();
        // 显式用会话 id 作主键: shell 会话与审计记录 1:1 同源, closed 时按主键回填
        e.setId(ms.getSessionId());
        e.setUserId(ms.getUser().userId());
        e.setUsername(ms.getUser().username());
        e.setUserRole(roleSnapshot(ms.getUser()));
        e.setClientIp(ms.getClientIp());
        e.setHostId(ms.getHostId());
        e.setHostIp(ms.getHostIp());
        e.setSshPort(ms.getSshPort());
        e.setHostAccountId(ms.getHostAccountId());
        e.setSshUsername(ms.getSshUsername());
        e.setStartedAt(Instant.ofEpochMilli(ms.getStartedAtMillis()));
        e.setCommandCount(0);
        sessionMapper.insert(e);
    }

    /** 命令落库 — 入站管道每产出一条完整命令调用一次 */
    public void recordCommand(ManagedSession ms, String command, boolean redacted, long elapsedMs) {
        TerminalSessionCommand c = new TerminalSessionCommand();
        c.setSessionId(ms.getSessionId());
        // incrementCommandCount 已在 fireCommand 里执行, 当前值即本条序号 (1-based)
        c.setSeq((int) ms.getCommandCount().get());
        c.setElapsedMs(elapsedMs);
        c.setCommand(truncate(command));
        c.setRedacted(redacted);
        commandMapper.insert(c);
    }

    /** 会话结束 — 回填终态 (任何结束原因都会到达, 含建连失败) */
    public void recordClosed(ManagedSession ms, CloseReason reason, long durationMs, long commandCount) {
        TerminalSession e = sessionMapper.selectById(ms.getSessionId());
        if (e == null) {
            // 建连失败时 recordOpened 未落库 (会话从未"进行中"), 补一条失败记录,
            // 让审计闭环: 有尝试、有失败原因、有耗时
            log.debug("[terminal-audit] 会话 {} 无进行中记录 (建连失败路径), 补记 CLOSED", ms.getSessionId());
            e = new TerminalSession();
            e.setId(ms.getSessionId());
            e.setUserId(ms.getUser().userId());
            e.setUsername(ms.getUser().username());
            e.setUserRole(roleSnapshot(ms.getUser()));
            e.setClientIp(ms.getClientIp());
            e.setHostId(ms.getHostId());
            e.setHostIp(ms.getHostIp());
            e.setSshPort(ms.getSshPort());
            e.setHostAccountId(ms.getHostAccountId());
            e.setSshUsername(ms.getSshUsername());
            // 用会话建立的真实时刻, 而非当前时刻 — 否则 started_at 会比 ended_at 晚,
            // duration_ms 与 started/ended 自相矛盾 (建连卡了 14 秒失败的会话
            // 会被记成"瞬间失败"), 排障时无法区分两种失败形态
            e.setStartedAt(Instant.ofEpochMilli(ms.getStartedAtMillis()));
            e.setCommandCount(0);
        }
        e.setEndedAt(Instant.now());
        e.setDurationMs(durationMs);
        e.setEndReason(reason.name());
        e.setCommandCount((int) commandCount);
        sessionMapper.updateById(e);
    }

    /** 截断后缀 — 计入列宽预算, 防止截断后总字符数仍超出 varchar 列宽 */
    private static final String TRUNCATE_SUFFIX = "…(truncated)";

    /**
     * {@code terminal_session_command.command} 列容量 (TEXT, 64KB 字节).
     * 防御性钳制: maxCommandBytes 调大到超过 TEXT 容量时, 截断预算取二者较小值,
     * 保证总字节数 (含后缀) 永不超过列容量.
     */
    private static final int COMMAND_COLUMN_BYTES = 65535;

    /** 单条命令截断 — 与 {@code CommandRecord} 的 4KB 截断口径一致 */
    private String truncate(String command) {
        int maxBytes = properties.getTerminal().getLimits().getMaxCommandBytes();
        byte[] bytes = command.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= maxBytes) {
            return command;
        }
        // 预算: 配置上限与列容量 (扣掉后缀占用) 取小 — 否则 maxCommandBytes 调大超过
        // TEXT 容量后, 截断结果 + 后缀会超列容量, insert 直接失败, 审计静默丢失
        int budget = Math.min(maxBytes, COMMAND_COLUMN_BYTES)
                - TRUNCATE_SUFFIX.getBytes(StandardCharsets.UTF_8).length;
        if (budget < 0) {
            budget = 0;
        }
        int end = Math.min(budget, bytes.length);
        // 按字节截断可能切碎多字节字符 — 回退到最近的字符边界
        while (end > 0 && (bytes[end] & 0xC0) == 0x80) {
            end--;
        }
        return new String(bytes, 0, end, StandardCharsets.UTF_8) + TRUNCATE_SUFFIX;
    }
}

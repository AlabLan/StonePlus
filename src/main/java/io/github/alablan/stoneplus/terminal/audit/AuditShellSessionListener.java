package io.github.alablan.stoneplus.terminal.audit;

import io.github.alablan.stoneplus.ssh.shell.CloseReason;
import io.github.alablan.stoneplus.terminal.ManagedSession;
import io.github.alablan.stoneplus.terminal.ShellSessionListener;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 审计监听器 — Observer 实现, 把会话事件桥接到 {@link TerminalAuditService}.
 * <p>
 * 每个回调都整体 try-catch: 审计是旁路能力, 任何异常 (DB 抖动 / 表锁)
 * 只允许丢审计记录, 不允许影响终端会话本身 — Manager 侧已有异常隔离,
 * 这里再兜一层是为了让"审计失败"在本类日志里就有据可查, 不用翻 Manager 日志.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
// 跟随功能开关: 由 ShellSessionManager (同条件) 注入
@ConditionalOnProperty(name = "stone-plus.terminal.enabled", havingValue = "true", matchIfMissing = false)
public class AuditShellSessionListener implements ShellSessionListener {

    private final TerminalAuditService auditService;

    @Override
    public void onOpened(ManagedSession session) {
        try {
            auditService.recordOpened(session);
        } catch (Exception e) {
            log.warn("[terminal-audit] 会话开启落库失败: id={} {}",
                    session.getSessionId(), e.toString());
        }
    }

    @Override
    public void onCommand(ManagedSession session, String command, boolean redacted, long elapsedMs) {
        try {
            auditService.recordCommand(session, command, redacted, elapsedMs);
        } catch (Exception e) {
            log.warn("[terminal-audit] 命令落库失败: session={} cmd={}",
                    session.getSessionId(), command);
        }
    }

    @Override
    public void onClosed(ManagedSession session, CloseReason reason, long durationMs, long commandCount) {
        try {
            auditService.recordClosed(session, reason, durationMs, commandCount);
        } catch (Exception e) {
            log.warn("[terminal-audit] 会话关闭落库失败: id={} reason={}",
                    session.getSessionId(), reason, e);
        }
    }
}

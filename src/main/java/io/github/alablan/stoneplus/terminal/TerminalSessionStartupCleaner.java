package io.github.alablan.stoneplus.terminal;

import io.github.alablan.stoneplus.ssh.shell.CloseReason;
import io.github.alablan.stoneplus.terminal.entity.TerminalSession;
import io.github.alablan.stoneplus.terminal.mapper.TerminalSessionMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * 启动时清理"幽灵"进行中会话 — kill -9 / 断电等硬崩溃的审计兜底.
 * <p>
 * 进程被 SIGKILL 时 {@code ShellSessionManager.destroy()} 不会执行 (无
 * {@code @PreDestroy}), {@code terminal_session} 会留下 {@code ended_at IS NULL}
 * 的进行中记录 (幽灵会话), 使"今天开了多少终端"等审计统计失真. 本组件每次启动
 * 把<b>本次启动时刻之前</b>仍未结束的会话批量补终态 ({@link CloseReason#SERVER_CRASH}).
 * <p>
 * <b>判据为什么是"启动时刻为界"而不是固定阈值</b>: 进程存活期间 idle reaper +
 * max-lifetime 保证不存在超长进行中会话, 因此"启动前已存在 + ended_at IS NULL"
 * 必然是上次进程崩溃留下的, 无需心跳字段; {@code boundary} 取运行时刻 (而非更早),
 * 避免误伤启动瞬间新建立的会话.
 * <p>
 * <b>单实例假设</b>: 多实例部署时其它实例的活会话也满足该条件, 会误清 —
 * 本项目明确单实例部署; 未来多实例需引入实例归属 (app_instance_id) 再启用.
 * <p>
 * <b>刻意不加 {@code @ConditionalOnProperty(enabled)}</b>: 清的是历史崩溃遗留,
 * 与"当前功能是否启用"解耦 — 若功能曾开启、后置 enabled=false, 最后一次崩溃
 * 留下的幽灵记录仍应在本次启动被清掉 (与链路 bean 的口径不一致是有意为之).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TerminalSessionStartupCleaner implements ApplicationRunner {

    private final TerminalSessionMapper sessionMapper;

    @Override
    public void run(ApplicationArguments args) {
        Instant boundary = Instant.now();
        int cleaned = sessionMapper.update(null, new LambdaUpdateWrapper<TerminalSession>()
                .isNull(TerminalSession::getEndedAt)
                .lt(TerminalSession::getStartedAt, boundary)
                .set(TerminalSession::getEndedAt, Instant.now())
                .set(TerminalSession::getEndReason, CloseReason.SERVER_CRASH.name())
                // started_at/ended_at 为 UTC datetime — 秒差再乘 1000 对齐 duration_ms
                .setSql("duration_ms = TIMESTAMPDIFF(SECOND, started_at, ended_at) * 1000"));
        if (cleaned > 0) {
            log.warn("[terminal-audit] 启动清理: {} 条硬崩溃遗留的进行中会话已补终态 (SERVER_CRASH)", cleaned);
        } else {
            log.debug("[terminal-audit] 启动清理: 无遗留进行中会话");
        }
    }
}

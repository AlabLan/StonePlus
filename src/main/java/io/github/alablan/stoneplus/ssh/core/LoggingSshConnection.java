package io.github.alablan.stoneplus.ssh.core;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * {@link SshConnection} 装饰器: 自动记录每条 exec 命令的 I/O.
 * <p>
 * Pipeline.runSingle 创建连接后包装一层, SshTask 代码无感知.
 * 执行完后调 {@link #drainRecords()} 取走日志.
 * <p>
 * stdout/stderr 超过 {@link #MAX_INLINE_BYTES} (4KB) 时截断, 追加 "(truncated)" 标记.
 * 大输出落盘功能暂不实现 (DEMO 阶段), path 字段恒为 null.
 *
 * @author Yanglf
 */
public class LoggingSshConnection implements SshConnection {

    private final SshConnection delegate;
    private final List<CommandRecord> records = new ArrayList<>();

    /** 内联输出上限 4KB */
    private static final int MAX_INLINE_BYTES = 4 * 1024;

    public LoggingSshConnection(SshConnection delegate) {
        this.delegate = delegate;
    }

    @Override
    public CommandResult exec(String command, String input, long timeoutMs) {
        Instant start = Instant.now();
        try {
            CommandResult result = delegate.exec(command, input, timeoutMs);
            long ms = Duration.between(start, Instant.now()).toMillis();
            records.add(new CommandRecord(
                    records.size() + 1,
                    command,
                    result.exitCode(),
                    truncate(result.stdout()),
                    truncate(result.stderr()),
                    ms,
                    null  // DEMO 阶段不落盘
            ));
            return result;
        } catch (Exception e) {
            // 异常路径 (超时 / 连接断开) 也要留痕 — 否则任务失败但看不到发起的命令 (v1 实测踩坑)
            long ms = Duration.between(start, Instant.now()).toMillis();
            records.add(new CommandRecord(
                    records.size() + 1,
                    command,
                    -1,  // 异常标记
                    null,
                    truncate(e.getMessage()),
                    ms,
                    null
            ));
            throw e;
        }
    }

    /** 取走日志 (Pipeline 执行完后调用) */
    public List<CommandRecord> drainRecords() {
        return List.copyOf(records);
    }

    private static String truncate(String s) {
        if (s == null) return null;
        if (s.length() <= MAX_INLINE_BYTES) return s;
        return s.substring(0, MAX_INLINE_BYTES) + "\n...(truncated, " + s.length() + " bytes total)";
    }

    // ============== 其余方法委托 delegate ==============

    @Override
    public HostIdentity identity() {
        return delegate.identity();
    }

    @Override
    public boolean isConnected() {
        return delegate.isConnected();
    }

    @Override
    public void close() {
        delegate.close();
    }
}

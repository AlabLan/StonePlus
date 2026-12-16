package io.github.alablan.stoneplus.support;

import org.apache.sshd.server.Environment;
import org.apache.sshd.server.ExitCallback;
import org.apache.sshd.server.channel.ChannelSession;
import org.apache.sshd.server.command.Command;
import org.apache.sshd.server.command.CommandFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * in-JVM SSH 服务器的"罐头命令"工厂.
 * <p>
 * 用途: 测试中无需真实 Linux, 用程序预设命令 → (stdout, stderr, exitCode, sleepMs,
 * disconnectMidway) 映射, 让 Apache MINA sshd 立刻/延迟返回, JSch 客户端拿到与真实
 * 服务器一致的 SSH 协议响应.
 * <p>
 * 用法:
 * <pre>{@code
 *   CannedCommands commands = CannedCommands.builder()
 *       .on("echo OK", CannedCommands.Output.ok())
 *       .on("slow", CannedCommands.Output.okWithSleep("payload", 2000))   // 反压测试
 *       .on("hang", CannedCommands.Output.failWithSleep("timeout", 124, 5000))
 *       .on("bad", CannedCommands.Output.disconnectMidway("half"))         // 断连模拟
 *       .build();
 *   EmbeddedSshdExtension.commands(commands);
 * }</pre>
 *
 * <h2>线程安全</h2>
 * 底层 {@code ConcurrentHashMap}, 多测试类共享时不会互相覆盖 (各自创建新 builder).
 *
 * <h2>不模拟的内容</h2>
 * 仅模拟命令 stdout/stderr/exitCode/sleep/disconnect. auth 失败、连接拒绝、网络超时由
 * {@link EmbeddedSshdExtension} 的 PasswordAuthenticator / 端口配置模拟.
 *
 * @author Yanglf
 */
public final class CannedCommands {

    /**
     * 单条命令的响应.
     * <p>
     * 不可变 record; 通过静态工厂构造.
     *
     * @param stdout           标准输出内容 (可为 null 或空)
     * @param stderr           标准错误内容 (可为 null 或空)
     * @param exitCode         进程退出码; 0=成功, 127=command not found
     * @param sleepMs          命令执行前在 sshd 线程内 sleep 的毫秒数; 0=立即返回
     *                         (用于反压测试, 制造慢响应让 sshExecutor 队列堆积)
     * @param disconnectMidway true=写完 stdout 后立即抛 IOException 模拟网络断连
     *                         (JSch 客户端会拿到半截 stdout + 连接异常,
     *                         用于验证 permit 在异常路径下的释放)
     */
    public record Output(
            String stdout,
            String stderr,
            int exitCode,
            long sleepMs,
            boolean disconnectMidway) {

        /** 3 参构造器: sleepMs / disconnectMidway 取默认值 (0 / false), 多数反压测试够用. */
        public Output(String stdout, String stderr, int exitCode) {
            this(stdout, stderr, exitCode, 0L, false);
        }

        /** 4 参构造器: disconnectMidway 取默认值 false, 用于不需要模拟断连的场景. */
        public Output(String stdout, String stderr, int exitCode, long sleepMs) {
            this(stdout, stderr, exitCode, sleepMs, false);
        }

        public static Output ok(String stdout) {
            return new Output(stdout, "", 0, 0L, false);
        }

        public static Output ok() {
            return new Output("OK\n", "", 0, 0L, false);
        }

        public static Output fail(String stderr, int exitCode) {
            return new Output("", stderr, exitCode, 0L, false);
        }

        public static Output commandNotFound() {
            return new Output("", "command not found\n", 127, 0L, false);
        }

        /**
         * 成功响应 + sleep 时长 (反压测试核心).
         * <p>
         * 行为: 立刻写 stdout 到 client, 然后 sleep N ms, 最后 callback.onExit(0).
         * JSch 客户端会先读到 stdout, 再轮询 channel.isClosed() 等 sleep 结束 —
         * 此时 sshExecutor 线程被钉住, 正是反压想测的状态.
         */
        public static Output okWithSleep(String stdout, long sleepMs) {
            return new Output(stdout, "", 0, sleepMs, false);
        }

        /**
         * 失败响应 + sleep 时长 (COMMAND_TIMEOUT 路径模拟).
         * <p>
         * 行为: sleep N ms 后写 stderr + callback.onExit(code). JSch 客户端在
         * sleep 期间被 OperationContext.timeout 切断 → COMMAND_TIMEOUT category.
         */
        public static Output failWithSleep(String stderr, int exitCode, long sleepMs) {
            return new Output("", stderr, exitCode, sleepMs, false);
        }

        /**
         * 半截 stdout 后断连 (NETWORK_ERROR 模拟).
         * <p>
         * 行为: 写 partialStdout 后抛 IOException, sshd 内部 callback.onExit(-1, msg).
         * JSch 客户端拿到半截数据 + 后续读取失败 → SshException + NETWORK_ERROR.
         */
        public static Output disconnectMidway(String partialStdout) {
            return new Output(partialStdout, "", 0, 0L, true);
        }
    }

    private final Map<String, Output> exactMatches = new ConcurrentHashMap<>();
    private volatile Output defaultOutput = Output.commandNotFound();

    private CannedCommands() {}

    public static Builder builder() {
        return new Builder();
    }

    /** 直接构造一个空 commands, 默认 command-not-found. */
    public static CannedCommands empty() {
        return new CannedCommands();
    }

    /** 查响应. 未注册的命令走 {@link #defaultOutput}. */
    public Output findResponse(String command) {
        Output hit = exactMatches.get(command);
        return hit != null ? hit : defaultOutput;
    }

    /**
     * 返回绑定本实例的 {@link CommandFactory}.
     * <p>
     * 每次调用返回新实例 (避免多 CannedCommands 互相覆盖). 这样测试代码可以构造多个
     * 互不干扰的 CannedCommands, 各自走自己的命令映射.
     */
    public CommandFactory toCommandFactory() {
        return new CannedCommandFactory(this);
    }

    // ============== Builder ==============

    public static final class Builder {
        private final CannedCommands target = new CannedCommands();

        /** 精确匹配 (整条命令字符串 equals). */
        public Builder on(String command, Output output) {
            target.exactMatches.put(command, output);
            return this;
        }

        /** 快捷: 命令成功 + 自定义 stdout. */
        public Builder onOk(String command, String stdout) {
            return on(command, Output.ok(stdout));
        }

        /** 快捷: 命令失败 + 自定义 stderr. */
        public Builder onFail(String command, String stderr, int exitCode) {
            return on(command, Output.fail(stderr, exitCode));
        }

        /** 兜底响应: 未注册的命令走这里. 默认 command-not-found. */
        public Builder defaultOutput(Output output) {
            target.defaultOutput = output;
            return this;
        }

        public CannedCommands build() {
            return target;
        }
    }

    // ============== CommandFactory ==============

    /**
     * CommandFactory 持有父 CannedCommands 引用, 不依赖全局 singleton —
     * 测试代码多个 CannedCommands 实例互不干扰, 也避免 static 状态污染.
     */
    private static final class CannedCommandFactory implements CommandFactory {
        private final CannedCommands parent;

        CannedCommandFactory(CannedCommands parent) {
            this.parent = parent;
        }

        @Override
        public Command createCommand(ChannelSession channel, String command) {
            return new CannedCommand(parent, command);
        }
    }

    // ============== Command 实现 ==============

    private static final class CannedCommand implements Command {
        private final CannedCommands parent;
        private final String command;
        private OutputStream out;
        private OutputStream err;
        private ExitCallback callback;

        CannedCommand(CannedCommands parent, String command) {
            this.parent = parent;
            this.command = command;
        }

        @Override
        public void setInputStream(InputStream in) {
            // JSch 客户端不会对 "echo OK" 等无 stdin 命令写入, 忽略
        }

        @Override
        public void setOutputStream(OutputStream out) {
            this.out = out;
        }

        @Override
        public void setErrorStream(OutputStream err) {
            this.err = err;
        }

        @Override
        public void setExitCallback(ExitCallback callback) {
            this.callback = callback;
        }

        @Override
        public void start(ChannelSession session, Environment env) throws IOException {
            Output response = parent.findResponse(command);
            try {
                // 1. 写 stdout (可选: 写一半模拟断连)
                if (response.stdout() != null && !response.stdout().isEmpty()) {
                    out.write(response.stdout().getBytes(StandardCharsets.UTF_8));
                    if (response.disconnectMidway()) {
                        // 模拟网络断连: 抛 IOException 让 sshd 关 channel
                        throw new IOException("simulated channel disconnect");
                    }
                }

                // 2. sleep (反压测试核心 — 阻塞 sshd 线程, JSch 客户端 isClosed() 一直 false)
                if (response.sleepMs() > 0) {
                    try {
                        Thread.sleep(response.sleepMs());
                    } catch (InterruptedException ie) {
                        // JSch 在 OperationContext.timeout 时会 disconnect channel,
                        // 中断会传到本线程. 立即以 -1 退出, 模拟连接被切断.
                        Thread.currentThread().interrupt();
                        callback.onExit(-1, "interrupted");
                        return;
                    }
                }

                // 3. 写 stderr
                if (response.stderr() != null && !response.stderr().isEmpty()) {
                    err.write(response.stderr().getBytes(StandardCharsets.UTF_8));
                }
                out.flush();
                err.flush();

                // 4. 退出回调 (正常路径)
                callback.onExit(response.exitCode());
            } catch (IOException e) {
                // disconnectMidway 抛到这里, 走 -1 退出
                callback.onExit(-1, e.getMessage());
            }
        }

        @Override
        public void destroy(ChannelSession session) {
            // 同步执行完毕, 释放语义. 无需等待异步清理.
        }
    }
}
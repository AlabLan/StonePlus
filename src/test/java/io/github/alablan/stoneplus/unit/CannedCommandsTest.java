package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.CannedCommands.Output;
import org.apache.sshd.server.ExitCallback;
import org.apache.sshd.server.command.Command;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link CannedCommands} 行为单元测试 (反压测试基础设施).
 * <p>
 * 覆盖:
 * <ul>
 *   <li>{@link Output} 工厂方法: ok / fail / commandNotFound 兼容旧 API</li>
 *   <li>{@link Output#okWithSleep} / {@link Output#failWithSleep} / {@link Output#disconnectMidway} 新工厂</li>
 *   <li>{@link CannedCommands} {@code toCommandFactory()} 返回绑定本实例的 factory
 *       (而非全局 singleton, 避免测试污染)</li>
 *   <li>{@link Command#start} 行为: sleep 时长 / stdout 顺序 / 断连语义 / 退出码</li>
 * </ul>
 *
 * @author Yanglf
 */
class CannedCommandsTest {

    // ============== Output 工厂方法 (向后兼容) ==============

    @Test
    @DisplayName("Output.ok(stdout): sleepMs=0, disconnectMidway=false (默认向后兼容)")
    void okFactoryDefaultSleepZero() {
        Output out = Output.ok("hello");
        assertThat(out.stdout()).isEqualTo("hello");
        assertThat(out.stderr()).isEmpty();
        assertThat(out.exitCode()).isEqualTo(0);
        assertThat(out.sleepMs()).isEqualTo(0L);
        assertThat(out.disconnectMidway()).isFalse();
    }

    @Test
    @DisplayName("Output.ok() 默认值不变")
    void okFactoryNoArgDefault() {
        Output out = Output.ok();
        assertThat(out.stdout()).isEqualTo("OK\n");
        assertThat(out.stderr()).isEmpty();
        assertThat(out.exitCode()).isEqualTo(0);
        assertThat(out.sleepMs()).isEqualTo(0L);
    }

    @Test
    @DisplayName("Output.fail(stderr, code): sleepMs=0, disconnectMidway=false")
    void failFactoryDefaultSleepZero() {
        Output out = Output.fail("oops", 1);
        assertThat(out.stdout()).isEmpty();
        assertThat(out.stderr()).isEqualTo("oops");
        assertThat(out.exitCode()).isEqualTo(1);
        assertThat(out.sleepMs()).isEqualTo(0L);
        assertThat(out.disconnectMidway()).isFalse();
    }

    @Test
    @DisplayName("Output.commandNotFound(): exitCode=127, sleepMs=0")
    void commandNotFoundFactoryDefault() {
        Output out = Output.commandNotFound();
        assertThat(out.stdout()).isEmpty();
        assertThat(out.stderr()).isEqualTo("command not found\n");
        assertThat(out.exitCode()).isEqualTo(127);
        assertThat(out.sleepMs()).isEqualTo(0L);
    }

    // ============== Output 工厂方法 (新增反压能力) ==============

    @Test
    @DisplayName("Output.okWithSleep(stdout, sleepMs): 保留 stdout + sleepMs, exit=0")
    void okWithSleepFactory() {
        Output out = Output.okWithSleep("payload", 2000L);
        assertThat(out.stdout()).isEqualTo("payload");
        assertThat(out.stderr()).isEmpty();
        assertThat(out.exitCode()).isEqualTo(0);
        assertThat(out.sleepMs()).isEqualTo(2000L);
        assertThat(out.disconnectMidway()).isFalse();
    }

    @Test
    @DisplayName("Output.failWithSleep(stderr, code, sleepMs): 用于 COMMAND_TIMEOUT 路径")
    void failWithSleepFactory() {
        Output out = Output.failWithSleep("timeout", 124, 1500L);
        assertThat(out.stdout()).isEmpty();
        assertThat(out.stderr()).isEqualTo("timeout");
        assertThat(out.exitCode()).isEqualTo(124);
        assertThat(out.sleepMs()).isEqualTo(1500L);
        assertThat(out.disconnectMidway()).isFalse();
    }

    @Test
    @DisplayName("Output.disconnectMidway(partialStdout): 写一半断开, 用于 NETWORK_ERROR 模拟")
    void disconnectMidwayFactory() {
        Output out = Output.disconnectMidway("half-written");
        assertThat(out.stdout()).isEqualTo("half-written");
        assertThat(out.disconnectMidway()).isTrue();
    }

    // ============== CannedCommands.toCommandFactory 绑定本地实例 ==============

    @Test
    @DisplayName("toCommandFactory: 不同 CannedCommands 实例的 Command 互不干扰")
    void toCommandFactoryBindsToOwnInstance() throws Exception {
        CannedCommands commandsA = CannedCommands.builder()
                .on("echo A", Output.ok("AAA\n"))
                .build();
        CannedCommands commandsB = CannedCommands.builder()
                .on("echo B", Output.ok("BBB\n"))
                .build();

        // 两个 factory 取自不同实例, 应各自独立解析
        Command cmdA = commandsA.toCommandFactory().createCommand(null, "echo A");
        Command cmdB = commandsB.toCommandFactory().createCommand(null, "echo B");

        ByteArrayOutputStream outA = new ByteArrayOutputStream();
        ByteArrayOutputStream outB = new ByteArrayOutputStream();

        cmdA.setOutputStream(outA);
        cmdA.setErrorStream(new ByteArrayOutputStream());
        cmdA.setExitCallback(captureExit(code -> {}));
        cmdA.start(null, null);

        cmdB.setOutputStream(outB);
        cmdB.setErrorStream(new ByteArrayOutputStream());
        cmdB.setExitCallback(captureExit(code -> {}));
        cmdB.start(null, null);

        // 各自走自己的配置, 不互相覆盖
        assertThat(outA.toString()).isEqualTo("AAA\n");
        assertThat(outB.toString()).isEqualTo("BBB\n");
    }

    // ============== Command.start 行为 ==============

    @Test
    @DisplayName("start: sleepMs=0 立即返回, 立刻 callback.onExit(0)")
    void startImmediateReturn() throws Exception {
        Command cmd = makeCommand("echo OK", Output.ok("OK\n"));

        long start = System.currentTimeMillis();
        cmd.start(null, null);
        long elapsed = System.currentTimeMillis() - start;

        assertThat(elapsed)
                .as("无 sleep 应立即返回")
                .isLessThan(100L);
        assertThat(stdout.toString()).isEqualTo("OK\n");
        assertThat(exitCodeRef.get()).isEqualTo(0);
    }

    @Test
    @DisplayName("start: sleepMs=300 实际 sleep ~300ms 后 callback.onExit")
    void startBlocksDuringSleep() throws Exception {
        Command cmd = makeCommand("slow", Output.okWithSleep("payload", 300L));

        long start = System.currentTimeMillis();
        cmd.start(null, null);
        long elapsed = System.currentTimeMillis() - start;

        // 实际 sleep >= 300ms (允许几毫秒误差)
        assertThat(elapsed)
                .as("sleep 应阻塞 ~300ms")
                .isGreaterThanOrEqualTo(280L)
                .isLessThan(2000L);
        // stdout 在 sleep 期间已写到流 (JSch 客户端能先读到数据)
        assertThat(stdout.toString()).isEqualTo("payload");
        // 最终正常退出
        assertThat(exitCodeRef.get()).isEqualTo(0);
    }

    @Test
    @DisplayName("start: sleep 时被 Thread.interrupt() -> 立即返回, exit=-1 (模拟 channel disconnect)")
    void startInterruptDuringSleep() throws Exception {
        Command cmd = makeCommand("interruptible", Output.okWithSleep("data", 5000L));

        Thread t = new Thread(() -> {
            try {
                cmd.start(null, null);
            } catch (java.io.IOException ignored) {
                // 不关心抛出的 IO, 测试只验证回调
            }
        });
        t.start();
        Thread.sleep(100);  // 等进入 sleep
        t.interrupt();
        t.join(2000);

        assertThat(t.isAlive())
                .as("interrupt 后应在合理时间内返回")
                .isFalse();
        // interrupt 路径 callback.onExit(-1, "interrupted")
        assertThat(exitCodeRef.get())
                .as("interrupt 退出码应为 -1")
                .isEqualTo(-1);
    }

    @Test
    @DisplayName("start: disconnectMidway -> 不调 callback.onExit(0), 走 callback.onExit(-1)")
    void startDisconnectMidway() throws Exception {
        Command cmd = makeCommand("half", Output.disconnectMidway("half-written"));

        cmd.start(null, null);

        // stdout 已写部分内容 (JSch 客户端会看到)
        assertThat(stdout.toString()).isEqualTo("half-written");
        // 退出码 -1 (异常退出语义, sshd 内部)
        assertThat(exitCodeRef.get())
                .as("disconnectMidway 退出码 -1")
                .isEqualTo(-1);
    }

    @Test
    @DisplayName("start: failWithSleep -> 先 sleep, 再写 stderr, 退出码非 0")
    void startFailWithSleep() throws Exception {
        Command cmd = makeCommand("timeout", Output.failWithSleep("err msg", 124, 200L));

        long start = System.currentTimeMillis();
        cmd.start(null, null);
        long elapsed = System.currentTimeMillis() - start;

        assertThat(elapsed).isGreaterThanOrEqualTo(180L);
        assertThat(stderr.toString()).isEqualTo("err msg");
        assertThat(exitCodeRef.get()).isEqualTo(124);
    }

    @Test
    @DisplayName("start: 未注册命令走 defaultOutput (默认 commandNotFound exit=127)")
    void startUsesDefaultOutput() throws Exception {
        CannedCommands commands = CannedCommands.builder()
                .on("known", Output.ok("yes\n"))
                .build();
        Command cmd = commands.toCommandFactory().createCommand(null, "unknown_cmd");
        cmd.setOutputStream(stdout);
        cmd.setErrorStream(stderr);
        cmd.setExitCallback(captureExit(code -> {}));

        cmd.start(null, null);

        assertThat(exitCodeRef.get())
                .as("defaultOutput(commandNotFound) 退出码 127")
                .isEqualTo(127);
        assertThat(stderr.toString()).isEqualTo("command not found\n");
    }

    @Test
    @DisplayName("start: defaultOutput 可自定义 (覆盖默认 commandNotFound)")
    void startCustomDefaultOutput() throws Exception {
        CannedCommands commands = CannedCommands.builder()
                .defaultOutput(Output.fail("custom default err", 99))
                .build();
        Command cmd = commands.toCommandFactory().createCommand(null, "anything");
        cmd.setOutputStream(stdout);
        cmd.setErrorStream(stderr);
        cmd.setExitCallback(captureExit(code -> {}));

        cmd.start(null, null);

        assertThat(exitCodeRef.get()).isEqualTo(99);
        assertThat(stderr.toString()).isEqualTo("custom default err");
    }

    // ============== 内部工具 ==============

    private final ByteArrayOutputStream stdout = new ByteArrayOutputStream();
    private final ByteArrayOutputStream stderr = new ByteArrayOutputStream();
    private final AtomicInteger exitCodeRef = new AtomicInteger(-999);
    private final AtomicReference<String> exitMsgRef = new AtomicReference<>();

    private Command makeCommand(String commandName, Output output) throws java.io.IOException {
        CannedCommands commands = CannedCommands.builder()
                .on(commandName, output)
                .build();
        Command cmd = commands.toCommandFactory().createCommand(null, commandName);
        cmd.setOutputStream(stdout);
        cmd.setErrorStream(stderr);
        cmd.setExitCallback(captureExit(code -> {
            exitCodeRef.set(code);
            // captureExit 不接收 msg, 这里通过 setter 单独设
        }));
        return cmd;
    }

    /**
     * 构造一个 ExitCallback: 只记录 exitCode 到本类的 {@link #exitCodeRef}.
     * 用匿名类避免 lambda 多重重载歧义.
     */
    private ExitCallback captureExit(java.util.function.IntConsumer onExit) {
        return new ExitCallback() {
            @Override
            public void onExit(int exitValue, String errorMessage, boolean graceful) {
                exitCodeRef.set(exitValue);
                exitMsgRef.set(errorMessage);
                onExit.accept(exitValue);
            }
        };
    }
}
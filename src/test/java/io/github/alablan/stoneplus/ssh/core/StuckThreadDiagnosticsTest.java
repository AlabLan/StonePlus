package io.github.alablan.stoneplus.ssh.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link StuckThreadDiagnostics} 登记/注销语义单元测试.
 * <p>
 * 锁定的三个不变量:
 * <ul>
 *   <li><b>正常结束必须注销干净</b> — 登记表残留会让下一次死线取证把早已完成的 target
 *       也打出来, 证据里混进噪声, 判读时误以为"又卡了一个"</li>
 *   <li><b>卡死线程必须留在表里</b> — 这是取证能生效的前提: 卡死线程走不到 finally,
 *       "还在表里"是唯一可用的判据</li>
 *   <li><b>开关关闭时全空操作</b> — 生产降级路径, 不能抛异常也不能残留</li>
 * </ul>
 * <p>
 * 走纯单测不用 Spring: 该类无依赖, 静态登记表, 直接调即可.
 *
 * @author Yanglf
 */
class StuckThreadDiagnosticsTest {

    @AfterEach
    void tearDown() {
        StuckThreadDiagnostics.setEnabled(true);
    }

    private static SshTask newTask(String user) {
        HostIdentity id = new HostIdentity("10.0.0.1", user, 22);
        return new SshTask() {
            @Override
            public HostIdentity identity() {
                return id;
            }

            @Override
            public TaskResult execute(SshConnection connection) {
                return TaskResult.success(id);
            }

            @Override
            public String targetId() {
                return "target-" + user;
            }
        };
    }

    @Test
    @DisplayName("正常执行完毕 → 登记表清空 (不泄漏)")
    void untrackClearsEntry() {
        StuckThreadDiagnostics.setEnabled(true);
        SshTask task = newTask("untrack-user");

        StuckThreadDiagnostics.track(task);
        assertThat(StuckThreadDiagnostics.trackedCount())
                .as("track 后应在登记表中")
                .isEqualTo(1);

        StuckThreadDiagnostics.untrack(task);
        assertThat(StuckThreadDiagnostics.trackedCount())
                .as("untrack 后登记表必须清空 —— 残留会让下次取证混入已完成 target")
                .isZero();
    }

    @Test
    @DisplayName("卡死线程 (走不到 finally) 必须留在登记表里, 且能取到其栈")
    void stuckThreadStaysTrackedAndStackDumpWorks() throws Exception {
        StuckThreadDiagnostics.setEnabled(true);
        SshTask task = newTask("stuck-user");

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean threadAlive = new AtomicBoolean(true);

        Thread worker = new Thread(() -> {
            StuckThreadDiagnostics.track(task);
            entered.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "fake-stuck-ssh-worker");

        worker.start();
        assertThat(entered.await(3, TimeUnit.SECONDS))
                .as("工作线程应已登记并进入阻塞")
                .isTrue();

        try {
            assertThat(StuckThreadDiagnostics.trackedCount())
                    .as("卡死线程未走 finally → 必须仍在登记表, 否则取证打不出东西")
                    .isEqualTo(1);

            // 这是整个类的核心前提: 对阻塞中的线程用 Thread.getStackTrace() 也能取到栈
            // (JVM 原生能力, 对 native 方法内的线程同样有效)
            StackTraceElement[] stack = worker.getStackTrace();
            assertThat(stack)
                    .as("对阻塞线程必须能取到非空栈 —— 否则线上死线取证形同虚设")
                    .isNotEmpty();

            // dump 不得抛异常 (线上绝不能因为诊断把主流程带崩)
            StuckThreadDiagnostics.dumpStuck("testOp");
        } finally {
            release.countDown();
            worker.join(3000);
            StuckThreadDiagnostics.untrack(task);
        }
        assertThat(threadAlive).isTrue();
        assertThat(StuckThreadDiagnostics.trackedCount()).isZero();
    }

    @Test
    @DisplayName("开关关闭 → track/untrack/dump 全空操作且不残留")
    void disabledIsNoOp() {
        StuckThreadDiagnostics.setEnabled(false);
        assertThat(StuckThreadDiagnostics.isEnabled()).isFalse();
        SshTask task = newTask("disabled-user");

        StuckThreadDiagnostics.track(task);
        assertThat(StuckThreadDiagnostics.trackedCount())
                .as("关闭时 track 必须是空操作, 否则降级无效")
                .isZero();

        // 不抛异常即达标
        StuckThreadDiagnostics.dumpStuck("testOp");
        StuckThreadDiagnostics.untrack(task);
        assertThat(StuckThreadDiagnostics.trackedCount()).isZero();
    }

    @Test
    @DisplayName("重复 track 同一 task → 登记表不出现重复项")
    void repeatedTrackIsIdempotent() {
        StuckThreadDiagnostics.setEnabled(true);
        SshTask task = newTask("dup-user");

        StuckThreadDiagnostics.track(task);
        StuckThreadDiagnostics.track(task);
        assertThat(StuckThreadDiagnostics.trackedCount())
                .as("同一 task 重复登记 (降级重试链) 覆盖而非新增")
                .isEqualTo(1);

        StuckThreadDiagnostics.untrack(task);
        assertThat(StuckThreadDiagnostics.trackedCount()).isZero();
    }
}
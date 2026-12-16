package io.github.alablan.stoneplus.ssh.core;

import lombok.extern.slf4j.Slf4j;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 卡死线程取证器 — 在任务死线时 dump 卡死线程的 Java 栈, 用于定位"单个 target 卡住"的阻塞点.
 * <p>
 * <b>为什么需要它</b>: {@link SshTaskPipeline#collectResults} 在全局死线处只能看到
 * "某个 future 没在 remaining 时间内完成" ({@code error_message='等待结果超时'}),
 * <b>看不到它到底卡在哪一行</b>。候选阻塞点性质完全不同:
 * <ul>
 *   <li>卡在 {@code com.jcraft.jsch.IO.put} → JSch 0.1.55 写路径无超时 (socket 写阻塞)</li>
 *   <li>卡在 {@code com.alibaba.druid.pool.DruidDataSource.pollLast} → DB 连接池耗尽等连接
 *       (只有 {@code maxWait<=0} 才可能走 {@code takeLast}, 它是 {@code pollLast(startTime, 0)}
 *       的无超时包装; {@code maxWait>0} 时不可达)</li>
 *   <li>卡在 {@code HostCredentialProvider.provide} → 同上, 只是还没走到建连</li>
 *   <li>卡在 {@code MySqlValidConnectionChecker} / {@code DruidAbstractDataSource.testConnectionInternal}
 *       → 借到连接<b>之后</b>的存活校验阻塞 (2026-10-09 生产三次实证的真凶, 已由 URL 的
 *       socketTimeout 治本; 与池空等是两回事, 别只盯着 maxActive)</li>
 * </ul>
 * 只有拿到栈才能区分这几者, 本类就是为此存在.
 * <p>
 * <b>只输出事实, 不输出原因判定</b>: dump 的是"谁卡了多久 + 调用栈"这类证据,
 * 原因判读交给读日志的人. 早期版本在收尾行写了判读词
 * ({@code IO.put=JSch写阻塞 / DruidDataSource.takeLast=DB池耗尽}), 已被生产实证推翻:
 * 真根因不在其中, 且配了 maxWait 后 {@code takeLast} 本身成了不可达分支.
 * 预设结论会让人拿栈去套结论而不是看栈 —— 收尾行又是唯一可能被单独 grep 出来的一行,
 * 最容易被当成"官方判读法"传播开, 因此这里只报取证结束.
 * <p>
 * <b>工作方式</b>: {@link #track} 在 target 开始执行前登记当前线程,
 * 正常完成/抛错时 {@link #untrack} 注销; 死线时 {@link #dumpStuck} 对"登记了但还没注销"
 * 的线程取栈 —— 即仍在执行、已经超时的那些.
 * <p>
 * <b>取栈用的是什么</b>: {@link Thread#getStackTrace()} 是 JVM 原生能力
 * ({@code JVM_GetThreadStackTrace}), 对阻塞在 {@code socketWrite0} 这类
 * <b>native 方法里的线程同样能取到完整栈 —— 这一点是本类成立的前提:
 * 若只能靠"线程自己上报", 阻塞中的线程恰恰报不出来.
 * <p>
 * <b>开销</b>:登记/注销是一次 {@link ConcurrentHashMap} put/remove;
 * dump 只在死线时触发 (生产实测约 20% 任务), 每次对每个卡死线程取一次栈.
 * 栈深度截断到 {@value #MAX_FRAMES} 帧防日志爆量.
 * <p>
 * <b>开关</b>:由 {@code stone-plus.ssh.stuck-dump-enabled} 控制 (默认开).
 * 关闭后 {@link #track}/{@link #dumpStuck} 均为空操作, 线上可随时降级.
 *
 * @author Yanglf
 */
@Slf4j
final class StuckThreadDiagnostics {

    /** 栈打印的最大帧数 — JSch/Druid 栈有 20~40 帧, 足够定位, 截断防日志爆量 */
    private static final int MAX_FRAMES = 60;

    /** 登记中的执行单元: key = SshTask (未覆写 equals, 身份语义), value = 该线程的执行现场 */
    private static final Map<SshTask, StuckExecution> STUCK = new ConcurrentHashMap<>();

    /** 全局开关, 由 Pipeline 构造时从配置写入 (幂等, 与 connectTimeoutMs 同模式) */
    private static volatile boolean enabled = true;

    private StuckThreadDiagnostics() {}

    /**
     * 一个 target 的执行现场 — 登记线程身份 + 已耗时长, 供死线时取栈.
     *
     * @param thread     执行该 target 的线程 (跨线程读栈的前提)
     * @param startedNanos {@link System#nanoTime()} 起点, 与 nanoTime 口径一致 (不受墙钟跳变影响)
     */
    record StuckExecution(Thread thread, long startedNanos) {}

    /** 启动期由 Pipeline 写入, 幂等. */
    static void setEnabled(boolean value) {
        enabled = value;
        log.info("[StuckDiag] 卡死线程取证: enabled={}", value);
    }

    static boolean isEnabled() {
        return enabled;
    }

    /**
     * 登记一个 target 开始执行 (由 runSingleAttempt 在取凭据<b>之前</b>调用).
     * <p>
     * 位置讲究: 必须在 {@code credentialProvider.provide()} 之前登记, 否则
     * "卡在取密码的 DB 查询"这种现场就漏采了.
     */
    static void track(SshTask task) {
        if (!enabled || task == null) return;
        STUCK.put(task, new StuckExecution(Thread.currentThread(), System.nanoTime()));
    }

    /**
     * 注销 — target 执行结束 (成功/失败/抛异常) 时调用, 保证 {@link #dumpStuck} 只看到真正还卡着的.
     * <p>
     * 放在 finally: 卡死线程永远走不到 finally, 所以"还登记着"本身就是卡死的判据.
     */
    static void untrack(SshTask task) {
        if (!enabled || task == null) return;
        STUCK.remove(task);
    }

    /**
     * 死线时取证: 对所有"已登记且线程仍存活"的 target 打栈.
     * <p>
     * 活着的登记项 = 进了死线那一刻还在执行的 target. 已完成的会被 untrack 清掉,
     * 所以打印出来的必然是卡住的那几个, 不用再按耗时筛.
     *
     * @param opName op 名 (日志前缀, 便于按 op 过滤)
     */
    static void dumpStuck(String opName) {
        if (!enabled) return;
        // 先摘干净再打印: 避免 dump 期间新 target 登记进来混进本轮证据
        Map<SshTask, StuckExecution> snapshot = Map.copyOf(STUCK);
        if (snapshot.isEmpty()) return;

        long now = System.nanoTime();
        log.warn("[StuckDiag] ===== {} 死线取证: {} 个 target 执行中未返回, 开始 dump 栈 =====",
                opName, snapshot.size());
        for (Map.Entry<SshTask, StuckExecution> e : snapshot.entrySet()) {
            SshTask task = e.getKey();
            StuckExecution exec = e.getValue();
            Thread t = exec.thread();
            long elapsedMs = (now - exec.startedNanos()) / 1_000_000;
            log.warn("[StuckDiag] --- target={} targetId={} thread={} state={} 已执行={}ms ---",
                    safeIdentity(task), task.targetId(), t.getName(), t.getState(), elapsedMs);
            // 阻塞在 native socket 读写的线程也能取到栈 (JVM_GetThreadStackTrace), 这是本类成立的前提
            StackTraceElement[] stack = t.getStackTrace();
            int n = Math.min(stack.length, MAX_FRAMES);
            for (int i = 0; i < n; i++) {
                log.warn("[StuckDiag]\tat {}", stack[i]);
            }
            if (stack.length > n) {
                log.warn("[StuckDiag]\t... 省略 {} 帧 (共 {} 帧)", stack.length - n, stack.length);
            }
        }
        // 只报取证结束, 不附原因判读: 栈是证据, 结论由读日志的人下 (见类注释)
        log.warn("[StuckDiag] ===== {} 取证结束 (共{} 个 target 栈) =====", opName, snapshot.size());
    }

    /**
     * 当前登记数 — 供测试断言"确实有登记/确实注销干净".
     * <p>
     * 判"登记表是否泄漏"的唯一口径: 一个 task 正常跑完后, 它必须已从表里消失.
     */
    static int trackedCount() {
        return STUCK.size();
    }

    private static String safeIdentity(SshTask task) {
        try {
            return String.valueOf(task.identity());
        } catch (Exception e) {
            return "<identity 读取失败: " + e + ">";
        }
    }
}
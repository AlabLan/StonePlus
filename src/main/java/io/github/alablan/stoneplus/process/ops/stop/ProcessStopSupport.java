package io.github.alablan.stoneplus.process.ops.stop;

import io.github.alablan.stoneplus.process.command.ProcessStopCommandBuilder;
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import lombok.extern.slf4j.Slf4j;

/**
 * 进程纳管 stop 阶段共享执行器 (v5, 2026-11-27) — processStop op 与 processRestart op
 * 的停止阶段共用 (start 侧对应 {@code ProcessStartSupport}; stop 侧此前未抽取,
 * restart 只能复制弱化版 stopPhase, 是"重启分不清哪一阶段失败"的根源之一).
 *
 * <h2>v5: KILL 后等死 (kill-wait-sec) — 所有 KILL 路径统一死透确认</h2>
 * v4 的问题: SIGKILL 发出后立即 probe, 而大进程 (大 RSS/多线程/海量 fd) 的内核
 * 退出清理是秒级非原子 — probe 的 kill -0 撞上退出路径假判 ALIVE, 一票终局
 * 判 STOP_TIMEOUT 假失败 (restart 单轮模式暴露面最大, 还会中止 start).
 * v5 修复: force 直杀 / 优雅到点升级 / 脚本后升级 / 异常兜底升级 — 所有 KILL
 * 汇点统一接等死轮询 (waitDeadQuietly, 每 waitPollMs 探一次, 预算 killWaitSec);
 * 快死程序首轮即出 (~0.5s), 死透后才进死后观察. 等死耗尽仍活 → ALIVE 终局
 * (不进观察不重发 KILL, D 状态重发无意义). 0 = 禁用等死保持 v4 行为.
 *
 * <h2>v4: 拆掉远端 mega chain, JVM 驱动小命令循环</h2>
 * 旧实现把「TERM → 远端 while 等 30s → 僵尸守卫 → 到点升级 KILL」压成一条 shell 字符串,
 * 控制流在远端黑盒里, 轨迹靠 echo 反推, 45s exec 兜底超时掐断通道时升级路径一起死.
 * v4 全部控制流上移 JVM, 远端只剩原子命令:
 * <ol>
 *     <li>kill -0 探测 + 读 PGID (毫秒级, 独立超时)</li>
 *     <li>信号命令: {@code kill -TERM [-P]} / 强制直接 {@code kill -KILL [-P]} (瞬时)</li>
 *     <li>优雅模式: <strong>JVM 侧</strong>每 waitPollMs 复用
 *     {@link ProcessHealthChecker#isAlive} 轮询等死 (僵尸检查单份实现, 不再在
 *     shell 里重复), 总预算 graceSec 秒墙钟 (v4.1: 次数上限→墙钟预算)</li>
 *     <li>到点未死 / 自定义脚本返回后未死 → 升级 KILL + KILL 等死 (v5, 独立可观测)</li>
 *     <li>死后多轮观察 (自包含确认, 复用探活引擎 probe) — do-while 红线保持:
 *     reviveWatchMs=0 单轮裁决, 首轮 probe 必跑</li>
 * </ol>
 *
 * <h2>结构化结局 StopOutcome</h2>
 * 停止阶段产出六态 (调用方各自映射业务态):
 * <ul>
 *     <li>{@code ALREADY_DEAD} — 无需停止</li>
 *     <li>{@code STOPPED} — 死 + 观察窗内 0 候选</li>
 *     <li>{@code ALIVE} — 没杀干净 (KILL 后仍存活)</li>
 *     <li>{@code REBIND} / {@code DRIFT_MULTI} — 被守护拉起 / 多候选残留</li>
 *     <li>{@code UNVERIFIABLE} — 观察本身失败, 状态未知</li>
 * </ul>
 * processStop op: ALIVE → TaskResult.fail("…超时") (沿用 ResultHandler 的 STOP_TIMEOUT
 * 映射); 其余按 data.code 走 onSuccess. processRestart op: ALIVE/REBIND/UNVERIFIABLE
 * <strong>中止 start 并独立回显 stop 阶段结局</strong> (双 outcome, v4 新增) —
 * 不再像旧 stopPhase 那样吞错后靠 start 预匹配倒推.
 *
 * @author Yanglf
 */
@Slf4j
public final class ProcessStopSupport {

    /** 停止阶段结局状态 */
    public enum StopStatus {
        /** 死 + 观察窗内 0 候选 → 确认停止 */
        STOPPED,
        /** 目标进程本来就死, 无需停止 */
        ALREADY_DEAD,
        /** 没杀干净 (KILL 后仍存活) */
        ALIVE,
        /** 原 PID 已死但特征匹配到唯一新进程 (守护拉起) */
        REBIND,
        /** 原 PID 已死但特征匹配到多个进程 */
        DRIFT_MULTI,
        /** 观察本身失败, 停止结果未知 */
        UNVERIFIABLE
    }

    /**
     * 停止阶段结构化结局.
     *
     * @param status     六态判定
     * @param code       变更码 (调用方落库用; ALIVE → STOP_TIMEOUT, 观察异常 → STOP_VERIFY_FAILED)
     * @param message    人类可读说明 (随 data.message 下发, ResultHandler 优先取)
     * @param pid        原 PID (main_pid)
     * @param matchCount 观察期特征匹配候选数 (ALIVE/STOPPED 时无意义, 0)
     * @param newPid     REBIND 时的新 PID (其余 null)
     * @param winner     REBIND 时的胜出候选 (换绑重建身份用)
     * @param meta       REBIND 时的 /proc 元数据
     */
    public record StopOutcome(
            StopStatus status,
            LastChangeCode code,
            String message,
            Integer pid,
            int matchCount,
            Integer newPid,
            ProcessCandidate winner,
            ProcessCandidate.Meta meta) { }

    /**
     * 停止调参 — 全部来自 {@code stone-plus.process.*} 配置, 由 op 层换算后透传
     * (Task 构造器保留注入口供测试缩窗口).
     *
     * @param reviveWatchMs  死后拉起观察窗 (0 = 单轮裁决, 首轮 probe 必跑)
     * @param observePollMs  观察轮询间隔 (match-poll-interval)
     * @param probeTimeoutMs 探测/信号小命令超时 (kill -0 / ps pgid / kill -TERM / kill -KILL)
     * @param graceSec       TERM 优雅等死总预算 (墙钟秒, v4.1; 亦是自定义脚本的超时基数)
     * @param scriptTimeoutMs 自定义 exec_stop 脚本 exec 兜底超时 (graceSec*1000+15s)
     * @param killWaitSec    KILL 后等死预算 (墙钟秒, 2026-11-27; 0=禁用等死保持旧行为) —
     *                       SIGKILL 对大进程 (大 RSS/多线程/海量 fd) 的内核退出清理
     *                       是秒级而非原子, 立即 probe 会撞上退出路径假判 ALIVE
     * @param waitPollMs     等死轮询间隔 (TERM 等死与 KILL 等死共用; 500ms —
     *                       isAlive 已合并单命令, 感知延迟 ≈ sleep + 1 次 SSH 往返)
     */
    public record StopTuning(
            long reviveWatchMs,
            long observePollMs,
            long probeTimeoutMs,
            int graceSec,
            long scriptTimeoutMs,
            int killWaitSec,
            long waitPollMs) { }

    private ProcessStopSupport() {
        // 静态工具类
    }

    /**
     * 执行停止阶段 (探测 → 信号/脚本 → JVM 等死/升级 → 死后观察).
     * 不写任何业务态 — 业务态由各 op 的 ResultHandler 按 StopOutcome 映射.
     *
     * @param force         true = 直接 KILL (跳过 TERM 与等死轮询); false = 优雅 (exec_stop 或 TERM+宽限)
     * @param process       纳管记录 (读 main_pid / exec_stop / deploy_path)
     * @param healthChecker 探活引擎 (isAlive 等死轮询 + probe 死后观察)
     */
    public static StopOutcome run(SshConnection connection,
                                  ProcessManaged process,
                                  ProcessHealthChecker healthChecker,
                                  boolean force,
                                  StopTuning t) {
        Integer pid = process.getMainPid();
        if (pid == null) {
            // ACTIVE 但 main_pid 缺失 (理论上不会发生, 防御性)
            return new StopOutcome(StopStatus.ALREADY_DEAD, LastChangeCode.STOP_ALREADY_DEAD,
                    "记录未绑定 PID，无进程可停止，视为已停止。", pid, 0, null, null, null);
        }

        // 1. kill -0 探测存活 + 读 PGID (PGID==PID 才用组信号, 否则降级单进程)
        Integer pgid = null;
        try {
            SshConnection.CommandResult probe = connection.exec(
                    "kill -0 " + pid + " 2>/dev/null && echo ALIVE || echo DEAD", null, t.probeTimeoutMs());
            if (probe.stdout() == null || !probe.stdout().contains(ProcessHealthChecker.ALIVE_MARKER)) {
                return new StopOutcome(StopStatus.ALREADY_DEAD, LastChangeCode.STOP_ALREADY_DEAD,
                        "进程 (PID=" + pid + ") 已不在运行，无需停止。", pid, 0, null, null, null);
            }
            pgid = readPgid(connection, pid, t.probeTimeoutMs());
        } catch (Exception e) {
            // 探测失败: 当作 ALIVE 处理, 尝试停止 (与 v3 行为一致)
            log.warn("[processStop] 探测/读PGID 异常, 按存活处理: pid={} error={}", pid, e.getMessage());
        }

        // 2. 发信号 / 跑脚本 (+ JVM 等死轮询与升级)
        boolean upgradeFailed = false;
        try {
            upgradeFailed = !stopByMode(connection, process, healthChecker, force, pid, pgid, t);
        } catch (Exception e) {
            // 信号/脚本执行异常 (SSH 超时/断开): 不立即判失败 — 先探测,
            // 已死走观察 (可能其实停成功了), 未死升级 KILL 兜底后再观察
            log.warn("[processStop] 停止命令执行异常, 走探测兜底: processId={} error={}",
                    process.getId(), e.getMessage());
            if (isAliveQuietly(connection, healthChecker, pid)) {
                if (!upgradeKillAndWait(connection, healthChecker, pid, pgid, t)) {
                    upgradeFailed = true;
                }
            }
        }
        // KILL 后等死耗尽仍活 (或升级 KILL 失败) → ALIVE 真失败:
        // 不进观察、不重发 KILL (SIGKILL 对 D 状态无效, 重发无意义)
        if (upgradeFailed) {
            return new StopOutcome(StopStatus.ALIVE, LastChangeCode.STOP_TIMEOUT,
                    "停止命令已执行，但进程 (PID=" + pid + ") 仍存活，停止超时。",
                    pid, 0, null, null, null);
        }

        // 3. 死后多轮观察 (自包含确认, 不依赖外部探活/定时任务兜底)
        return decideByProbe(connection, process, healthChecker, force, pid, t);
    }

    // ============== 内部: 三种模式的信号与等死 ==============

    /**
     * 按模式发信号并等待死亡:
     * <ul>
     *     <li>强制: 直接 KILL → KILL 等死 (kill-wait-sec 预算, 2026-11-27)</li>
     *     <li>自定义 exec_stop: heredoc 脚本执行 (cd 语义在 builder 内), 返回后未死升级 KILL+等死</li>
     *     <li>优雅: TERM → JVM 侧 isAlive 轮询等死 (总预算 graceSec 秒墙钟) → 未死升级 KILL+等死</li>
     * </ul>
     * 信号命令 / 脚本 exec 抛异常时直接上抛, 由 {@link #run} 的探测兜底统一处理.
     *
     * @return true=已确认死透 (可进死后观察); false=KILL 后等死耗尽仍活
     *         (调用方直接判 ALIVE 终局, 跳过观察)
     */
    private static boolean stopByMode(SshConnection connection, ProcessManaged process,
                                   ProcessHealthChecker healthChecker, boolean force,
                                   int pid, Integer pgid, StopTuning t) throws InterruptedException {
        if (force) {
            log.info("[processStop] 强制停止: kill -KILL {} (pgid={}), 等死预算 {}s",
                    pid, pgid, t.killWaitSec());
            connection.exec(ProcessStopCommandBuilder.buildKillSignalCommand(pid, pgid),
                    null, t.probeTimeoutMs());
            // KILL 后等死: SIGKILL 的内核退出清理对大进程 (大 RSS/多线程/海量 fd)
            // 是秒级而非原子 (2026-11-27), 立即 probe 会撞上退出路径假判 ALIVE
            return waitDeadAfterKill(connection, healthChecker, pid, t);
        }
        String execStop = process.getExecStop();
        if (execStop != null && !execStop.isBlank()) {
            // 自定义脚本链: heredoc 落地 + 登录 shell 执行 (与启动 cd 语义对齐)
            String scriptCmd = ProcessStopCommandBuilder.buildCustomStopCommand(
                    execStop, process.getDeployPath(), pid);
            log.info("[processStop] 自定义 exec_stop 脚本: processId={}", process.getId());
            connection.exec(scriptCmd, null, t.scriptTimeoutMs());
            // 脚本返回后未死 → 升级 KILL (v3 语义: 只看 isAlive, 脚本 exit code 不参与决策)
            if (isAliveQuietly(connection, healthChecker, pid)) {
                log.warn("[processStop] exec_stop 脚本执行后进程仍存活, 升级 KILL: pid={}", pid);
                return upgradeKillAndWait(connection, healthChecker, pid, pgid, t);
            }
            return true;
        }
        // 优雅: TERM → JVM 等死轮询 (总预算 = graceSec 秒墙钟, v4.1) → 到点升级 KILL
        // 红线: 等死阶段必须有硬时间上限 — 单轮探测自身最坏 2×probeTimeout,
        // 次数上限挡不住"慢探测 × 多轮"的成本累积 (病态主机 30 轮可膨胀到 330s+,
        // 顶穿任务级全局超时, 把"实际已杀成功"误标 FAILED). 轮数→墙钟预算后:
        // 探测慢只表现为轮数变少, 总时长恒 ≤ graceSec 秒 + 单轮探测溢出.
        log.info("[processStop] 优雅停止: kill -TERM {} (pgid={}), 等死预算 {}s",
                pid, pgid, t.graceSec());
        connection.exec(ProcessStopCommandBuilder.buildTermSignalCommand(pid, pgid),
                null, t.probeTimeoutMs());
        if (waitDeadQuietly(connection, healthChecker, pid, t, t.graceSec() * 1000L)) {
            log.info("[processStop] PID={} 于宽限期内死亡", pid);
            return true;
        }
        log.warn("[processStop] 优雅等死预算 {}s 到点仍未死, 升级 KILL: pid={}", t.graceSec(), pid);
        return upgradeKillAndWait(connection, healthChecker, pid, pgid, t);
    }

    /**
     * 升级 KILL + 等死 — 所有"发 KILL"路径的公共出口
     * (优雅到点升级 / exec_stop 脚本后升级 / 异常兜底升级).
     *
     * @return true=死透; false=升级失败或等死耗尽仍活 (调用方判 ALIVE 终局)
     */
    private static boolean upgradeKillAndWait(SshConnection connection,
                                               ProcessHealthChecker healthChecker,
                                               int pid, Integer pgid, StopTuning t) {
        if (!upgradeKill(connection, healthChecker, pid, pgid, t)) {
            return false;
        }
        try {
            return waitDeadAfterKill(connection, healthChecker, pid, t);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * KILL 后等死 — 预算 kill-wait-sec (默认 5s); 0 = 禁用等死 (保持旧行为:
     * 发完 KILL 立即进观察). 探测异常按存活处理 (kill -0 打不通 ≠ 进程死),
     * 预算耗尽由调用方判 ALIVE 终局 (SIGKILL 对 D 状态无效, 重发无意义).
     */
    private static boolean waitDeadAfterKill(SshConnection connection,
                                              ProcessHealthChecker healthChecker,
                                              int pid, StopTuning t) throws InterruptedException {
        if (t.killWaitSec() <= 0) {
            return true;   // 禁用等死: 直接进观察, 行为与历史一致
        }
        return waitDeadQuietly(connection, healthChecker, pid, t, t.killWaitSec() * 1000L);
    }

    /**
     * 等死轮询 — 每 {@code waitPollMs} 复用 {@code isAlive} (含僵尸检查) 探测,
     * 总预算 budgetMs 墙钟; 死透 (kill -0 无 + 非 Z) 即出循环.
     * 首轮立即探测 (不先 sleep) — 快死程序首轮即出, 不付固定等待.
     *
     * @return true=死透; false=预算耗尽仍活
     */
    private static boolean waitDeadQuietly(SshConnection connection,
                                            ProcessHealthChecker healthChecker,
                                            int pid, StopTuning t, long budgetMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + budgetMs;
        while (true) {
            if (!isAliveQuietly(connection, healthChecker, pid)) {
                return true;
            }
            long remain = deadline - System.currentTimeMillis();
            if (remain <= 0) {
                return false;
            }
            Thread.sleep(Math.min(t.waitPollMs(), remain));   // 最后一轮不睡过头
        }
    }

    /** 升级 KILL 兜底; exec 异常仅 warn (连接可能已断, 上层按 ALIVE 处理) */
    private static boolean upgradeKill(SshConnection connection, ProcessHealthChecker healthChecker,
                                       int pid, Integer pgid, StopTuning t) {
        try {
            connection.exec(ProcessStopCommandBuilder.buildKillSignalCommand(pid, pgid),
                    null, t.probeTimeoutMs());
            return true;
        } catch (Exception e) {
            log.warn("[processStop] 升级 KILL 失败, 停止未确认: pid={} error={}", pid, e.getMessage());
            return false;
        }
    }

    /** isAlive 探测失败按存活处理 (与 v3 命令链语义一致: kill -0 打不通 ≠ 进程死) */
    private static boolean isAliveQuietly(SshConnection connection, ProcessHealthChecker healthChecker, int pid) {
        try {
            return healthChecker.isAlive(connection, pid);
        } catch (Exception e) {
            log.warn("[processStop] 等死轮询探测异常, 按存活处理: pid={} error={}", pid, e.getMessage());
            return true;
        }
    }

    // ============== 内部: 死后多轮观察 (自 v3 平移, 行为不变) ==============

    /**
     * 停止后多轮确认 — 自包含, 不依赖外部探活/定时任务兜底.
     * <p>
     * 死后每 {@code observePollMs} 复用探活引擎 (同一连接) 匹配一次, 总观察窗口
     * {@code reviveWatchMs}: REBIND / DRIFT_MULTI → 停止未生效; ALIVE → 没杀干净;
     * 全程 FAILED (死+0候选) → 确认停止; 异常 → UNVERIFIABLE.
     * 进入本方法前调用方已确认死透 (等死循环), 这里探到 ALIVE 即真残留.
     * <p>
     * <b>do-while 红线 (2026-09-04 观察选项, 保持不变)</b>: 循环必须 do-while 保证首轮
     * probe 必跑 — reviveWatchMs=0 (单轮裁决) 只砍时间窗, 砍不掉首轮验证.
     */
    private static StopOutcome decideByProbe(SshConnection connection, ProcessManaged process,
                                             ProcessHealthChecker healthChecker, boolean force,
                                             int oldPid, StopTuning t) {
        long deadline = System.currentTimeMillis() + t.reviveWatchMs();
        do {
            ProcessHealthChecker.HealthCheckOutcome out;
            try {
                out = healthChecker.probe(connection, process);
            } catch (Exception e) {
                log.warn("[processStop] 停止后观察异常, 保持 ACTIVE: processId={} error={}",
                        process.getId(), e.getMessage());
                return new StopOutcome(StopStatus.UNVERIFIABLE, LastChangeCode.STOP_VERIFY_FAILED,
                        "停止后验证未完成（原 PID " + oldPid + "），请人工确认进程状态",
                        oldPid, 0, null, null, null);
            }

            switch (out.status()) {
                case FAILED -> {
                    // 死 + 0 候选: 暂未见拉起 — 还有窗口预算才进下一轮
                    // (windowMs=0 单轮模式: 不 sleep 不进下一轮, 首轮即终局, 秒级返回)
                    if (System.currentTimeMillis() < deadline) {
                        sleepQuietly(t.observePollMs(), oldPid);
                    }
                }
                case REBIND -> {
                    Integer newPid = out.winner() == null ? null : out.winner().pid();
                    // 换绑新 PID 时顺手带回 winner/meta — 对齐探活漂移重绑,
                    // 落库重建身份不留 "ACTIVE + 身份待补" 空窗
                    return new StopOutcome(StopStatus.REBIND, LastChangeCode.STOP_VERIFY_FAILED,
                            "停止未生效：进程被守护拉起（原 PID " + oldPid + " → 新 PID " + newPid
                                    + "）。请先禁用对应守护服务（如 systemctl disable --now <unit>）后再停止",
                            oldPid, out.matchCount(), newPid, out.winner(), out.meta());
                }
                case DRIFT_MULTI -> {
                    return new StopOutcome(StopStatus.DRIFT_MULTI, LastChangeCode.STOP_VERIFY_FAILED,
                            "停止未生效：原 PID " + oldPid + " 已停止，但特征匹配到 " + out.matchCount()
                                    + " 个进程（疑似多实例或守护拉起）。请调整特征或先禁用守护服务后再操作",
                            oldPid, out.matchCount(), null, null, null);
                }
                case ALIVE -> {
                    // 没杀干净 → 调用方映射为失败 (reason 含"超时" → STOP_TIMEOUT, 保留 main_pid)
                    return new StopOutcome(StopStatus.ALIVE, LastChangeCode.STOP_TIMEOUT,
                            "停止命令已执行，但进程 (PID=" + oldPid + ") 仍存活，停止超时。",
                            oldPid, out.matchCount(), null, null, null);
                }
                default -> {
                    // SKIPPED (probe 只对 ACTIVE 有意义): 正常到不了 —
                    // processStop 入口已校验 ACTIVE+PID; restart 仅 ACTIVE/READY 进入,
                    // 而 READY 业务层必无 pid (applyStartResult 落 READY 时清 PID)。
                    // 埋雷提示: 若未来出现"非 ACTIVE 却带 PID"的入口 (如 READY+pid),
                    // 这里会恒 UNVERIFIABLE 中止 restart, 且 applyStopVerifiedFailed
                    // 会把该记录强写 ACTIVE — 届时需给 probe 加"跳过状态检查"变体。
                    return new StopOutcome(StopStatus.UNVERIFIABLE, LastChangeCode.STOP_VERIFY_FAILED,
                            "停止后探活被跳过: " + out.message(),
                            oldPid, 0, null, null, null);
                }
            }
        } while (System.currentTimeMillis() < deadline);

        // 观察结束 (或单轮模式首轮) 仍 FAILED (死 + 0 候选) → 确认停止
        String prefix = force ? "强制停止" : "优雅停止";
        String message = t.reviveWatchMs() <= 0
                ? prefix + "：进程 (PID=" + oldPid + ") 已停止（未观察守护拉起。"
                        + "若该服务存在守护进程，稍后可用「特征匹配」核实是否被重新拉起）。"
                : prefix + "：进程 (PID=" + oldPid + ") 已停止，观察 "
                        + (t.reviveWatchMs() / 1000) + " 秒无重启迹象。";
        return new StopOutcome(StopStatus.STOPPED, force ? LastChangeCode.STOPPED_FORCE
                : LastChangeCode.STOPPED_BY_USER, message, oldPid, 0, null, null, null);
    }

    // ============== 内部: 工具 ==============

    /** 读远端 PGID; 失败返回 null (降级单进程信号) */
    private static Integer readPgid(SshConnection connection, int pid, long probeTimeoutMs) {
        try {
            SshConnection.CommandResult r = connection.exec(
                    "ps -o pgid= -p " + pid + " 2>/dev/null", null, probeTimeoutMs);
            String out = r.stdout() == null ? "" : r.stdout().trim();
            if (out.isEmpty()) {
                return null;
            }
            return Integer.parseInt(out.split("\\s+")[0]);
        } catch (Exception e) {
            log.warn("[processStop] 读 PGID 失败, 降级单进程信号: pid={} error={}", pid, e.getMessage());
            return null;
        }
    }

    private static void sleepQuietly(long ms, int oldPid) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            log.warn("[processStop] 观察等待被中断, 直接结束: pid={}", oldPid);
        }
    }
}

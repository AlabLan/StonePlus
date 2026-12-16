package io.github.alablan.stoneplus.process.service.internal;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.process.command.ProcessDetailCommandBuilder;
import io.github.alablan.stoneplus.process.command.ProcessDetailCommandBuilder.CompositeSnapshot;
import io.github.alablan.stoneplus.process.command.ProcessDetailCommandBuilder.ProcInfoSnapshot;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.CpuTicks;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.DiffMeta;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.EnvBlock;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.EnvVar;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.HostBlock;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.ProcessBlock;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * 进程扩展信息采集器 — 在<strong>已有 SSH 连接</strong>上跑 3 条 /proc 微读命令,
 * 组装 {@link ProcessDetailSnapshot} (展示专用, 不参与任何业务判定).
 * <p>
 * 命令与解析集中在 {@link ProcessDetailCommandBuilder}; 本类只做编排:
 * <ol>
 *     <li>{@code cat stat + status} — 进程状态/线程/内存/峰值/swap/tracerPid</li>
 *     <li>复合 printf 命令 — exe/fd/oom/io/limits/cgroup + 主机画像
 *     (load/cpu/mem/swap/df/uptime) + CLK/PAGE/CORES 换算常量</li>
 *     <li>environ — 交给 {@link EnvRedactor} 解析 + key 名单脱敏</li>
 * </ol>
 * 单条命令失败仅 warn (对应块留 null), 三条全失败返回 null (调用方决定语义).
 * 超时统一走 {@code stone-plus.process.probe-timeout} (固定尺寸微读, 5s 预算负载免疫).
 * <p>
 * <h2>差分派生 ({@link #computeDerived})</h2>
 * utime/stime 与 /proc/stat cpu tick 都是累计值 — 相邻两次快照相减即真实占用率
 * (优于 ps pcpu 的"启动以来均值"), 由落库方 (ResultHandler / collectNow) 用上一次
 * 快照调用 {@link #computeDerived} 填入. 可信条件: 有上一轮 + 间隔 ≤ {@value #MAX_RATE_INTERVAL_SEC}s
 * + tick 未倒退 (倒退 = 进程/主机重启, rate 无意义).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessDetailCollector {

    /** 差分可信的最大间隔 (秒) — 超过视为"间隔异常" (手动补采/停摆), 不落 rate */
    static final long MAX_RATE_INTERVAL_SEC = 24 * 3600L;

    private final StonePlusProperties properties;

    private long probeTimeoutMs() {
        return properties.getProcess().getProbeTimeout().toMillis();
    }

    /**
     * 采集 (复用已有连接, 镜像 ProcessHealthChecker.probe(conn, ...) 语义).
     *
     * @param conn      已建立的 SSH 连接 (Pipeline 注入 / collectNow 自建)
     * @param pid       目标进程 PID (调用方保证 ACTIVE 且 mainPid 非空)
     * @param deployPath 部署路径 (df 查询目标; null 则 df 用 "/" 兜底)
     * @return 快照 (collectedAt=now); 三条命令全无输出 → null
     */
    public ProcessDetailSnapshot collect(SshConnection conn, int pid, String deployPath) {
        long timeout = probeTimeoutMs();
        Instant now = Instant.now();

        // ① stat + status — 失败仅 warn, 块留 null
        ProcInfoSnapshot procInfo = null;
        try {
            procInfo = ProcessDetailCommandBuilder.parseProcInfo(
                    conn.exec(ProcessDetailCommandBuilder.buildProcInfoCommand(pid), timeout).stdout());
        } catch (Exception e) {
            log.warn("[detailCollect] stat/status 读取失败, 进程画像部分留空: pid={} error={}",
                    pid, e.getMessage());
        }

        // ② 复合微读 + 主机画像
        CompositeSnapshot comp = null;
        try {
            comp = ProcessDetailCommandBuilder.parseComposite(
                    conn.exec(ProcessDetailCommandBuilder.buildCompositeCommand(pid, deployPath),
                            timeout).stdout(), deployPath);
        } catch (Exception e) {
            log.warn("[detailCollect] 复合微读失败: pid={} error={}", pid, e.getMessage());
        }

        // ③ environ (解析 + 脱敏一体)
        EnvBlock env = null;
        try {
            env = EnvRedactor.redact(
                    conn.exec(ProcessDetailCommandBuilder.buildEnvCommand(pid), timeout).stdout());
        } catch (Exception e) {
            log.warn("[detailCollect] environ 读取失败, 环境变量留空: pid={} error={}",
                    pid, e.getMessage());
        }

        if (procInfo == null && comp == null
                && (env == null || env.count() == 0)) {
            return null;  // 三条全无输出 (进程已退出/权限全无) — 调用方决定"全失败"语义
        }

        ProcessBlock process = assembleProcessBlock(procInfo, comp);
        HostBlock host = assembleHostBlock(comp);
        return new ProcessDetailSnapshot(now, pid, process, host, env, null);
    }

    /** 进程画像块拼装 (status 优先 / stat 兜底的字段在 parseProcInfo 内已合并) */
    private static ProcessBlock assembleProcessBlock(ProcInfoSnapshot info, CompositeSnapshot comp) {
        if (info == null && comp == null) return null;
        String state = info != null ? info.state() : null;
        Integer threads = info != null ? info.threads() : null;
        Integer tracerPid = info != null ? info.tracerPid() : null;
        return new ProcessBlock(
                state,
                threads,
                info != null ? info.vmRssKb() : null,
                info != null ? info.vmSizeKb() : null,
                info != null ? info.vmHwmKb() : null,
                info != null ? info.vmPeakKb() : null,
                info != null ? info.vmSwapKb() : null,
                tracerPid,
                info != null ? info.nice() : null,
                info != null ? info.utimeTicks() : null,
                info != null ? info.stimeTicks() : null,
                comp != null ? comp.exe() : null,
                comp != null ? comp.exeDeleted() : null,
                comp != null ? comp.fdCount() : null,
                comp != null ? comp.fdLimitSoft() : null,
                comp != null ? comp.fdLimitHard() : null,
                comp != null ? comp.oomScoreAdj() : null,
                comp != null ? comp.ioReadBytes() : null,
                comp != null ? comp.ioWriteBytes() : null,
                comp != null ? comp.cgroup() : null,
                null, null, null);  // 差分派生字段, 由 computeDerived 填
    }

    /** 主机画像块拼装 (全部来自复合命令) */
    private static HostBlock assembleHostBlock(CompositeSnapshot comp) {
        if (comp == null) return null;
        return new HostBlock(
                comp.load1(), comp.load5(), comp.load15(),
                comp.cores(),
                comp.clkTck(),
                comp.cpuTicks(),
                null,  // cpuPercent 差分派生
                comp.memTotalKb(), comp.memFreeKb(), comp.memAvailableKb(),
                comp.memAvailableApprox(),
                comp.buffersKb(), comp.cachedKb(),
                comp.swapTotalKb(), comp.swapFreeKb(),
                comp.uptimeSec(),
                comp.disk(), comp.diskInode());
    }

    /**
     * 差分派生 — 用上一次快照现算 CPU 占用率等指标 (落库前调用, 每轮一次).
     * <p>
     * 口径:
     * <ul>
     *     <li>进程 CPU% = (Δutime+Δstime) / (CLK_TCK × Δt) × 100 — Δt 用快照时刻差
     *     (真实采集间隔), CLK 取本轮复合命令的 getconf 值</li>
     *     <li>主机 CPU% = Δbusy / Δtotal × 100 (busy 不含 idle/iowait, 口径固定在
     *     {@link CpuTicks#busy()})</li>
     *     <li>fd 使用率 = fdCount / fdLimitSoft × 100</li>
     *     <li>RSS 占比 = vmRssKb / memTotalKb × 100</li>
     * </ul>
     * 不可信场景一律 null (不产出误导数字): 无上轮 / 间隔 &gt; 24h / tick 倒退
     * (进程或主机重启) / CLK 缺失 / 除零.
     *
     * @param fresh 本轮原始快照 (process.cpuPercent 等派生位为 null)
     * @param prev  上一次已落库快照 (null = 首次采集)
     * @return 填好派生字段的新快照 (fresh 不变 — record 不可变)
     */
    public static ProcessDetailSnapshot computeDerived(ProcessDetailSnapshot fresh,
                                                       ProcessDetailSnapshot prev) {
        if (fresh == null) return null;
        Long intervalSec = null;
        Boolean rateValid = Boolean.FALSE;
        if (prev != null && prev.collectedAt() != null && fresh.collectedAt() != null) {
            long sec = Duration.between(prev.collectedAt(), fresh.collectedAt()).getSeconds();
            if (sec > 0) {
                intervalSec = sec;
                rateValid = sec <= MAX_RATE_INTERVAL_SEC;
            }
        }
        boolean canRate = Boolean.TRUE.equals(rateValid);

        Double procCpuPercent = null;
        Double fdUsagePercent = null;
        Double rssPercent = null;
        Double hostCpuPercent = null;

        ProcessBlock p = fresh.process();
        ProcessBlock prevP = prev != null ? prev.process() : null;

        // 进程 CPU% — tick 倒退 (PID 被复用/进程重启) → 不产出
        if (canRate && intervalSec != null && p != null && prevP != null
                && p.utimeTicks() != null && p.stimeTicks() != null
                && prevP.utimeTicks() != null && prevP.stimeTicks() != null) {
            long deltaTicks = (p.utimeTicks() - prevP.utimeTicks())
                    + (p.stimeTicks() - prevP.stimeTicks());
            Integer clk = clkOf(fresh, prev);
            if (deltaTicks >= 0 && clk != null && clk > 0) {
                procCpuPercent = 100.0 * deltaTicks / (clk * intervalSec);
            }
        }

        // fd 使用率 / RSS 占比 (无需差分, 有上轮与否都算)
        if (p != null && p.fdCount() != null && p.fdLimitSoft() != null && p.fdLimitSoft() > 0) {
            fdUsagePercent = 100.0 * p.fdCount() / p.fdLimitSoft();
        }
        if (p != null && p.vmRssKb() != null && fresh.host() != null
                && fresh.host().memTotalKb() != null && fresh.host().memTotalKb() > 0) {
            rssPercent = 100.0 * p.vmRssKb() / fresh.host().memTotalKb();
        }

        // 主机 CPU% — total 倒退 (主机重启) → 不产出
        if (canRate && fresh.host() != null && prev != null && prev.host() != null
                && fresh.host().cpuTicks() != null && prev.host().cpuTicks() != null) {
            CpuTicks now = fresh.host().cpuTicks();
            CpuTicks before = prev.host().cpuTicks();
            long deltaTotal = now.total() - before.total();
            long deltaBusy = now.busy() - before.busy();
            if (deltaTotal > 0 && deltaBusy >= 0) {
                hostCpuPercent = 100.0 * deltaBusy / deltaTotal;
            }
        }

        ProcessBlock newProcess = p == null ? null : new ProcessBlock(
                p.state(), p.threads(), p.vmRssKb(), p.vmSizeKb(), p.vmHwmKb(), p.vmPeakKb(),
                p.vmSwapKb(), p.tracerPid(), p.nice(), p.utimeTicks(), p.stimeTicks(),
                p.exe(), p.exeDeleted(), p.fdCount(), p.fdLimitSoft(), p.fdLimitHard(),
                p.oomScoreAdj(), p.ioReadBytes(), p.ioWriteBytes(), p.cgroup(),
                procCpuPercent, fdUsagePercent, rssPercent);
        HostBlock newHost = fresh.host() == null ? null : new HostBlock(
                fresh.host().load1(), fresh.host().load5(), fresh.host().load15(),
                fresh.host().cores(), fresh.host().clkTck(),
                fresh.host().cpuTicks(), hostCpuPercent,
                fresh.host().memTotalKb(), fresh.host().memFreeKb(),
                fresh.host().memAvailableKb(), fresh.host().memAvailableApprox(),
                fresh.host().buffersKb(), fresh.host().cachedKb(),
                fresh.host().swapTotalKb(), fresh.host().swapFreeKb(),
                fresh.host().uptimeSec(), fresh.host().disk(), fresh.host().diskInode());

        // 首次采集也带 DiffMeta(null, false) — 前端可区分"首次"与"从未采集"
        DiffMeta diff = new DiffMeta(intervalSec, rateValid);
        return new ProcessDetailSnapshot(fresh.collectedAt(), fresh.pid(),
                newProcess, newHost, fresh.env(), diff);
    }

    /** CLK 取本轮, 缺失退上轮 (同机同常量); 都缺 → null (差分分母缺失不产出) */
    private static Integer clkOf(ProcessDetailSnapshot fresh, ProcessDetailSnapshot prev) {
        Integer clk = fresh.host() != null ? fresh.host().clkTck() : null;
        if (clk == null && prev != null && prev.host() != null) {
            clk = prev.host().clkTck();
        }
        return clk;
    }
}

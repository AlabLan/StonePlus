package io.github.alablan.stoneplus.process.service.internal;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.CpuTicks;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.DiffMeta;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.EnvBlock;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.EnvVar;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.HostBlock;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.ProcessBlock;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link ProcessDetailCollector} 单测 — 差分派生数学 + 采集编排 (mock SshConnection, 禁连真机).
 *
 * @author Yanglf
 */
class ProcessDetailCollectorTest {

    private static final int CLK = 100;

    // ============== computeDerived: 差分数学 ==============

    @Test
    void computeDerived_processCpuRate() {
        // Δtick = (1300-1000) + (650-500) = 450; CLK=100, Δt=30s → 450/(100*30)*100 = 15%
        ProcessBlock prevProc = processBlock(1000L, 500L);
        ProcessBlock freshProc = processBlock(1300L, 650L);
        ProcessDetailSnapshot prev = snapshot(
                Instant.parse("2026-11-28T10:00:00Z"), prevProc, hostBlock(CLK, null));
        ProcessDetailSnapshot fresh = snapshot(
                Instant.parse("2026-11-28T10:00:30Z"), freshProc, hostBlock(CLK, null));

        ProcessDetailSnapshot r = ProcessDetailCollector.computeDerived(fresh, prev);

        assertThat(r.process().cpuPercent()).isCloseTo(15.0, within(0.001));
        assertThat(r.diff().intervalSec()).isEqualTo(30L);
        assertThat(r.diff().rateValid()).isTrue();
    }

    @Test
    void computeDerived_hostCpuRate() {
        // prev: busy=100, total=1100 (idle 900 iowait 100); fresh: busy=200, total=2100
        // → Δbusy=100, Δtotal=1000 → 10%
        CpuTicks prevTicks = new CpuTicks(100, 0, 0, 900, 100, 0, 0, 0);
        CpuTicks freshTicks = new CpuTicks(200, 0, 0, 1800, 100, 0, 0, 0);
        ProcessDetailSnapshot prev = snapshot(Instant.parse("2026-11-28T10:00:00Z"),
                processBlock(1000L, 500L), hostBlock(CLK, prevTicks));
        ProcessDetailSnapshot fresh = snapshot(Instant.parse("2026-11-28T10:00:30Z"),
                processBlock(1300L, 650L), hostBlock(CLK, freshTicks));

        ProcessDetailSnapshot r = ProcessDetailCollector.computeDerived(fresh, prev);

        assertThat(r.host().cpuPercent()).isCloseTo(10.0, within(0.001));
    }

    @Test
    void computeDerived_firstCollection_noRate_butUsageDerived() {
        // 首次采集 (prev=null): 无 rate, 但 fd 使用率 / RSS 占比仍可算
        ProcessBlock proc = processBlock(0L, 0L);
        proc = new ProcessBlock(proc.state(), proc.threads(), 1024000L, null, null, null, null,
                proc.tracerPid(), proc.nice(), proc.utimeTicks(), proc.stimeTicks(),
                proc.exe(), proc.exeDeleted(), 512, 65536L, proc.fdLimitHard(),
                proc.oomScoreAdj(), proc.ioReadBytes(), proc.ioWriteBytes(), proc.cgroup(),
                null, null, null);
        HostBlock host = hostBlockMemOnly(CLK, 16332000L);
        ProcessDetailSnapshot fresh = snapshot(Instant.now(), proc, host);

        ProcessDetailSnapshot r = ProcessDetailCollector.computeDerived(fresh, null);

        assertThat(r.diff().intervalSec()).isNull();
        assertThat(r.diff().rateValid()).isFalse();
        assertThat(r.process().cpuPercent()).isNull();
        assertThat(r.process().fdUsagePercent()).isCloseTo(100.0 * 512 / 65536, within(0.001));
        assertThat(r.process().rssPercent()).isCloseTo(100.0 * 1024000 / 16332000, within(0.001));
    }

    @Test
    void computeDerived_intervalTooLong_rateInvalid() {
        // 间隔 > 24h (手动补采/停摆) — rate 平均值无意义, 全部不产出
        ProcessDetailSnapshot prev = snapshot(Instant.parse("2026-11-26T10:00:00Z"),
                processBlock(1000L, 500L), hostBlock(CLK, null));
        ProcessDetailSnapshot fresh = snapshot(Instant.parse("2026-11-28T10:00:30Z"),
                processBlock(1300L, 650L), hostBlock(CLK, null));

        ProcessDetailSnapshot r = ProcessDetailCollector.computeDerived(fresh, prev);

        assertThat(r.diff().intervalSec()).isEqualTo(172830L);
        assertThat(r.diff().rateValid()).isFalse();
        assertThat(r.process().cpuPercent()).isNull();
        assertThat(r.host().cpuPercent()).isNull();
    }

    @Test
    void computeDerived_tickRegression_processRestarted_noRate() {
        // PID 被复用/进程重启 → tick 倒退 → 不产出误导性的负值/零值
        ProcessDetailSnapshot prev = snapshot(Instant.parse("2026-11-28T10:00:00Z"),
                processBlock(999999L, 500000L), hostBlock(CLK, null));
        ProcessDetailSnapshot fresh = snapshot(Instant.parse("2026-11-28T10:00:30Z"),
                processBlock(100L, 50L), hostBlock(CLK, null));

        ProcessDetailSnapshot r = ProcessDetailCollector.computeDerived(fresh, prev);

        assertThat(r.process().cpuPercent()).isNull();
    }

    @Test
    void computeDerived_clkMissing_noProcRate() {
        // CLK 缺失 (getconf 不可用的极简镜像) — 差分分母缺失, 进程 rate 不产出
        ProcessDetailSnapshot prev = snapshot(Instant.parse("2026-11-28T10:00:00Z"),
                processBlock(1000L, 500L), hostBlock(null, null));
        ProcessDetailSnapshot fresh = snapshot(Instant.parse("2026-11-28T10:00:30Z"),
                processBlock(1300L, 650L), hostBlock(null, null));

        ProcessDetailSnapshot r = ProcessDetailCollector.computeDerived(fresh, prev);

        assertThat(r.process().cpuPercent()).isNull();
    }

    @Test
    void computeDerived_prevClkFallsBack() {
        // 本轮 CLK 缺失退上轮 (同机同常量, HostBlock.clkTck 跨轮可用)
        ProcessDetailSnapshot prev = snapshot(Instant.parse("2026-11-28T10:00:00Z"),
                processBlock(1000L, 500L), hostBlock(CLK, null));
        ProcessDetailSnapshot fresh = snapshot(Instant.parse("2026-11-28T10:00:30Z"),
                processBlock(1300L, 650L), hostBlock(null, null));

        ProcessDetailSnapshot r = ProcessDetailCollector.computeDerived(fresh, prev);

        assertThat(r.process().cpuPercent()).isCloseTo(15.0, within(0.001));
    }

    @Test
    void computeDerived_nullFresh_returnsNull() {
        assertThat(ProcessDetailCollector.computeDerived(null, null)).isNull();
    }

    // ============== collect: 编排 (mock 连接) ==============

    @Test
    void collect_assemblesFromThreeCommands() {
        SshConnection conn = mock(SshConnection.class);
        when(conn.exec(anyString(), anyLong())).thenAnswer(inv -> {
            String cmd = inv.getArgument(0);
            if (cmd.startsWith("cat /proc/1234/stat")) {
                return new SshConnection.CommandResult(0,
                        "1234 (java) S 1 1 1 0 -1 0 0 0 0 0 5000 2500 0 0 10 5 48 1\n"
                                + "State:\tS (sleeping)\nThreads:\t48\nVmRSS:\t 1024000 kB\n", "", 5);
            }
            if (cmd.startsWith("printf 'EXE=")) {
                return new SshConnection.CommandResult(0, """
                        EXE=/usr/bin/java
                        FD=16
                        OOM=0
                        CLK=100
                        CORES=8
                        MEMINFO=MemTotal: 16332000 kB;MemFree: 8000000 kB;
                        """, "", 5);
            }
            if (cmd.startsWith("cat /proc/1234/environ")) {
                return new SshConnection.CommandResult(0, "PATH=/usr/bin\nDB_PASS=secret\n", "", 5);
            }
            return new SshConnection.CommandResult(0, "", "", 1);
        });

        StonePlusProperties props = new StonePlusProperties();
        ProcessDetailCollector collector = new ProcessDetailCollector(props);
        ProcessDetailSnapshot s = collector.collect(conn, 1234, "/opt/app");

        assertThat(s).isNotNull();
        assertThat(s.pid()).isEqualTo(1234);
        assertThat(s.collectedAt()).isNotNull();
        assertThat(s.process().state()).isEqualTo("S (sleeping)");
        assertThat(s.process().utimeTicks()).isEqualTo(5000L);
        assertThat(s.process().exe()).isEqualTo("/usr/bin/java");
        assertThat(s.process().fdCount()).isEqualTo(16);
        assertThat(s.process().cpuPercent()).isNull();  // 派生位未填
        assertThat(s.host().cores()).isEqualTo(8);
        assertThat(s.host().clkTck()).isEqualTo(100);
        assertThat(s.host().memTotalKb()).isEqualTo(16332000L);
        assertThat(s.env().count()).isEqualTo(2);
        assertThat(s.env().vars()).extracting(EnvVar::k)
                .containsExactly("DB_PASS", "PATH");
        assertThat(s.env().vars().get(0).masked()).isTrue();  // DB_PASS 打码
    }

    @Test
    void collect_allCommandsEmpty_returnsNull() {
        SshConnection conn = mock(SshConnection.class);
        when(conn.exec(anyString(), anyLong()))
                .thenReturn(new SshConnection.CommandResult(1, "", "err", 1));

        StonePlusProperties props = new StonePlusProperties();
        ProcessDetailCollector collector = new ProcessDetailCollector(props);
        assertThat(collector.collect(conn, 1234, "/opt/app")).isNull();
    }

    @Test
    void collect_commandThrows_failSoftPartialSnapshot() {
        // 复合命令抛异常 → 对应块留 null, 其余正常产出
        SshConnection conn = mock(SshConnection.class);
        when(conn.exec(anyString(), anyLong())).thenAnswer(inv -> {
            String cmd = inv.getArgument(0);
            if (cmd.startsWith("printf 'EXE=")) throw new RuntimeException("ssh channel boom");
            if (cmd.startsWith("cat /proc/1234/stat")) {
                return new SshConnection.CommandResult(0,
                        "1234 (java) S 1 1 1 0 -1 0 0 0 0 0 5000 2500 0 0 10 5 48 1\n", "", 5);
            }
            return new SshConnection.CommandResult(0, "KEY=value\n", "", 5);
        });

        StonePlusProperties props = new StonePlusProperties();
        ProcessDetailCollector collector = new ProcessDetailCollector(props);
        ProcessDetailSnapshot s = collector.collect(conn, 1234, "/opt/app");

        assertThat(s).isNotNull();
        assertThat(s.process().utimeTicks()).isEqualTo(5000L);
        assertThat(s.process().exe()).isNull();       // 复合命令失败 → exe/fd 等 null
        assertThat(s.host()).isNull();
        assertThat(s.env().count()).isEqualTo(1);
    }

    // ============== 构造辅助 ==============

    private static ProcessBlock processBlock(long utime, long stime) {
        return new ProcessBlock("S", 48, null, null, null, null, null, 0, 0,
                utime, stime, null, null, null, null, null, null, null, null, null,
                null, null, null);
    }

    /** 基础主机块 (可空 clk/ticks — null 明确传 {@code (Integer) null} 防重载歧义) */
    private static HostBlock hostBlock(Integer clk, CpuTicks ticks) {
        return hostBlockFull(clk, ticks, null);
    }

    /** 仅带内存总量 (RSS 占比用例) */
    private static HostBlock hostBlockMemOnly(Integer clk, Long memTotalKb) {
        return hostBlockFull(clk, null, memTotalKb);
    }

    private static HostBlock hostBlockFull(Integer clk, CpuTicks ticks, Long memTotalKb) {
        return new HostBlock(null, null, null, 8, clk, ticks, null,
                memTotalKb, null, null, null, null, null, null, null, null, null, null);
    }

    private static ProcessDetailSnapshot snapshot(Instant at, ProcessBlock proc, HostBlock host) {
        return new ProcessDetailSnapshot(at, 1234, proc, host,
                new EnvBlock(0, false, List.of()), null);
    }
}

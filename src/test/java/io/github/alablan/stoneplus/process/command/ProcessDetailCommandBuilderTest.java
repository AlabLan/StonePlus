package io.github.alablan.stoneplus.process.command;

import io.github.alablan.stoneplus.process.command.ProcessDetailCommandBuilder.CompositeSnapshot;
import io.github.alablan.stoneplus.process.command.ProcessDetailCommandBuilder.ProcInfoSnapshot;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ProcessDetailCommandBuilder} 单测 — 命令串形态 + 解析器 (真实 /proc 输出形态).
 * <p>
 * 解析器锁定的坑:
 * <ul>
 *     <li>stat 行 comm 含空格/右括号 → 最后一个 {@code )} 之后切分</li>
 *     <li>status Vm* 值带 " kB" 后缀</li>
 *     <li>复合命令逐行 {@code K=V} — EXE 路径含空格 / IO MEMINFO 压行尾分号</li>
 *     <li>FD=0 必是读不到 (进程至少 std 三 fd) → null</li>
 *     <li>MemAvailable 缺失 (kernel 3.10) → Free+Buffers+Cached 近似</li>
 * </ul>
 *
 * @author Yanglf
 */
class ProcessDetailCommandBuilderTest {

    // ============== 命令构造 ==============

    @Test
    void procInfoCommand_twoFilesSingleCat() {
        String cmd = ProcessDetailCommandBuilder.buildProcInfoCommand(1234);
        assertThat(cmd).isEqualTo("cat /proc/1234/stat /proc/1234/status 2>/dev/null");
    }

    @Test
    void compositeCommand_containsAllProbes_withQuotedPath() {
        String cmd = ProcessDetailCommandBuilder.buildCompositeCommand(1234, "/opt/myapp");
        assertThat(cmd).contains("printf 'EXE=%s");
        assertThat(cmd).contains("readlink /proc/1234/exe");
        assertThat(cmd).contains("ls /proc/1234/fd");
        assertThat(cmd).contains("oom_score_adj");
        assertThat(cmd).contains("^(read_bytes|write_bytes)");
        assertThat(cmd).contains("grep 'open files' /proc/1234/limits");
        assertThat(cmd).contains("/proc/1234/cgroup");
        assertThat(cmd).contains("getconf CLK_TCK");
        assertThat(cmd).contains("getconf PAGESIZE");
        assertThat(cmd).contains("_NPROCESSORS_ONLN");
        assertThat(cmd).contains("/proc/loadavg");
        assertThat(cmd).contains("grep '^cpu ' /proc/stat");
        assertThat(cmd).contains("^(MemTotal|MemFree|MemAvailable|Buffers|Cached|SwapTotal|SwapFree):");
        assertThat(cmd).contains("/proc/uptime");
        assertThat(cmd).contains("df -kP '/opt/myapp'");
        assertThat(cmd).contains("df -iP '/opt/myapp'");
    }

    @Test
    void compositeCommand_nullPathFallsBackToRoot() {
        String cmd = ProcessDetailCommandBuilder.buildCompositeCommand(1, null);
        assertThat(cmd).contains("df -kP '/'");
    }

    @Test
    void envCommand_trConvertedToNewline() {
        assertThat(ProcessDetailCommandBuilder.buildEnvCommand(9))
                .isEqualTo("cat /proc/9/environ 2>/dev/null | tr '\\0' '\\n'");
    }

    // ============== parseProcInfo ==============

    @Test
    void parseProcInfo_statAndStatusMerged() {
        // 真实 /proc/stat + /proc/status 形态 (cat 两个文件拼接输出)
        String out = """
                1234 (java) S 1 1234 1234 0 -1 4194560 0 0 0 0 5000 2500 0 0 10 5 48 1 0 0 0 0 0
                Name:\tjava
                State:\tS (sleeping)
                Threads:\t48
                TracerPid:\t0
                VmPeak:\t 4021236 kB
                VmSize:\t 4012345 kB
                VmRSS:\t 1024000 kB
                VmHWM:\t 1200000 kB
                VmSwap:\t 512 kB
                """;
        ProcInfoSnapshot r = ProcessDetailCommandBuilder.parseProcInfo(out);

        assertThat(r.state()).isEqualTo("S (sleeping)");  // status 全文优先 (stat 的紧凑 "S" 是兜底)
        assertThat(r.threads()).isEqualTo(48);
        assertThat(r.tracerPid()).isZero();
        assertThat(r.vmRssKb()).isEqualTo(1024000L);
        assertThat(r.vmSizeKb()).isEqualTo(4012345L);
        assertThat(r.vmHwmKb()).isEqualTo(1200000L);
        assertThat(r.vmPeakKb()).isEqualTo(4021236L);
        assertThat(r.vmSwapKb()).isEqualTo(512L);
        assertThat(r.nice()).isEqualTo(5);          // stat t[16]
        assertThat(r.utimeTicks()).isEqualTo(5000L); // stat t[11]
        assertThat(r.stimeTicks()).isEqualTo(2500L); // stat t[12]
    }

    @Test
    void parseProcInfo_commWithSpacesAndParens_lastCloseParenSplit() {
        // comm 含空格与右括号: "(my (weird) app)" — 最后一个 ')' 之后才是定长字段
        // 字段序: state ppid pgrp session tty tpgid flags minflt cminflt majflt cmajflt utime stime
        //        cutime cstime priority nice num_threads → utime 在 idx 11
        String out = "8888 (my (weird) app) R 1 1 1 0 -1 0 0 0 0 0 100 200 0 0 20 -10 3 1 0 0\n";
        ProcInfoSnapshot r = ProcessDetailCommandBuilder.parseProcInfo(out);

        assertThat(r.state()).isEqualTo("R");
        assertThat(r.utimeTicks()).isEqualTo(100L);
        assertThat(r.stimeTicks()).isEqualTo(200L);
        assertThat(r.nice()).isEqualTo(-10);
        assertThat(r.threads()).isEqualTo(3);
    }

    @Test
    void parseProcInfo_statusOnly_statFieldsNull() {
        String out = "Name:\tjava\nState:\tS (sleeping)\nThreads:\t10\n";
        ProcInfoSnapshot r = ProcessDetailCommandBuilder.parseProcInfo(out);
        assertThat(r.state()).isEqualTo("S (sleeping)");
        assertThat(r.threads()).isEqualTo(10);
        assertThat(r.utimeTicks()).isNull();
        assertThat(r.nice()).isNull();
    }

    @Test
    void parseProcInfo_blankOutput_null() {
        // 空输出 (进程已退出) → null, 采集层据此判"该块失败"
        assertThat(ProcessDetailCommandBuilder.parseProcInfo(null)).isNull();
        assertThat(ProcessDetailCommandBuilder.parseProcInfo("")).isNull();
    }

    // ============== parseComposite ==============

    @Test
    void parseComposite_allProbesParsed() {
        String out = """
                EXE=/usr/local/jdk1.8.0_301/bin/java
                FD=512
                OOM=0
                IO=read_bytes: 123456;write_bytes: 7890;
                LIMITS=Max open files 1024 65536 files
                CGROUP=12:devices:/system.slice/myapp;11:blkio:/system.slice/myapp;
                CLK=100
                PAGE=4096
                CORES=8
                LOAD=0.52 0.58 0.59 2/847 12345
                CPUSTAT=cpu  100 20 300 90000 40 5 10 15 0 0
                MEMINFO=MemTotal: 16332000 kB;MemFree: 8000000 kB;MemAvailable: 9000000 kB;Buffers: 300000 kB;Cached: 400000 kB;SwapTotal: 2097148 kB;SwapFree: 2090000 kB;
                UPTIME=123456.78 987654.32
                DF=/dev/sda1 209712380 104856190 104856190 50% /opt/app
                DF_I=/dev/sda1 13107200 6553600 6553600 50% /opt/app
                """;
        CompositeSnapshot r = ProcessDetailCommandBuilder.parseComposite(out, "/opt/app");

        assertThat(r.exe()).isEqualTo("/usr/local/jdk1.8.0_301/bin/java");
        assertThat(r.exeDeleted()).isFalse();
        assertThat(r.fdCount()).isEqualTo(512);
        assertThat(r.oomScoreAdj()).isZero();
        assertThat(r.ioReadBytes()).isEqualTo(123456L);
        assertThat(r.ioWriteBytes()).isEqualTo(7890L);
        assertThat(r.fdLimitSoft()).isEqualTo(1024L);
        assertThat(r.fdLimitHard()).isEqualTo(65536L);
        assertThat(r.cgroup()).contains("/system.slice/myapp");
        assertThat(r.clkTck()).isEqualTo(100);
        assertThat(r.pageSize()).isEqualTo(4096L);
        assertThat(r.cores()).isEqualTo(8);
        assertThat(r.load1()).isEqualTo(0.52);
        assertThat(r.load5()).isEqualTo(0.58);
        assertThat(r.load15()).isEqualTo(0.59);
        assertThat(r.cpuTicks().user()).isEqualTo(100);
        assertThat(r.cpuTicks().nice()).isEqualTo(20);
        assertThat(r.cpuTicks().system()).isEqualTo(300);
        assertThat(r.cpuTicks().idle()).isEqualTo(90000);
        assertThat(r.cpuTicks().iowait()).isEqualTo(40);
        assertThat(r.cpuTicks().irq()).isEqualTo(5);
        assertThat(r.cpuTicks().softirq()).isEqualTo(10);
        assertThat(r.cpuTicks().steal()).isEqualTo(15);
        assertThat(r.cpuTicks().busy()).isEqualTo(100 + 20 + 300 + 5 + 10 + 15);
        assertThat(r.cpuTicks().total()).isEqualTo(100 + 20 + 300 + 90000 + 40 + 5 + 10 + 15);
        assertThat(r.memTotalKb()).isEqualTo(16332000L);
        assertThat(r.memFreeKb()).isEqualTo(8000000L);
        assertThat(r.memAvailableKb()).isEqualTo(9000000L);
        assertThat(r.memAvailableApprox()).isFalse();  // MemAvailable 原生存在
        assertThat(r.buffersKb()).isEqualTo(300000L);
        assertThat(r.cachedKb()).isEqualTo(400000L);
        assertThat(r.swapTotalKb()).isEqualTo(2097148L);
        assertThat(r.swapFreeKb()).isEqualTo(2090000L);
        assertThat(r.uptimeSec()).isEqualTo(123456L);
        assertThat(r.disk().path()).isEqualTo("/opt/app");  // 入参回传, 不解析含空格挂载列
        assertThat(r.disk().total()).isEqualTo(209712380L);
        assertThat(r.disk().used()).isEqualTo(104856190L);
        assertThat(r.disk().avail()).isEqualTo(104856190L);
        assertThat(r.disk().usePercent()).isEqualTo(50.0);
        assertThat(r.disk().unit()).isEqualTo("KB");
        assertThat(r.diskInode().total()).isEqualTo(13107200L);
        assertThat(r.diskInode().unit()).isEqualTo("inodes");
    }

    @Test
    void parseComposite_exeDeletedMarker() {
        // 发版覆盖后未重启: exe 带 "(deleted)" 后缀 (含空格, 行解析不受影响)
        String out = "EXE=/opt/app/bin/server (deleted)\nFD=16\n";
        CompositeSnapshot r = ProcessDetailCommandBuilder.parseComposite(out, "/opt/app");
        assertThat(r.exe()).isEqualTo("/opt/app/bin/server (deleted)");
        assertThat(r.exeDeleted()).isTrue();
    }

    @Test
    void parseComposite_fdZeroMeansUnreadable() {
        // 无权限: ls 报错被吞, wc 数到 0 — 进程至少有 std 三 fd, 0 必是读不到
        CompositeSnapshot r = ProcessDetailCommandBuilder.parseComposite("FD=0\n", null);
        assertThat(r.fdCount()).isNull();
    }

    @Test
    void parseComposite_negativeOomScoreAdj() {
        CompositeSnapshot r = ProcessDetailCommandBuilder.parseComposite("OOM=-1000\n", null);
        assertThat(r.oomScoreAdj()).isEqualTo(-1000);
    }

    @Test
    void parseComposite_memAvailableMissing_approxFromFreeBuffersCached() {
        // kernel 3.10 (CentOS 7) 无 MemAvailable → Free + Buffers + Cached 近似
        String out = "MEMINFO=MemTotal: 16332000 kB;MemFree: 8000000 kB;Buffers: 300000 kB;Cached: 400000 kB;\n";
        CompositeSnapshot r = ProcessDetailCommandBuilder.parseComposite(out, null);
        assertThat(r.memAvailableKb()).isEqualTo(8000000L + 300000L + 400000L);
        assertThat(r.memAvailableApprox()).isTrue();
    }

    @Test
    void parseComposite_exeValueWithEquals_keptIntact() {
        // value 内含 '=' — KEY_LINE 正则 key 全大写, 不会被误切
        String out = "EXE=/opt/a=b/bin/java\nIO=read_bytes: 5;write_bytes: 6;\n";
        CompositeSnapshot r = ProcessDetailCommandBuilder.parseComposite(out, null);
        assertThat(r.exe()).isEqualTo("/opt/a=b/bin/java");
        assertThat(r.ioReadBytes()).isEqualTo(5L);
        assertThat(r.ioWriteBytes()).isEqualTo(6L);
    }

    @Test
    void parseComposite_blankOutput_null() {
        assertThat(ProcessDetailCommandBuilder.parseComposite(null, "/opt")).isNull();
        assertThat(ProcessDetailCommandBuilder.parseComposite("  ", "/opt")).isNull();
    }
}

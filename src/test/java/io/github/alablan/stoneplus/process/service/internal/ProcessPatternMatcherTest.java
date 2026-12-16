package io.github.alablan.stoneplus.process.service.internal;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.host.service.HostCredentialService;
import io.github.alablan.stoneplus.process.command.ProcessMatchCommandBuilder;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link ProcessPatternMatcher#parseCandidates} 单测.
 * <p>
 * 锁定 v1 勘误 3: 真实 GNU ps (procps) 输出是<strong>空格填充对齐</strong>而非 tab,
 * 早期按 {@code \t} 切分导致真实机器全量解析 0 行. 以下用例全部用真实 ps 输出格式
 * (cat -A 实测) 验证.
 *
 * @author Yanglf
 */
class ProcessPatternMatcherTest {

    @Test
    void realPsOutput_spacePadded_parsedCorrectly() {
        // 真实 CentOS 7 输出: 列空格填充, START=2 token (May 08), ETIME=DD-hh:mm:ss
        String ps = "    1     0 root     -     May 08 841-06:16:34 /usr/lib/systemd/systemd --system --deserialize 24\n"
                + " 2649  2628 root     -     Apr 11 503-01:34:21 node output/server/index.mjs\n"
                + "32294     1 appuser     -     Mar 27 518-06:17:20 /opt/myapp/node_exporter/node_exporter_run_version/node_exporter --web.listen-address=localhost:9100\n";

        List<ProcessCandidate> r = ProcessPatternMatcher.parseCandidates(ps);

        assertThat(r).hasSize(3);

        ProcessCandidate systemd = r.get(0);
        assertThat(systemd.pid()).isEqualTo(1);
        assertThat(systemd.ppid()).isEqualTo(0);
        assertThat(systemd.user()).isEqualTo("root");
        assertThat(systemd.cwd()).isEqualTo("-");  // ps 原值保留 (双 cwd 展示)<｜end▁of▁thinking｜>
        assertThat(systemd.realCwd()).isNull();    // 权威值等待 enrichCwd 填充
        assertThat(systemd.startTime()).isEqualTo("May 08");
        assertThat(systemd.etime()).isEqualTo("841-06:16:34");
        assertThat(systemd.cmdline()).isEqualTo("/usr/lib/systemd/systemd --system --deserialize 24");

        ProcessCandidate node = r.get(1);
        assertThat(node.pid()).isEqualTo(2649);
        assertThat(node.ppid()).isEqualTo(2628);
        assertThat(node.cmdline()).isEqualTo("node output/server/index.mjs");
    }

    @Test
    void todayStarted_hhmmStart_parsedCorrectly() {
        // START=HH:MM (今天启动, 1 token) — 从右往左定位 ETIME, 不会误抓 START
        String ps = "  456     1 root     -     10:23 01:23 java -jar myapp.jar\n";

        List<ProcessCandidate> r = ProcessPatternMatcher.parseCandidates(ps);

        assertThat(r).hasSize(1);
        ProcessCandidate c = r.get(0);
        assertThat(c.pid()).isEqualTo(456);
        assertThat(c.startTime()).isEqualTo("10:23");
        assertThat(c.etime()).isEqualTo("01:23");
        assertThat(c.cmdline()).isEqualTo("java -jar myapp.jar");
    }

    @Test
    void tabSeparatedInput_stillCompatible() {
        // 旧 IT stub 数据 (tab 分隔) 兼容 — split("\\s+") 对 tab 同样生效
        String ps = "12345\t0\troot\t/opt/myapp\t10:23\t01:23\tjava -jar myapp.jar\n";

        List<ProcessCandidate> r = ProcessPatternMatcher.parseCandidates(ps);

        assertThat(r).hasSize(1);
        ProcessCandidate c = r.get(0);
        assertThat(c.pid()).isEqualTo(12345);
        assertThat(c.ppid()).isEqualTo(0);
        assertThat(c.cwd()).isEqualTo("/opt/myapp");
        assertThat(c.cmdline()).isEqualTo("java -jar myapp.jar");
    }

    @Test
    void cmdWithSpaces_keptAsOneField() {
        String ps = " 7777     1 root     /opt/myapp 11:00 02:00 bash /opt/my app/start.sh\n";

        List<ProcessCandidate> r = ProcessPatternMatcher.parseCandidates(ps);

        assertThat(r).hasSize(1);
        assertThat(r.get(0).cmdline()).isEqualTo("bash /opt/my app/start.sh");
    }

    @Test
    void cwdQuestionMark_keptRaw() {
        // ps 原值保留 ('?' 展示给用户, 与 '-' 同理 — 双 cwd 展示需求)
        String ps = "  456     1 root     ?     10:23 01:23 java -jar myapp.jar\n";

        List<ProcessCandidate> r = ProcessPatternMatcher.parseCandidates(ps);

        assertThat(r).hasSize(1);
        assertThat(r.get(0).cwd()).isEqualTo("?");
    }

    @Test
    void lstart_fullTimestamp_parsedCorrectly() {
        // v1 用 lstart (完整启动时间) 消除 -o start 跨年份无年份歧义:
        // "Mar 27" 无法区分 2025/2026, lstart 直接给 "Thu Mar 27 16:11:56 2025"
        String ps = "32294     1 appuser     -     Thu Mar 27 16:11:56 2025 518-06:25:30 /opt/myapp/node_exporter/.../node_exporter\n";

        List<ProcessCandidate> r = ProcessPatternMatcher.parseCandidates(ps);

        assertThat(r).hasSize(1);
        ProcessCandidate c = r.get(0);
        assertThat(c.startTime()).isEqualTo("Thu Mar 27 16:11:56 2025");
        assertThat(c.etime()).isEqualTo("518-06:25:30");
        // lstart 里的 16:11:56 不能被误当成 etime (从右往左定位)
        assertThat(c.cmdline()).isEqualTo("/opt/myapp/node_exporter/.../node_exporter");
    }

    @Test
    void doneMarkerAndBlankLines_skipped() {
        String ps = "\n"
                + "  456     1 root     -     10:23 01:23 java -jar myapp.jar\n"
                + ProcessMatchCommandBuilder.DONE_MARKER + "\n";

        List<ProcessCandidate> r = ProcessPatternMatcher.parseCandidates(ps);

        assertThat(r).hasSize(1);
    }

    @Test
    void malformedLine_pidInvalid_skipped() {
        // PID 非数字 → 跳过; 只有 2 个 token 的行 → 跳过
        String ps = "abc 1 root - 10:23 01:23 foo\n"
                + "123 1\n";

        List<ProcessCandidate> r = ProcessPatternMatcher.parseCandidates(ps);

        assertThat(r).isEmpty();
    }

    @Test
    void noEtimeFound_fallbackPrefixOnly() {
        // 异常输出 (整行无 etime 格式 token): 保留 PID/PPID/USER/CWD, 剩余当 cmdline
        String ps = "  456     1 root     /opt/weird   weird stuff here\n";

        List<ProcessCandidate> r = ProcessPatternMatcher.parseCandidates(ps);

        assertThat(r).hasSize(1);
        ProcessCandidate c = r.get(0);
        assertThat(c.pid()).isEqualTo(456);
        assertThat(c.etime()).isNull();
        assertThat(c.cmdline()).contains("weird stuff here");
    }

    // ============== shell 包装进程过滤 (v1 勘误 6 兜底) ==============

    @Test
    void bashWrapper_oldCommandForm_filtered() {
        // 旧版启动命令 (无子 shell 双 fork) 的 bash -c wrapper 伴随长驻进程存活,
        // cmdline 含完整启动命令 → 必须被过滤, 否则候选 +1 无法 confirm-bind
        String ps = "21141     1 appuser     -     Thu Aug 27 23:37:28 2026 01:28 bash -c cd /opt/myapp/node_exporter && setsid /opt/myapp/node_exporter/node_exporter_run_version/node_exporter --web.listen-address=localhost:9100 > /dev/null 2>&1 < /dev/null & echo STARTED\n"
                + "21142 21141 appuser     -     Thu Aug 27 23:37:28 2026 01:28 /opt/myapp/node_exporter/node_exporter_run_version/node_exporter --web.listen-address=localhost:9100\n";

        List<ProcessCandidate> r = ProcessPatternMatcher.parseCandidates(ps);

        assertThat(r).hasSize(1);
        ProcessCandidate c = r.get(0);
        assertThat(c.pid()).isEqualTo(21142);
        assertThat(c.cmdline()).startsWith("/opt/myapp/node_exporter");
    }

    @Test
    void bashWrapper_newCommandForm_filtered() {
        // 新版启动命令 (子 shell 双 fork) 的 wrapper: bash -c cd <path> && ( setsid ... & exit 0 )
        String ps = " 9901     1 appuser     -     Thu Aug 27 23:50:00 2026 00:05 bash -c cd /opt/myapp && ( setsid java -jar myapp.jar > /dev/null 2>&1 < /dev/null & exit 0 ) ; echo STARTED\n"
                + " 9902  9901 appuser     -     Thu Aug 27 23:50:00 2026 00:05 java -jar myapp.jar\n";

        List<ProcessCandidate> r = ProcessPatternMatcher.parseCandidates(ps);

        assertThat(r).hasSize(1);
        assertThat(r.get(0).pid()).isEqualTo(9902);
    }

    @Test
    void bashWrapper_shForm_filtered() {
        String ps = " 6601     1 root     -     Thu Aug 27 10:00:00 2026 01:00 sh -c cd /opt/app && setsid ./app > /dev/null 2>&1 < /dev/null & echo STARTED\n";

        List<ProcessCandidate> r = ProcessPatternMatcher.parseCandidates(ps);

        assertThat(r).isEmpty();
    }

    @Test
    void businessProcess_bashScript_notFiltered() {
        // 业务进程是 bash 脚本 (cmdline 不以 bash -c 开头) → 保留
        String ps = " 7001     1 appuser     -     Thu Aug 27 10:00:00 2026 01:00 bash /tmp/sp_abc123.sh\n";

        List<ProcessCandidate> r = ProcessPatternMatcher.parseCandidates(ps);

        assertThat(r).hasSize(1);
        assertThat(r.get(0).cmdline()).isEqualTo("bash /tmp/sp_abc123.sh");
    }

    @Test
    void businessProcess_bashDashC_noSetsid_notFiltered() {
        // 用户 exec_start 就是 bash -c 'java ...' (不含 setsid) → 是业务进程, 保留
        String ps = " 7101     1 appuser     -     Thu Aug 27 10:00:00 2026 01:00 bash -c java -jar app.jar\n";

        List<ProcessCandidate> r = ProcessPatternMatcher.parseCandidates(ps);

        assertThat(r).hasSize(1);
        assertThat(r.get(0).cmdline()).isEqualTo("bash -c java -jar app.jar");
    }

    // ============== 僵尸条目过滤 (2026-09-04, stop 误判 STOP_TIMEOUT 修复配套) ==============

    @Test
    void zombieDefunctEntry_filtered() {
        // 真实僵尸行 (生产主机 实测): cmd 列 "[java] <defunct>", cwd='-',
        // ETIME 仍是原进程的 959 天 — 泛特征 "java" / USER 列 "dc_dg_ap_mc" 都会命中整行,
        // 不剔除 → 候选=1 → REBIND 误绑死 PID
        String ps = "31823 31736 dc_dg_ap_mc - Thu Mar 27 16:11:56 2025 959-06:16:34 [java] <defunct>\n";

        List<ProcessCandidate> r = ProcessPatternMatcher.parseCandidates(ps);

        assertThat(r).isEmpty();
    }

    @Test
    void zombieAmongLiveEntries_onlyDefunctFiltered() {
        String ps = "31823 31736 dc_dg_ap_mc - Thu Mar 27 16:11:56 2025 959-06:16:34 [java] <defunct>\n"
                + "33835     1 dc_dg_ap_mc /opt/app Thu Mar 27 16:11:56 2025 01:23 java -jar myapp.jar\n";

        List<ProcessCandidate> r = ProcessPatternMatcher.parseCandidates(ps);

        assertThat(r).hasSize(1);
        assertThat(r.get(0).pid()).isEqualTo(33835);
        assertThat(r.get(0).cmdline()).isEqualTo("java -jar myapp.jar");
    }

    @Test
    void isDefunct_boundaries() {
        assertThat(ProcessPatternMatcher.isDefunct(null)).isFalse();
        assertThat(ProcessPatternMatcher.isDefunct("")).isFalse();
        assertThat(ProcessPatternMatcher.isDefunct("java -jar myapp.jar")).isFalse();
        assertThat(ProcessPatternMatcher.isDefunct("[java] <defunct>")).isTrue();
        assertThat(ProcessPatternMatcher.isDefunct("bash -c grep defunct x")).isFalse();  // 无 <> 标记不误伤
    }

    @Test
    void parseCwdBatch_tabSeparated_pidToCwd() {
        // buildReadCwdCommand 的输出: PID\tCWD 每行, CWD 可含空格
        String out = "8085\t/opt/myapp/node_exporter\n"
                + "2649\t/opt/my app dir\n"          // CWD 含空格, tab 分隔不受影响
                + "1\t/\n";

        java.util.Map<Integer, String> map = ProcessPatternMatcher.parseCwdBatch(out);

        assertThat(map).hasSize(3);
        assertThat(map.get(8085)).isEqualTo("/opt/myapp/node_exporter");
        assertThat(map.get(2649)).isEqualTo("/opt/my app dir");
        assertThat(map.get(1)).isEqualTo("/");
    }

    @Test
    void parseCwdBatch_blankLine_ignored() {
        java.util.Map<Integer, String> map = ProcessPatternMatcher.parseCwdBatch(
                "8085\t/home/appuser\n\n9999\t\n");
        assertThat(map).containsOnlyKeys(8085);
    }

    @Test
    void parseCandidates_keepsPsCwd_andRealCwdInitiallyNull() {
        // ps 输出的 cwd 是 '-' (CentOS procps 常见), realCwd 由 enrichCwd 后续填充
        String ps = "32294     1 appuser     -     Mar 27 518-06:17:20 /opt/myapp/node_exporter/node_exporter_run_version/node_exporter\n";

        List<ProcessCandidate> r = ProcessPatternMatcher.parseCandidates(ps);

        assertThat(r).hasSize(1);
        assertThat(r.get(0).cwd()).isEqualTo("-");   // ps 原值保留
        assertThat(r.get(0).realCwd()).isNull();     // 权威值等待 enrichCwd 填充
    }

    // ============== readProcMeta 监听端口三态 (2026-11-10 空列表语义修复) ==============
    // 修复前: parseListeningPorts 只为出现在 ss 输出里的 pid 建键, get(pid) 对「无监听 pid」
    // 返回 null → 「无监听」恒错成「未知」, [] 状态经真实链路写不进库. 修复后: 扫描成功但
    // 无该 pid 行 = 确认无监听 → 空列表; null 只留给 ss/netstat 全失败的采集链路.

    @Test
    void readProcMeta_ssSucceeds_pidWithoutPorts_returnsEmptyList() {
        ProcessPatternMatcher matcher = newMatcher();
        SshConnection conn = mock(SshConnection.class);
        when(conn.exec(anyString(), any(), anyLong())).thenAnswer(inv -> {
            String cmd = inv.getArgument(0);
            if (cmd.contains("ss -ltnp")) {
                // ss 成功, 输出只有别的 pid (999) 的监听行 — 目标 pid (123) 无监听
                return new SshConnection.CommandResult(0,
                        "LISTEN 0 128 0.0.0.0:22 0.0.0.0:* users:((\"sshd\",pid=999,fd=3))\n",
                        "", 1L);
            }
            return new SshConnection.CommandResult(0, "", "", 1L);
        });

        ProcessCandidate.Meta meta = matcher.readProcMeta(conn, 123);

        // 无监听 = 空列表 (非 null) — fillIdentity 落库 "[]" 渲染「无监听端口」, 不是「未知」
        assertThat(meta.listeningPorts()).isNotNull().isEmpty();
    }

    @Test
    void readProcMeta_ssUnavailable_portsNull() {
        ProcessPatternMatcher matcher = newMatcher();
        SshConnection conn = mock(SshConnection.class);
        // ss 无输出 (命令缺失) → 采集失败, 端口留 null (未知, 不冒充无监听)
        when(conn.exec(anyString(), any(), anyLong()))
                .thenReturn(new SshConnection.CommandResult(0, "", "", 1L));

        ProcessCandidate.Meta meta = matcher.readProcMeta(conn, 123);

        assertThat(meta.listeningPorts()).isNull();
    }

    private static ProcessPatternMatcher newMatcher() {
        return new ProcessPatternMatcher(new io.github.alablan.stoneplus.config.StonePlusProperties(),
                mock(HostMapper.class), mock(HostAccountMapper.class), mock(HostCredentialService.class));
    }
}

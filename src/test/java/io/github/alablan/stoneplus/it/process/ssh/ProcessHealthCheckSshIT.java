package io.github.alablan.stoneplus.it.process.ssh;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.process.command.ProcessMatchCommandBuilder;
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.service.ProcessHealthCheckResult;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker;
import io.github.alablan.stoneplus.process.service.internal.ProcStartTime;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 进程纳管探活 IT (in-JVM sshd).
 * <p>
 * 验证 (SPEC §10.2):
 * <ul>
 *     <li>ALIVE + 身份一致 → 保持 ACTIVE (降级 user 比对, v1 confirm-bind 未写 start_time)</li>
 *     <li>ALIVE + start_time 漂移 → 视同死 → 特征匹配候选=1 → 自动重绑 (BIND_REBIND_DRIFT + restart_count++)</li>
 *     <li>PID 死 + 候选=0 → FAILED (PROCESS_DIED, 清 mainPid)</li>
 *     <li>PID 死 + 候选=N → UNTRACKED (PROCESS_DRIFT_MULTI, 追踪丢失, 清 mainPid)</li>
 *     <li>PID 死 + 候选=1 → REBIND</li>
 *     <li>非 ACTIVE → SKIPPED (不落库)</li>
 * </ul>
 * 探活命令序列 (同一连接):
 * <ol>
 *     <li>{@code kill -0 <pid>} → ALIVE / DEAD</li>
 *     <li>存活 → {@code stat -c %Y /proc/<pid>} + {@code ps -o user= -p <pid>} (身份比对)</li>
 *     <li>死 / 漂移 → 特征匹配命令 → 候选</li>
 * </ol>
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
class ProcessHealthCheckSshIT extends IntegrationTestBase {

    @Autowired
    private ProcessManagedMapper processManagedMapper;

    private static final List<String> TWO_PATTERNS = List.of("java", "-jar");

    private static final String ONE_CANDIDATE_PS =
            "23456\t1\troot\t/opt/myapp\tThu Mar 27 10:23:00 2025\t01:23\tjava -jar myapp.jar\n";
    private static final String TWO_CANDIDATES_PS =
            "23456\t1\troot\t/opt/myapp\tThu Mar 27 10:23:00 2025\t01:23\tjava -jar myapp.jar\n" +
            "23457\t23456\troot\t/opt/myapp\tThu Mar 27 10:23:00 2025\t01:23\tjava -Xmx2g -jar myapp.jar\n";

    // ============== ALIVE 路径 ==============

    @Test
    void healthCheck_aliveWithSameUser_keepsActive() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        makeActive(entity.getId(), 12345, "root", null);

        // kill -0 → ALIVE; 身份读取: stat + ps user (绑定 start_time=null → 降级 user 比对);
        // ALIVE 分支补读 /proc 权威 cwd + cmdline (供身份字段全量刷新) + ss 监听端口
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(killZeroCmd(12345), "ALIVE\n")
                .onOk(procStatCmd(12345), "S\n")            // 僵尸检查 (2026-09-04): 非 Z → 存活
                .onOk(statCmd(12345), "NOW=1753576000 ETIMES=1000\n")
                .onOk(psUserCmd(12345), "root\n")
                .onOk("readlink /proc/12345/cwd 2>/dev/null", "/opt/myapp\n")
                .onOk("cat /proc/12345/cmdline 2>/dev/null | tr '\\0' ' '", "java -jar myapp.jar\n")
                .onOk(ProcessMatchCommandBuilder.buildReadListeningPortsCommand(),
                        ssOutputFor(12345, "8080", "9090"))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());

        ProcessHealthCheckResult result = processManagedService.healthCheck(entity.getId());

        assertThat(result.status()).isEqualTo(ProcessHealthChecker.HealthStatus.ALIVE);
        assertThat(result.process().getBusinessState()).isEqualTo(ProcessBusinessState.ACTIVE);
        assertThat(result.process().getMainPid()).isEqualTo(12345);
        // 身份字段随探活刷新: 补写缺失 start_time (绑定 null) + 权威 cwd (修复历史脏值)
        assertThat(result.process().getProcessStartTime())
                .isEqualTo(Instant.ofEpochSecond(1_753_575_000L));
        assertThat(result.process().getProcessCwd()).isEqualTo("/opt/myapp");
        assertThat(result.process().getProcessUser()).isEqualTo("root");
        // 监听端口随 ALIVE 采集落库 (仅展示, 不参与身份判定)
        // 2026-09-01 改 PortBinding: 旧 [8080,9090] → [{"ip":"0.0.0.0","port":8080},{"ip":"0.0.0.0","port":9090}]
        assertThat(result.process().getListeningPortsJson())
                .isEqualTo("[{\"ip\":\"0.0.0.0\",\"port\":8080},{\"ip\":\"0.0.0.0\",\"port\":9090}]");
    }

    @Test
    void healthCheck_aliveWithStartTimeDrift_triggersRebind() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        // 绑定 start_time=1750000000, 但当前 /proc 读到 1753575000 → PID 被复用 / 进程重启 → 漂移
        makeActive(entity.getId(), 12345, "root", Instant.ofEpochSecond(1_750_000_000L));

        // kill -0 → ALIVE; stat 不一致; 特征匹配候选=1 → 自动重绑 (REBIND 读新 PID meta + ss 端口)
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(killZeroCmd(12345), "ALIVE\n")
                .onOk(procStatCmd(12345), "S\n")            // 僵尸检查: 非 Z → 存活 → 身份漂移分支
                .onOk(statCmd(12345), "NOW=1753576000 ETIMES=1000\n")
                .onOk(psUserCmd(12345), "root\n")
                .onOk(matchCmd(), ONE_CANDIDATE_PS + ProcessMatchCommandBuilder.DONE_MARKER + "\n")
                .onOk(ProcessMatchCommandBuilder.buildReadListeningPortsCommand(),
                        ssOutputFor(23456, "8080"))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());

        ProcessHealthCheckResult result = processManagedService.healthCheck(entity.getId());

        assertThat(result.status()).isEqualTo(ProcessHealthChecker.HealthStatus.REBIND);
        ProcessManaged updated = result.process();
        assertThat(updated.getBusinessState()).isEqualTo(ProcessBusinessState.ACTIVE);
        assertThat(updated.getMainPid()).isEqualTo(23456);
        assertThat(updated.getLastChangeCode()).isEqualTo(LastChangeCode.BIND_REBIND_DRIFT);
        assertThat(updated.getLastRestartCount()).isEqualTo(1);
        assertThat(updated.getLastRestartAt()).isNotNull();
        // 监听端口跟随新 PID 重采落库 (自动重绑场景: PID 变了端口必须重读)
        // 2026-09-01 改 PortBinding
        assertThat(updated.getListeningPortsJson()).isEqualTo("[{\"ip\":\"0.0.0.0\",\"port\":8080}]");
    }

    // ============== PID 死路径 ==============

    @Test
    void healthCheck_deadWithOneCandidate_autoRebind() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        makeActive(entity.getId(), 12345, "root", null);

        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(killZeroCmd(12345), "DEAD\n")
                .onOk(matchCmd(), ONE_CANDIDATE_PS + ProcessMatchCommandBuilder.DONE_MARKER + "\n")
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());

        ProcessHealthCheckResult result = processManagedService.healthCheck(entity.getId());

        assertThat(result.status()).isEqualTo(ProcessHealthChecker.HealthStatus.REBIND);
        assertThat(result.process().getMainPid()).isEqualTo(23456);
        assertThat(result.process().getBusinessState()).isEqualTo(ProcessBusinessState.ACTIVE);
        assertThat(result.process().getLastChangeCode()).isEqualTo(LastChangeCode.BIND_REBIND_DRIFT);
    }

    @Test
    void healthCheck_deadWithZeroCandidate_transitionsToFailed() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        makeActive(entity.getId(), 12345, "root", null);

        // 候选=0: stdout 只有 DONE_MARKER (ps|grep 管道无输出)
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(killZeroCmd(12345), "DEAD\n")
                .onOk(matchCmd(), ProcessMatchCommandBuilder.DONE_MARKER + "\n")
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());

        ProcessHealthCheckResult result = processManagedService.healthCheck(entity.getId());

        assertThat(result.status()).isEqualTo(ProcessHealthChecker.HealthStatus.FAILED);
        ProcessManaged updated = result.process();
        assertThat(updated.getBusinessState()).isEqualTo(ProcessBusinessState.FAILED);
        assertThat(updated.getLastChangeCode()).isEqualTo(LastChangeCode.PROCESS_DIED);
        assertThat(updated.getMainPid()).isNull();
        // 回归防护 (2026-08-28): main_pid 必须真正清空落库 — 曾因 NOT_NULL 字段策略导致
        // setMainPid(null) 不写 DB (FAILED + PROCESS_DIED 但 main_pid 残留旧值), 必须查 DB 验证
        assertThat(processManagedMapper.selectById(entity.getId()).getMainPid()).isNull();
    }

    @Test
    void healthCheck_deadWithMultipleCandidates_transitionsToUntracked() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        makeActive(entity.getId(), 12345, "root", null);

        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(killZeroCmd(12345), "DEAD\n")
                .onOk(matchCmd(), TWO_CANDIDATES_PS + ProcessMatchCommandBuilder.DONE_MARKER + "\n")
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());

        ProcessHealthCheckResult result = processManagedService.healthCheck(entity.getId());

        assertThat(result.status()).isEqualTo(ProcessHealthChecker.HealthStatus.DRIFT_MULTI);
        ProcessManaged updated = result.process();
        // 曾经 ACTIVE → 候选=N 漂移 = 追踪丢失 (UNTRACKED), 语义区别于 DRAFT 草稿
        assertThat(updated.getBusinessState()).isEqualTo(ProcessBusinessState.UNTRACKED);
        assertThat(updated.getLastChangeCode()).isEqualTo(LastChangeCode.PROCESS_DRIFT_MULTI);
        assertThat(updated.getMainPid()).isNull();
        // 回归防护: main_pid 必须真正清空落库 (NOT_NULL 策略坑)
        assertThat(processManagedMapper.selectById(entity.getId()).getMainPid()).isNull();
    }

    // ============== 僵尸进程 (2026-09-04 回归: 生产 stop 误判 STOP_TIMEOUT) ==============

    @Test
    void healthCheck_zombiePid_treatedAsDead_notRebound() {
        // 僵尸盲区回归: 父进程未 wait() 的僵尸 kill -0 仍返回 0 (信号可达), 修复前 probe
        // 误判 ALIVE → 停止任务误报 STOP_TIMEOUT / 探活永远"运行中".
        // 修复: stat 首字符 Z → 视同死 → 特征匹配; 僵尸自身行 "[java] <defunct>" 被候选剔除
        // (泛特征 "java" 不再把尸体当新进程 REBIND) → 候选=0 → FAILED (PROCESS_DIED)
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        makeActive(entity.getId(), 12345, "root", null);

        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(killZeroCmd(12345), "ALIVE\n")        // 僵尸信号可达 (修复前在此误判 ALIVE)
                .onOk(procStatCmd(12345), "Z\n")            // Z 态 → 视同死 → matchBranch
                .onOk(matchCmd(),
                        "12345\t31736\troot\t-\tThu Mar 27 16:11:56 2025\t959-06:16:34\t[java] <defunct>\n"
                                + ProcessMatchCommandBuilder.DONE_MARKER + "\n")
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());

        ProcessHealthCheckResult result = processManagedService.healthCheck(entity.getId());

        // 修复前: 候选=1 (尸体行命中 "java") → REBIND 误绑; 修复后: 剔除 → 候选=0 → FAILED
        assertThat(result.status()).isEqualTo(ProcessHealthChecker.HealthStatus.FAILED);
        ProcessManaged updated = result.process();
        assertThat(updated.getBusinessState()).isEqualTo(ProcessBusinessState.FAILED);
        assertThat(updated.getLastChangeCode()).isEqualTo(LastChangeCode.PROCESS_DIED);
        assertThat(updated.getMainPid()).isNull();
        assertThat(processManagedMapper.selectById(entity.getId()).getMainPid()).isNull();
    }

    // ============== SKIPPED 路径 ==============

    @Test
    void healthCheck_nonActiveState_skippedWithoutChange() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);  // DRAFT

        ProcessHealthCheckResult result = processManagedService.healthCheck(entity.getId());

        assertThat(result.status()).isEqualTo(ProcessHealthChecker.HealthStatus.SKIPPED);
        // 不落库: 状态保持 DRAFT, 无 SSH 调用 (sshd 无 stub 也不报错 — 防御优先)
        assertThat(result.process().getBusinessState()).isEqualTo(ProcessBusinessState.DRAFT);
    }

    // ============== helper ==============

    private void makeActive(String id, int pid, String user, Instant startTime) {
        ProcessManaged raw = processManagedService.getById(id);
        raw.setBusinessState(ProcessBusinessState.ACTIVE);
        raw.setMainPid(pid);
        raw.setProcessUser(user);
        raw.setProcessStartTime(startTime);
        processManagedMapper.updateById(raw);
    }

    private ProcessManaged createDraft(Host host, HostAccount account) {
        ProcessManaged entity = new ProcessManaged();
        entity.setHostId(host.getId());
        entity.setAccountId(account.getId());
        entity.setName("myapp");
        entity.setEntryMode(ProcessEntryMode.RUNNING);
        entity.setDeployPath("/opt/myapp");
        entity.setMatchPatternsJson(io.github.alablan.stoneplus.common.util.JsonUtils.toJson(TWO_PATTERNS));
        return processManagedService.create(entity);
    }

    private static String killZeroCmd(int pid) {
        return "kill -0 " + pid + " 2>/dev/null && echo ALIVE || echo DEAD";
    }

    private static String statCmd(int pid) {
        return ProcStartTime.buildCommand(pid);
    }

    private static String psUserCmd(int pid) {
        return "ps -o user= -p " + pid + " 2>/dev/null";
    }

    /** 僵尸检查命令 (2026-09-04): procps stat 首字符 Z = 僵尸 */
    private static String procStatCmd(int pid) {
        return "ps -o stat= -p " + pid + " 2>/dev/null";
    }

    private static String matchCmd() {
        return ProcessMatchCommandBuilder.buildMatchCommand(TWO_PATTERNS);
    }

    /** 构造 ss -ltnp 的 stub 输出: 指定 pid 的多个监听端口 (每端口一行) */
    private static String ssOutputFor(int pid, String... ports) {
        StringBuilder sb = new StringBuilder(
                "State    Recv-Q Send-Q  Local Address:Port  Peer Address:Port  Process\n");
        for (String port : ports) {
            sb.append("LISTEN   0      128     0.0.0.0:").append(port)
                    .append("          0.0.0.0:*          users:((\"java\",pid=")
                    .append(pid).append(",fd=3))\n");
        }
        return sb.toString();
    }
}

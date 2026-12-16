package io.github.alablan.stoneplus.ssh;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.ssh.core.OperationContext;
import io.github.alablan.stoneplus.ssh.core.OperationSummary;
import io.github.alablan.stoneplus.host.ops.collecthostinfo.CollectHostInfoConfig;
import io.github.alablan.stoneplus.host.ops.collecthostinfo.CollectHostInfoOperation;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * CollectHostInfo Operation 端到端 IT (in-JVM sshd, 走完整 Pipeline).
 * <p>
 * 验证:
 * <ul>
 *   <li>13 条命令输出正确解析 → host.entity 字段填充</li>
 *   <li>全部 Tier 1 成功 + 全部 Tier 2 缺失 → status=VERIFIED + last_collect_error 含 "(tier2 字段缺失, 不影响 VERIFIED 判定)"</li>
 *   <li>解析 ubuntu 22.04 模板: osDistribution=ubuntu, osVersion=22.04, kernelVersion=5.15.0, arch=x86_64</li>
 * </ul>
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
class CollectHostInfoInJvmIT extends IntegrationTestBase {

    @Autowired
    private CollectHostInfoOperation collectHostInfoOp;

    private static final String OS_RELEASE =
            "PRETTY_NAME=\"Ubuntu 22.04.3 LTS\"\n" +
            "NAME=\"Ubuntu\"\n" +
            "VERSION_ID=\"22.04\"\n" +
            "VERSION=\"22.04.3 LTS (Jammy Jellyfish)\"\n" +
            "VERSION_CODENAME=jammy\n" +
            "ID=ubuntu\n" +
            "ID_LIKE=debian\n";

    private static final String LSCPU =
            "Architecture:                    x86_64\n" +
            "CPU(s):                          4\n" +
            "Thread(s) per core:              1\n" +
            "Core(s) per socket:              4\n" +
            "Socket(s):                       1\n" +
            "Model name:                      Intel(R) Xeon(R) CPU @ 2.60GHz\n" +
            "CPU MHz:                         2600.000\n";

    private static final String FREE_M =
            "              total        used        free      shared  buff/cache   available\n" +
            "Mem:           7913        1234        4567         123        2112        6321\n" +
            "Swap:          2047           0        2047\n";

    private static final String LSBLK =
            "1073741824\n" +
            "5368709120\n" +
            "21474836480\n";

    private static final String SYSTEMD_DETECT_VIRT = "kvm\n";

    /** Apple 芯片 (aarch64) 容器实测输出: 无 Model name / Core(s) per socket, Socket(s) 为横杠. */
    private static final String LSCPU_APPLE_ARM =
            "Architecture:                            aarch64\n" +
            "CPU op-mode(s):                          64-bit\n" +
            "Byte Order:                              Little Endian\n" +
            "CPU(s):                                  8\n" +
            "On-line CPU(s) list:                     0-7\n" +
            "Vendor ID:                               Apple\n" +
            "Model:                                   0\n" +
            "Thread(s) per core:                      1\n" +
            "Core(s) per cluster:                     8\n" +
            "Socket(s):                               -\n" +
            "Cluster(s):                              1\n";

    /** x86 超线程: Model name 存在, socket 拓扑齐全, 2 线程/核. */
    private static final String LSCPU_X86_HT =
            "Architecture:                    x86_64\n" +
            "CPU(s):                          8\n" +
            "Thread(s) per core:              2\n" +
            "Core(s) per socket:              4\n" +
            "Socket(s):                       1\n" +
            "Model name:                      Intel(R) Xeon(R) Gold 6248 CPU @ 2.50GHz\n";

    /** 无 socket/cluster 拓扑 (QEMU 精简): 物理核靠 CPU(s)/Thread(s) per core 兜底. */
    private static final String LSCPU_NO_TOPO =
            "Architecture:                    x86_64\n" +
            "CPU(s):                          4\n" +
            "Thread(s) per core:              2\n" +
            "Model name:                      QEMU Virtual CPU version 2.5+\n";

    @BeforeAll
    static void setupCanned() {
        setupAllSuccessCanned();
    }

    @BeforeEach
    void resetCanned() {
        setupAllSuccessCanned();
    }

    private static void setupAllSuccessCanned() {
        CannedCommands.Builder b = CannedCommands.builder()
                .on("cat /etc/os-release", CannedCommands.Output.ok(OS_RELEASE))
                .on("uname -r", CannedCommands.Output.ok("5.15.0-91-generic\n"))
                .on("uname -m", CannedCommands.Output.ok("x86_64\n"))
                .on("hostname 2>/dev/null || cat /proc/sys/kernel/hostname", CannedCommands.Output.ok("test-host-01\n"))
                .on("LC_ALL=C lscpu", CannedCommands.Output.ok(LSCPU))
                .on("LC_ALL=C free -m", CannedCommands.Output.ok(FREE_M))
                .on("lsblk -dbn -o SIZE", CannedCommands.Output.ok(LSBLK))
                .on("systemd-detect-virt", CannedCommands.Output.ok(SYSTEMD_DETECT_VIRT))
                // Tier 2: 身份识别 3 条 (sysfs 厂商/机型 + /etc/machine-id 序列号)
                .on("cat /sys/devices/virtual/dmi/id/sys_vendor 2>/dev/null || cat /sys/class/dmi/id/sys_vendor 2>/dev/null", CannedCommands.Output.ok("Dell Inc.\n"))
                .on("cat /sys/devices/virtual/dmi/id/product_name 2>/dev/null || cat /sys/class/dmi/id/product_name 2>/dev/null", CannedCommands.Output.ok("PowerEdge R740\n"))
                .on("cat /etc/machine-id", CannedCommands.Output.ok("6c2a4e9c8d3a4b5c6d7e8f9a0b1c2d3e\n"))
                .defaultOutput(CannedCommands.Output.commandNotFound());
        EmbeddedSshdExtension.commands(b.build());
    }

    @Test
    @DisplayName("全部 13 命令成功 -> host.status=VERIFIED, 10 项 Tier 1 字段填充")
    void allCommandsSuccess() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount acc = createAccount("127.0.0.1", "u_full_ok", AccountType.ROOT);

        OperationSummary summary = runCollect(List.of(host.getId()));

        assertThat(summary.successCount()).isEqualTo(1);
        assertThat(summary.failedCount()).isEqualTo(0);

        // 刷新 DB 状态
        Host after = hostMapper.selectById(host.getId());
        assertThat(after.getStatus()).isEqualTo(HostStatus.VERIFIED);
        // Tier 1 字段
        assertThat(after.getHostname()).isEqualTo("test-host-01");
        assertThat(after.getOsDistribution()).isEqualTo("ubuntu");
        assertThat(after.getOsVersion()).isEqualTo("22.04");
        assertThat(after.getKernelVersion()).isEqualTo("5.15.0-91-generic");
        assertThat(after.getArch()).isEqualTo("x86_64");
        assertThat(after.getCpuModel()).isEqualTo("Intel(R) Xeon(R) CPU @ 2.60GHz");
        assertThat(after.getCpuLogicalCores()).isEqualTo(4);
        assertThat(after.getCpuPhysicalCores()).isEqualTo(4);  // 4 cores/socket * 1 socket
        assertThat(after.getMemoryTotalMb()).isEqualTo(7913L);
        // lsblk: 1+5+20 GB = 26 GB
        assertThat(after.getDiskTotalGb()).isEqualTo(26L);
        assertThat(after.getHypervisorType()).isEqualTo("kvm");
        // 采集时间记录
        assertThat(after.getLastCollectedAt()).isNotNull();
        // 使用的账号回填 host.last_collected_by_account_id (回归: Task 回填了 accountId)
        assertThat(after.getLastCollectedByAccountId()).isEqualTo(acc.getId());
        // 全部成功 -> last_collect_error null
        assertThat(after.getLastCollectError()).isNull();

        // targetId 应回填实际使用账号 (回归: Task 曾忘传 targetId, 导致
        // host_collect_item.used_account_id 在 Worker 链路写库时永远为 null)
        TaskOutcome outcome = summary.successOutcomes().get(0);
        assertThat(outcome.result().targetId()).isEqualTo(acc.getId());
    }

    @Test
    @DisplayName("Tier 2 身份识别字段缺失 -> 仍 VERIFIED, last_collect_error 含 tier2 提示")
    void dmiSysfsMissingStillVerified() {
        // Tier 2 走默认 (command-not-found) - sysfs + /etc/machine-id 都不可用
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("cat /etc/os-release", CannedCommands.Output.ok(OS_RELEASE))
                .on("uname -r", CannedCommands.Output.ok("5.15.0-91-generic\n"))
                .on("uname -m", CannedCommands.Output.ok("x86_64\n"))
                .on("hostname 2>/dev/null || cat /proc/sys/kernel/hostname", CannedCommands.Output.ok("test-host-01\n"))
                .on("LC_ALL=C lscpu", CannedCommands.Output.ok(LSCPU))
                .on("LC_ALL=C free -m", CannedCommands.Output.ok(FREE_M))
                .on("lsblk -dbn -o SIZE", CannedCommands.Output.ok(LSBLK))
                .on("systemd-detect-virt", CannedCommands.Output.ok(SYSTEMD_DETECT_VIRT))
                .build());

        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        createAccount("127.0.0.1", "u_no_dmi", AccountType.ROOT);

        OperationSummary summary = runCollect(List.of(host.getId()));

        // Tier 1 全部成功 + isInfoComplete=true → TaskResult.success
        // (Tier 2 错误只写到 lastCollectError, 不影响 success/fail 判定)
        assertThat(summary.successCount()).isEqualTo(1);
        assertThat(summary.failedCount()).isEqualTo(0);

        // 但 host.status 仍 = VERIFIED (tier 2 不阻断)
        Host after = hostMapper.selectById(host.getId());
        assertThat(after.getStatus()).isEqualTo(HostStatus.VERIFIED);
        // Tier 2 三个字段 (manufacturer/productName/serialNumber) 仍 null
        assertThat(after.getManufacturer()).isNull();
        assertThat(after.getProductName()).isNull();
        assertThat(after.getSerialNumber()).isNull();
        // lastCollectError 含 tier2 提示
        assertThat(after.getLastCollectError())
                .contains("tier2 字段缺失, 不影响 VERIFIED 判定");
    }

    @Test
    @DisplayName("Tier 1 命令失败 (lscpu exit 1) -> host.status=FAILED")
    void tier1Failure() {
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("cat /etc/os-release", CannedCommands.Output.ok(OS_RELEASE))
                .on("uname -r", CannedCommands.Output.ok("5.15.0-91-generic\n"))
                .on("uname -m", CannedCommands.Output.ok("x86_64\n"))
                .on("hostname 2>/dev/null || cat /proc/sys/kernel/hostname", CannedCommands.Output.ok("test-host-01\n"))
                .on("LC_ALL=C lscpu", CannedCommands.Output.fail("command failed", 1))  // Tier 1 失败
                .on("LC_ALL=C free -m", CannedCommands.Output.ok(FREE_M))
                .on("lsblk -dbn -o SIZE", CannedCommands.Output.ok(LSBLK))
                .on("systemd-detect-virt", CannedCommands.Output.ok(SYSTEMD_DETECT_VIRT))
                .build());

        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        createAccount("127.0.0.1", "u_tier1_fail", AccountType.ROOT);

        OperationSummary summary = runCollect(List.of(host.getId()));

        // Tier 1 失败 -> VERIFIED 判定为 false
        Host after = hostMapper.selectById(host.getId());
        assertThat(after.getStatus()).isEqualTo(HostStatus.FAILED);
        // 缺 cpuModel / cpuLogicalCores / cpuPhysicalCores
        assertThat(after.getCpuModel()).isNull();
        assertThat(after.getCpuLogicalCores()).isNull();
        // lastCollectError 含 lscpu 失败摘要
        assertThat(after.getLastCollectError())
                .contains("lscpu");
    }

    @Test
    @DisplayName("物理机: systemd-detect-virt exit 1 + stdout none -> hypervisorType=none, 仍 VERIFIED")
    void physicalMachineDetectVirtExit1StillVerified() {
        // systemd-detect-virt 约定: 物理机 (未检测到虚拟化) 返回 exit 1 + stdout "none" + 空 stderr,
        // 这是正常结果而非失败. 回归: 生产纳管浪潮 CS5250H 物理机曾误判采集失败 (virt=exit=1 stderr=).
        // 模拟用户那台真实物理机: Tier 1 全成功 + Tier 2 DMI 也有值, 仅 virt 为 exit 1.
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("cat /etc/os-release", CannedCommands.Output.ok(OS_RELEASE))
                .on("uname -r", CannedCommands.Output.ok("5.15.0-91-generic\n"))
                .on("uname -m", CannedCommands.Output.ok("x86_64\n"))
                .on("hostname 2>/dev/null || cat /proc/sys/kernel/hostname", CannedCommands.Output.ok("test-host-01\n"))
                .on("LC_ALL=C lscpu", CannedCommands.Output.ok(LSCPU))
                .on("LC_ALL=C free -m", CannedCommands.Output.ok(FREE_M))
                .on("lsblk -dbn -o SIZE", CannedCommands.Output.ok(LSBLK))
                .on("systemd-detect-virt", new CannedCommands.Output("none\n", "", 1))  // 物理机: exit 1
                .on("cat /sys/devices/virtual/dmi/id/sys_vendor 2>/dev/null || cat /sys/class/dmi/id/sys_vendor 2>/dev/null", CannedCommands.Output.ok("Inspur\n"))
                .on("cat /sys/devices/virtual/dmi/id/product_name 2>/dev/null || cat /sys/class/dmi/id/product_name 2>/dev/null", CannedCommands.Output.ok("CS5250H\n"))
                .on("cat /etc/machine-id", CannedCommands.Output.ok("4f88cd529e574d08aa10bba7bc1c6c1d\n"))
                .build());

        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        createAccount("127.0.0.1", "u_physical", AccountType.ROOT);

        OperationSummary summary = runCollect(List.of(host.getId()));

        // 物理机不是失败: virt 归一为 "none", Tier 1 全成功 -> success + VERIFIED
        assertThat(summary.successCount()).isEqualTo(1);
        assertThat(summary.failedCount()).isEqualTo(0);

        Host after = hostMapper.selectById(host.getId());
        assertThat(after.getStatus()).isEqualTo(HostStatus.VERIFIED);
        assertThat(after.getHypervisorType()).isEqualTo("none");
        // Tier 2 也有值 -> last_collect_error null; 且无论如何不得把 virt 记为失败
        assertThat(after.getLastCollectError()).isNull();
    }

    // ============== 多架构 lscpu 解析 (P-collect ARM 兼容) ==============

    @Test
    @DisplayName("Apple ARM 容器 lscpu (无 Model name / socket) -> cpuModel=Apple, physical=8 (cluster fallback)")
    void appleArmContainerParses() {
        EmbeddedSshdExtension.commands(cannedWithLscpu(LSCPU_APPLE_ARM));
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        createAccount("127.0.0.1", "u_apple", AccountType.ROOT);

        OperationSummary summary = runCollect(List.of(host.getId()));
        assertThat(summary.successCount()).isEqualTo(1);

        Host after = hostMapper.selectById(host.getId());
        assertThat(after.getStatus()).isEqualTo(HostStatus.VERIFIED);
        // Model name 缺失 -> 退到 Vendor ID
        assertThat(after.getCpuModel()).isEqualTo("Apple");
        assertThat(after.getCpuLogicalCores()).isEqualTo(8);
        // socket 无效 (横杠) -> cluster fallback: 8 core/cluster * 1 cluster
        assertThat(after.getCpuPhysicalCores()).isEqualTo(8);
    }

    @Test
    @DisplayName("x86 超线程 lscpu -> logical=8, physical=4 (socket 拓扑优先)")
    void x86HyperThreadedParses() {
        EmbeddedSshdExtension.commands(cannedWithLscpu(LSCPU_X86_HT));
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        createAccount("127.0.0.1", "u_x86ht", AccountType.ROOT);

        OperationSummary summary = runCollect(List.of(host.getId()));
        assertThat(summary.successCount()).isEqualTo(1);

        Host after = hostMapper.selectById(host.getId());
        assertThat(after.getStatus()).isEqualTo(HostStatus.VERIFIED);
        assertThat(after.getCpuModel()).isEqualTo("Intel(R) Xeon(R) Gold 6248 CPU @ 2.50GHz");
        assertThat(after.getCpuLogicalCores()).isEqualTo(8);
        assertThat(after.getCpuPhysicalCores()).isEqualTo(4);  // 4 core/socket * 1 socket
    }

    @Test
    @DisplayName("无拓扑字段 lscpu -> physical 用 CPU(s)/Thread(s) per core 兜底")
    void noTopologyFallbackParses() {
        EmbeddedSshdExtension.commands(cannedWithLscpu(LSCPU_NO_TOPO));
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        createAccount("127.0.0.1", "u_notopo", AccountType.ROOT);

        OperationSummary summary = runCollect(List.of(host.getId()));
        assertThat(summary.successCount()).isEqualTo(1);

        Host after = hostMapper.selectById(host.getId());
        assertThat(after.getStatus()).isEqualTo(HostStatus.VERIFIED);
        assertThat(after.getCpuModel()).isEqualTo("QEMU Virtual CPU version 2.5+");
        assertThat(after.getCpuLogicalCores()).isEqualTo(4);
        assertThat(after.getCpuPhysicalCores()).isEqualTo(2);  // 4 / 2 threads-per-core
    }

    // ============== 辅助 ==============

    /** 构造 13 命令全成功的 canned, lscpu 用传入值 (测不同架构解析). */
    private static CannedCommands cannedWithLscpu(String lscpuOutput) {
        return CannedCommands.builder()
                .on("cat /etc/os-release", CannedCommands.Output.ok(OS_RELEASE))
                .on("uname -r", CannedCommands.Output.ok("5.15.0-91-generic\n"))
                .on("uname -m", CannedCommands.Output.ok("x86_64\n"))
                .on("hostname 2>/dev/null || cat /proc/sys/kernel/hostname", CannedCommands.Output.ok("test-host-01\n"))
                .on("LC_ALL=C lscpu", CannedCommands.Output.ok(lscpuOutput))
                .on("LC_ALL=C free -m", CannedCommands.Output.ok(FREE_M))
                .on("lsblk -dbn -o SIZE", CannedCommands.Output.ok(LSBLK))
                .on("systemd-detect-virt", CannedCommands.Output.ok(SYSTEMD_DETECT_VIRT))
                .on("cat /sys/devices/virtual/dmi/id/sys_vendor 2>/dev/null || cat /sys/class/dmi/id/sys_vendor 2>/dev/null", CannedCommands.Output.ok("Dell Inc.\n"))
                .on("cat /sys/devices/virtual/dmi/id/product_name 2>/dev/null || cat /sys/class/dmi/id/product_name 2>/dev/null", CannedCommands.Output.ok("PowerEdge R740\n"))
                .on("cat /etc/machine-id", CannedCommands.Output.ok("6c2a4e9c8d3a4b5c6d7e8f9a0b1c2d3e\n"))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build();
    }

    private OperationSummary runCollect(List<String> hostIds) {
        CollectHostInfoConfig config = new CollectHostInfoConfig();
        config.setHostIds(hostIds);
        return sshdPipeline.execute(collectHostInfoOp, config, OperationContext.system());
    }
}

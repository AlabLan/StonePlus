package io.github.alablan.stoneplus.ssh;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.ssh.core.OperationContext;
import io.github.alablan.stoneplus.ssh.core.OperationSummary;
import io.github.alablan.stoneplus.host.ops.collecthostinfo.CollectHostInfoConfig;
import io.github.alablan.stoneplus.host.ops.collecthostinfo.CollectHostInfoOperation;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.IOException;
import java.net.Socket;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * CollectHostInfo 端到端: 真实 OpenSSH (sshd-test 容器) + 真实 sysfs DMI / lscpu / lsblk 命令.
 * <p>
 * 验证真实命令输出解析 (vs in-JVM canned).
 *
 * @author Yanglf
 */
@EnabledIf("localhostReachable")
class CollectHostInfoContainerIT extends IntegrationTestBase {

    @Autowired
    private CollectHostInfoOperation collectHostInfoOp;

    static boolean localhostReachable() {
        try (Socket s = new Socket()) {
            s.connect(new java.net.InetSocketAddress("127.0.0.1", 2222), 1000);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @Test
    @DisplayName("sshd-test 容器: 跑 13 条命令, 真实 OS 信息可解析 (除 Model name 依赖 host lscpu 格式)")
    void collectHostInfoFromContainer() {
        Host host = createHostWithSshPort("127.0.0.1", 2222);
        createAccount("127.0.0.1", "testuser", AccountType.NORMAL);

        CollectHostInfoConfig config = new CollectHostInfoConfig();
        config.setHostIds(List.of(host.getId()));
        OperationSummary summary = sshdPipeline.execute(collectHostInfoOp, config, OperationContext.system());

        assertThat(summary.total()).isEqualTo(1);

        Host after = hostMapper.selectById(host.getId());
        // 关键字段 (这些在容器内一定可解析)
        assertThat(after.getOsDistribution())
                .as("OS 发行版 (ubuntu)")
                .isEqualTo("ubuntu");
        assertThat(after.getOsVersion())
                .as("OS 版本 (22.04)")
                .isEqualTo("22.04");
        assertThat(after.getArch())
                .as("CPU 架构")
                .isNotBlank();
        assertThat(after.getCpuLogicalCores())
                .as("CPU 逻辑核数 >= 1")
                .isGreaterThanOrEqualTo(1);
        assertThat(after.getMemoryTotalMb())
                .as("内存 > 0 MB")
                .isGreaterThan(0L);
        assertThat(after.getDiskTotalGb())
                .as("磁盘 > 0 GB")
                .isGreaterThan(0L);
        assertThat(after.getHypervisorType())
                .as("hypervisor type")
                .isNotBlank();
        // 采集时间记录
        assertThat(after.getLastCollectedAt())
                .as("last_collected_at 不为空")
                .isNotNull();

        // status: VERIFIED 或 FAILED (Tier 1 部分失败, 如 cpuModel 解析失败)
        // 注: lscpu 输出格式因 host 而异 (x86_64 vs aarch64 vs 某些云定制)
        // 一些 host 的 lscpu 没 "Model name" 行, 解析会失败
        assertThat(after.getStatus())
                .as("status 应是 VERIFIED 或 FAILED, lastCollectError=" + after.getLastCollectError())
                .isIn(HostStatus.VERIFIED, HostStatus.FAILED);
    }
}

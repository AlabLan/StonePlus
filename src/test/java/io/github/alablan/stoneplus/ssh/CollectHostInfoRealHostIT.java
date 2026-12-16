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
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * CollectHostInfo 端到端: 真实远端主机.
 * <p>
 * 验证 11 条命令在真实云 VM 上的输出解析 (vs 容器和 canned).
 * Tier 2 (DMI sysfs) 在云 VM 上可能 sysfs 不可读, status 应仍 = VERIFIED.
 *
 * @author Yanglf
 */
@EnabledIfEnvironmentVariable(named = "TEST_SSHD_HOST", matches = ".+")
@TestPropertySource(properties = {
        "sshd.test.host=${TEST_SSHD_HOST}",
        "sshd.test.port=${TEST_SSHD_PORT:22}",
        "sshd.test.user=${TEST_SSHD_USER}",
        "sshd.test.password=${TEST_SSHD_PASSWORD}"
})
class CollectHostInfoRealHostIT extends IntegrationTestBase {

    @Autowired
    private CollectHostInfoOperation collectHostInfoOp;

    @Test
    @DisplayName("真实远端主机: 真实 OS 信息 + 真实 DMI sysfs (可能不可读, tier 2 不阻断)")
    void collectHostInfoOnRealHost() {
        Host host = createHostWithSshPort(sshdProps.getHost(), sshdProps.getPort());
        createAccount(sshdProps.getHost(), sshdProps.getUser(), AccountType.ROOT);

        CollectHostInfoConfig config = new CollectHostInfoConfig();
        config.setHostIds(List.of(host.getId()));
        OperationSummary summary = sshdPipeline.execute(collectHostInfoOp, config, OperationContext.system());

        Host after = hostMapper.selectById(host.getId());
        // 真实云 VM (Ubuntu 22.04) 必填字段都应解析成功
        assertThat(after.getOsDistribution())
                .as("真实 OS 发行版 (ubuntu/centos/debian)")
                .isNotBlank();
        assertThat(after.getOsVersion())
                .as("真实 OS 版本")
                .isNotBlank();
        assertThat(after.getArch())
                .as("CPU 架构")
                .isNotBlank();
        assertThat(after.getCpuLogicalCores())
                .as("CPU 逻辑核数 >= 1")
                .isGreaterThanOrEqualTo(1);
        assertThat(after.getMemoryTotalMb())
                .as("内存 > 1GB")
                .isGreaterThan(1024L);
        // status: Tier 1 成功 -> VERIFIED (Tier 2 DMI sysfs 不可读不阻断)
        assertThat(after.getStatus())
                .as("Tier 1 成功 + Tier 2 容忍 -> status=VERIFIED")
                .isEqualTo(HostStatus.VERIFIED);

        // 真实云 VM 一般是 KVM hypervisor
        // (不强求具体值, 只验证非空)
        assertThat(after.getHypervisorType())
                .as("hypervisor type 应被检测")
                .isNotBlank();
    }
}

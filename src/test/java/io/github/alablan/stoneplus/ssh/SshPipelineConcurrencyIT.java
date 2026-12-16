package io.github.alablan.stoneplus.ssh;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.OperationContext;
import io.github.alablan.stoneplus.ssh.core.OperationSummary;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshConfig;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshOperation;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SshTaskPipeline 并发 + Semaphore 反压 IT.
 * <p>
 * 验证:
 * <ul>
 *   <li>200 target 并发执行, 全部成功 (in-JVM sshd 共享同一端口)</li>
 *   <li>Pipeline Semaphore permit 全部归还 (无泄漏, 连续 3 轮不阻塞)</li>
 *   <li>总耗时合理 (< 30s, 避免 CI 波动)</li>
 * </ul>
 * <p>
 * 设计: 全部 host 用 127.0.0.1 (sshd 实际绑定), 靠 username u0..u199 区分
 * (受 DB 唯一键 (ip, username) 约束). 共享同一端口, 复用同一 in-JVM sshd.
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
class SshPipelineConcurrencyIT extends IntegrationTestBase {

    @Autowired
    private CheckSshOperation checkSshOp;

    private static final int TARGET_COUNT = 200;

    @BeforeAll
    static void setupCanned() {
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.ok("OK\n"))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());
    }

    @Test
    @DisplayName("200 target 并发: 全部 SUCCESS")
    void twoHundredConcurrentSuccess() {
        // 准备 200 个 host + account, 全部指向同一 in-JVM sshd
        List<HostAccount> accounts = createAccountsBatch(TARGET_COUNT, "u_first_");

        CheckSshConfig config = new CheckSshConfig();
        config.setIdentities(buildIdentities(accounts));

        long start = System.currentTimeMillis();
        OperationSummary summary = sshdPipeline.execute(checkSshOp, config, OperationContext.system());
        long elapsed = System.currentTimeMillis() - start;

        // 断言: 全部成功
        assertThat(summary.total()).isEqualTo(TARGET_COUNT);
        assertThat(summary.successCount()).isEqualTo(TARGET_COUNT);
        assertThat(summary.failedCount()).isEqualTo(0);

        // 耗时合理 (in-JVM sshd 几乎零延迟)
        assertThat(elapsed)
                .as("200 个 target 并发执行总耗时")
                .isLessThan(30_000L);
    }

    @Test
    @DisplayName("Semaphore permit 全部归还 (无泄漏): 连续 3 轮 200 target 都不阻塞")
    void semaphoreNoLeak() {
        for (int round = 0; round < 3; round++) {
            // 每轮用不同 username 前缀, 避免与上一轮冲突
            List<HostAccount> accounts = createAccountsBatch(TARGET_COUNT,
                    "u_round" + round + "_");

            CheckSshConfig config = new CheckSshConfig();
            config.setIdentities(buildIdentities(accounts));

            OperationSummary summary = sshdPipeline.execute(checkSshOp, config,
                    OperationContext.system());

            // 每轮必须全部成功
            assertThat(summary.successCount())
                    .as("Round %d", round)
                    .isEqualTo(TARGET_COUNT);
        }
    }

    // ============== 辅助 ==============

    private List<HostAccount> createAccountsBatch(int count, String usernamePrefix) {
        // 一行 host 给所有账号用 (127.0.0.1), 但 username 各异
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        List<HostAccount> accounts = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            HostAccount acc = createAccount("127.0.0.1", usernamePrefix + i, AccountType.ROOT);
            accounts.add(acc);
        }
        return accounts;
    }

    private List<HostIdentity> buildIdentities(List<HostAccount> accounts) {
        return accounts.stream()
                .map(acc -> new HostIdentity(acc.getIp(), acc.getUsername(),
                        EmbeddedSshdExtension.port()))
                .toList();
    }
}

package io.github.alablan.stoneplus.ssh;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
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

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * FailureCategory 在真实 SSH 调用下的分类矩阵 IT.
 * <p>
 * 5 种失败路径 → 期望 category. in-JVM sshd 接受任意 username (只验密码),
 * 所以"不存在用户名"和"错密码"合并为同一类 (走 SSH 后 AUTH_FAIL).
 * <p>
 * <strong>DNS 解析失败场景 (UNKNOWN_HOST) 不在本 IT 覆盖</strong>: 依赖本机 DNS resolver
 * 行为 (NXDOMAIN 速度 / TCP 重试策略), 不同环境结果不一致 (dev 机 3s 内 SocketTimeout
 * → CONNECT_TIMEOUT, 内网 DNS 立即 NXDOMAIN → NETWORK_ERROR). 对应契约靠
 * {@link io.github.alablan.stoneplus.unit.FailureCategoryTest} 单测保证
 * (cause-chain + "Unknown host" 关键词匹配).
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
class CheckSshFailureCategoryIT extends IntegrationTestBase {

    @Autowired
    private CheckSshOperation checkSshOp;

    @BeforeAll
    static void setupCanned() {
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.ok("OK\n"))
                .on("sleep 10", CannedCommands.Output.ok())  // 永不返回
                .on("exit 1", CannedCommands.Output.fail("", 1))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());
    }

    @Test
    @DisplayName("场景1: 正确凭据 -> SUCCESS, category=null")
    void scenarioCorrectCredentials() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount acc = createAccount("127.0.0.1", "u_ok", AccountType.ROOT);

        OperationSummary summary = runCheckSsh(List.of(toIdentity(acc)));

        assertThat(summary.successCount()).isEqualTo(1);
        assertThat(summary.failedCount()).isEqualTo(0);
    }

    @Test
    @DisplayName("场景2: 错误密码 -> AUTH_FAIL")
    void scenarioWrongPassword() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount acc = createAccountWithPlainPassword("127.0.0.1", "u_wrong_pw",
                AccountType.ROOT, "WRONG");

        OperationSummary summary = runCheckSsh(List.of(toIdentity(acc)));

        assertThat(summary.failedCount()).isEqualTo(1);
        assertThat(summary.getTaskResults().get(0).result().category())
                .contains(FailureCategory.AUTH_FAIL);
    }

    @Test
    @DisplayName("场景4: 连接 refused (port=1 不监听) -> NETWORK_ERROR")
    void scenarioConnectionRefused() {
        // 用未绑定的端口 (1) 触发 ConnectException
        Host host = createHostWithSshPort("127.0.0.1", 1);
        HostAccount acc = createAccount("127.0.0.1", "u_refused", AccountType.ROOT);

        OperationSummary summary = runCheckSsh(List.of(toIdentity(acc)));

        assertThat(summary.failedCount()).isEqualTo(1);
        // JSch 抛 JSchException "Connection refused" → FailureCategory.classify → NETWORK_ERROR
        assertThat(summary.getTaskResults().get(0).result().category())
                .contains(FailureCategory.NETWORK_ERROR);
    }

    @Test
    @DisplayName("场景6: 黑洞 IP (192.0.2.1, RFC 5737 TEST-NET-1) -> CONNECT_TIMEOUT")
    void scenarioBlackholeTimeout() {
        // 192.0.2.0/24 是 RFC 5737 保留网段, 永远不路由, 是测试 connect timeout 的标准黑洞
        Host host = createHostWithSshPort("192.0.2.1", 22);
        HostAccount acc = createAccount("192.0.2.1", "u_blackhole", AccountType.ROOT);

        // 短 timeout 让测试快: 黑洞 IP 走 JSch 读 timeout 10s, 加 OperationContext 上限兜底
        OperationSummary summary = runCheckSshWithTimeout(List.of(toIdentity(acc)),
                Duration.ofSeconds(3));

        assertThat(summary.failedCount()).isEqualTo(1);
        // SocketTimeoutException → FailureCategory.classify → CONNECT_TIMEOUT
        assertThat(summary.getTaskResults().get(0).result().category())
                .contains(FailureCategory.CONNECT_TIMEOUT);
    }

    @Test
    @DisplayName("场景5: command exit=1 (命令本身失败) -> TaskResult.failed 但 category=UNKNOWN (CheckSsh 不分类)")
    void scenarioCommandExitOne() {
        // 准备一个 echo 之后直接 exit 1 的命令. 但 CheckSshOperation 固定跑 'echo OK',
        // 我们改 canned 让 echo OK 返回 exit=1
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.fail("simulated failure", 1))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());

        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount acc = createAccount("127.0.0.1", "u_exit_one", AccountType.ROOT);

        OperationSummary summary = runCheckSsh(List.of(toIdentity(acc)));

        assertThat(summary.failedCount()).isEqualTo(1);
        // 命令 exit=1 但 CheckSshTask.doExecute 在 exit=1 分支不调用 FailureCategory.classify
        // (这是合理设计: command 业务失败, 不是 SSH 传输层失败)
        assertThat(summary.getTaskResults().get(0).result().category())
                .contains(FailureCategory.UNKNOWN);

        // 恢复默认 canned 给后续测试
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.ok("OK\n"))
                .on("sleep 10", CannedCommands.Output.ok())
                .on("exit 1", CannedCommands.Output.fail("", 1))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());
    }

    // ============== 辅助 ==============

    private HostIdentity toIdentity(HostAccount acc) {
        Host host = hostMapper.selectByIp(acc.getIp());
        int port = host.getSshPort() != null ? host.getSshPort() : 22;
        return new HostIdentity(acc.getIp(), acc.getUsername(), port);
    }

    private OperationSummary runCheckSsh(List<HostIdentity> identities) {
        return runCheckSshWithTimeout(identities, OperationContext.system().timeout());
    }

    private OperationSummary runCheckSshWithTimeout(List<HostIdentity> identities, Duration timeout) {
        CheckSshConfig config = new CheckSshConfig();
        config.setIdentities(identities);
        OperationContext ctx = OperationContext.system().toBuilder().timeout(timeout).build();
        return sshdPipeline.execute(checkSshOp, config, ctx);
    }
}

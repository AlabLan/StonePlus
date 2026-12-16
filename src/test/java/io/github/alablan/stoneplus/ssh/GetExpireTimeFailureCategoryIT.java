package io.github.alablan.stoneplus.ssh;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.ops.getexpiretime.GetExpireTimeConfig;
import io.github.alablan.stoneplus.host.ops.getexpiretime.GetExpireTimeOperation;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.OperationContext;
import io.github.alablan.stoneplus.ssh.core.OperationSummary;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * getExpireTime Operation 失败分类 IT.
 * <p>
 * 镜像 {@link CheckSshFailureCategoryIT} 模式: 继承 IntegrationTestBase + in-JVM sshd +
 * canned 命令, 验证各种失败场景下 {@link FailureCategory} 分类正确.
 *
 * <h2>覆盖矩阵</h2>
 * <ul>
 *   <li>SUCCESS: chage 正常返回 future date → category=null</li>
 *   <li>AUTH_FAIL: 错密码 → category=AUTH_FAIL</li>
 *   <li>NETWORK_ERROR: 连接被拒 (port=1 不监听) → category=NETWORK_ERROR</li>
 *   <li>COMMAND_TIMEOUT: chage sleep 15s + Operation timeout 5s → category=COMMAND_TIMEOUT</li>
 *   <li>UNKNOWN: chage exit=1 (用户不存在) → category=UNKNOWN</li>
 * </ul>
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
class GetExpireTimeFailureCategoryIT extends IntegrationTestBase {

    @Autowired
    private GetExpireTimeOperation getExpireTimeOp;

    /** 与 GetExpireTimeOperation.CHAGE_COMMAND_TEMPLATE 同步 (含 LC_ALL=C locale 锁定前缀) */
    private static final String CHAGE_CMD = "LC_ALL=C chage -l " + EmbeddedSshdExtension.user();

    @BeforeEach
    void resetCanned() {
        // 默认 SUCCESS: chage -l <user> → future date
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on(CHAGE_CMD, CannedCommands.Output.ok(
                        "Password expires                                        : Dec 31, 2099\n"))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());
    }

    @Test
    @DisplayName("SUCCESS: chage 正常返回 → category=null")
    void successNoCategory() {
        createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount acc = createAccount("127.0.0.1", EmbeddedSshdExtension.user(), AccountType.ROOT);

        OperationSummary summary = runExpireTime(List.of(toIdentity(acc)),
                OperationContext.system().timeout());

        assertThat(summary.successCount()).isEqualTo(1);
        assertThat(summary.failedCount()).isEqualTo(0);
        assertThat(summary.getTaskResults().get(0).result().category()).isEmpty();
    }

    @Test
    @DisplayName("AUTH_FAIL: 错密码 → category=AUTH_FAIL")
    void authFailWrongPassword() {
        createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount acc = createAccountWithPlainPassword("127.0.0.1", "u_wrong",
                AccountType.ROOT, "WRONG_PASSWORD");

        OperationSummary summary = runExpireTime(List.of(toIdentity(acc)),
                OperationContext.system().timeout());

        assertThat(summary.failedCount()).isEqualTo(1);
        assertThat(summary.getTaskResults().get(0).result().category())
                .contains(FailureCategory.AUTH_FAIL);
    }

    @Test
    @DisplayName("NETWORK_ERROR: 连接被拒 (port=1) → category=NETWORK_ERROR")
    void networkErrorRefused() {
        // 用未监听端口 1 触发 ConnectException
        createHostWithSshPort("127.0.0.1", 1);
        HostAccount acc = createAccount("127.0.0.1", "u_refused", AccountType.ROOT);

        OperationSummary summary = runExpireTime(List.of(toIdentity(acc)),
                OperationContext.system().timeout());

        assertThat(summary.failedCount()).isEqualTo(1);
        assertThat(summary.getTaskResults().get(0).result().category())
                .contains(FailureCategory.NETWORK_ERROR);
    }

    @Test
    @DisplayName("COMMAND_TIMEOUT: chage sleep 30s + Task CHAGE_TIMEOUT_MS=10s → category=COMMAND_TIMEOUT")
    void commandTimeoutSleep() {
        // canned: chage 先写 stdout 让 channel.connect() 成功返回, 然后 sleep 30s
        // Task CHAGE_TIMEOUT_MS=10s 让 deadline 提前触发
        // 注: 必须用 okWithSleep (而非 failWithSleep) — failWithSleep 不写 stdout,
        // 会让 JSch channel.connect 等不到 channel-open 确认, 抛 SocketTimeoutException → CONNECT_TIMEOUT
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on(CHAGE_CMD, CannedCommands.Output.okWithSleep(
                        "Password expires                                        : Dec 31, 2099\n",
                        30_000))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());

        createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount acc = createAccount("127.0.0.1", EmbeddedSshdExtension.user(), AccountType.ROOT);

        OperationSummary summary = runExpireTime(List.of(toIdentity(acc)),
                Duration.ofSeconds(20));

        assertThat(summary.failedCount()).isEqualTo(1);
        assertThat(summary.getTaskResults().get(0).result().category())
                .contains(FailureCategory.COMMAND_TIMEOUT);
    }

    @Test
    @DisplayName("UNKNOWN: chage exit=1 (用户不存在) → category=UNKNOWN")
    void unknownChageExit1() {
        // canned: chage 返回 exit=1 + "user does not exist"
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on(CHAGE_CMD, CannedCommands.Output.fail(
                        "chage: user '" + EmbeddedSshdExtension.user()
                                + "' does not exist in /etc/passwd\n", 1))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());

        createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount acc = createAccount("127.0.0.1", EmbeddedSshdExtension.user(), AccountType.ROOT);

        OperationSummary summary = runExpireTime(List.of(toIdentity(acc)),
                OperationContext.system().timeout());

        assertThat(summary.failedCount()).isEqualTo(1);
        assertThat(summary.getTaskResults().get(0).result().category())
                .contains(FailureCategory.UNKNOWN);
    }

    // ============== helpers ==============

    private HostIdentity toIdentity(HostAccount acc) {
        var host = hostMapper.selectByIp(acc.getIp());
        int port = host != null && host.getSshPort() != null ? host.getSshPort() : 22;
        return new HostIdentity(acc.getIp(), acc.getUsername(), port);
    }

    private OperationSummary runExpireTime(List<HostIdentity> identities, Duration timeout) {
        GetExpireTimeConfig config = new GetExpireTimeConfig();
        config.setIdentities(identities);
        OperationContext ctx = OperationContext.system().toBuilder().timeout(timeout).build();
        return sshdPipeline.execute(getExpireTimeOp, config, ctx);
    }
}
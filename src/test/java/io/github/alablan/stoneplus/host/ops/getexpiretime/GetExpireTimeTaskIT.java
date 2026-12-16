package io.github.alablan.stoneplus.host.ops.getexpiretime;

import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.JschSshConnection;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link GetExpireTimeOperation.GetExpireTimeTask} 集成测试.
 * <p>
 * 走真实 SSH 协议 — 用 in-JVM Apache MINA sshd + {@link CannedCommands} 喂预设 chage 输出.
 * 与 {@link io.github.alablan.stoneplus.ssh.CheckSshInJvmIT} 同模式 (EmbeddedSshdExtension).
 * <p>
 * 覆盖矩阵:
 * <ul>
 *   <li>future date → success + data{expireTime, neverExpire=false}</li>
 *   <li>never → success + data{neverExpire=true, expireTime=null}</li>
 *   <li>past date → success + data{expireTime=<past>} (无特殊分类)</li>
 *   <li>chage exit=1 (用户不存在) → fail + UNKNOWN + 错误信息</li>
 *   <li>parse 失败 (无 Password expires 行) → fail + UNKNOWN + parse 错误信息</li>
 * </ul>
 * <p>
 * 注: SSH 连接层级的失败 (超时 / 网络错) 由 {@code GetExpireTimeFailureCategoryIT}
 * 通过连接拒绝 / 黑端口等场景覆盖, 此处专注 Task 的 parse + 命令执行.
 * <p>
 * 测试放在 {@code host.ops.getexpiretime} 包下 — 同包可访问 {@code GetExpireTimeTask}
 * (package-private inner class, 与 CheckSshTask 风格一致).
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
class GetExpireTimeTaskIT extends IntegrationTestBase {

    /** EmbeddedSshdExtension 默认 username, 与 chage 命令模板拼出 'chage -l testuser' */
    private static final String TEST_USER = EmbeddedSshdExtension.user();

    /** chage 命令模板来自 GetExpireTimeOperation.CHAGE_COMMAND_TEMPLATE — 需保持同步 (含 LC_ALL=C 前缀) */
    private static final String CHAGE_CMD = "LC_ALL=C chage -l " + TEST_USER;

    // ============== canned chage 输出 (与真实 Linux `chage -l testuser` 格式一致) ==============

    private static final String CHAGE_FUTURE = """
            Last password change                                    : Jan 01, 2024
            Password expires                                        : Dec 31, 2099
            Password inactive                                       : never
            Account expires                                         : never
            Minimum number of days between password change          : 0
            Maximum number of days between password change          : 90
            Number of days of warning before password expires       : 7
            """;

    private static final String CHAGE_NEVER = """
            Last password change                                    : Jan 01, 2024
            Password expires                                        : never
            Password inactive                                       : never
            Account expires                                         : never
            Minimum number of days between password change          : 0
            Maximum number of days between password change          : 99999
            Number of days of warning before password expires       : 7
            """;

    private static final String CHAGE_PAST = """
            Last password change                                    : Jan 01, 1970
            Password expires                                        : Jan 01, 1970
            Password inactive                                       : never
            Account expires                                         : never
            Minimum number of days between password change          : 0
            Maximum number of days between password change          : 90
            Number of days of warning before password expires       : 7
            """;

    @BeforeEach
    void resetCanned() {
        // 每个测试前重置 canned 为 future date, 防止上一个测试覆盖后影响下一个
        setCanned(CHAGE_FUTURE, 0);
    }

    private void setCanned(String stdout, int exitCode) {
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on(CHAGE_CMD, exitCode == 0
                        ? CannedCommands.Output.ok(stdout)
                        : CannedCommands.Output.fail(stdout, exitCode))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());
    }

    private SshConnection connect() {
        // 直接构造 HostIdentity, 端口用 EmbeddedSshdExtension 的随机端口,
        // 不走 identityOf() (后者读 host.ssh_port, 而本测试不依赖 host 表)
        HostIdentity identity = new HostIdentity("127.0.0.1", TEST_USER, EmbeddedSshdExtension.port());
        return new JschSshConnection(identity, EmbeddedSshdExtension.password());
    }

    @Test
    @DisplayName("future date → success + expireTime + neverExpire=false")
    void futureDate_success() {
        // 默认 BeforeAll 已注册 CHAGE_FUTURE
        try (SshConnection conn = connect()) {
            TaskResult r = new GetExpireTimeOperation.GetExpireTimeTask(
                    conn.identity(), "acc-1").execute(conn);

            assertThat(r.success()).isTrue();
            assertThat(r.targetId()).isEqualTo("acc-1");
            assertThat((Boolean) r.data("neverExpire")).isFalse();
            assertThat(r.<Instant>data("expireTime"))
                    .isEqualTo(Instant.parse("2099-12-31T00:00:00Z"));
        }
    }

    @Test
    @DisplayName("never → success + neverExpire=true + expireTime=null (data map 不含 expireTime key)")
    void never_success() {
        setCanned(CHAGE_NEVER, 0);

        try (SshConnection conn = connect()) {
            TaskResult r = new GetExpireTimeOperation.GetExpireTimeTask(
                    conn.identity(), "acc-2").execute(conn);

            assertThat(r.success()).isTrue();
            assertThat((Boolean) r.data("neverExpire")).isTrue();
            // never 时 expireTime=null, Task 故意 omit 该 key (Map.copyOf 不允许 null)
            assertThat(r.data().get("expireTime")).isNull();
        }
    }

    @Test
    @DisplayName("past date → success + expireTime 正常返回 (无特殊 category)")
    void pastDate_success() {
        setCanned(CHAGE_PAST, 0);

        try (SshConnection conn = connect()) {
            TaskResult r = new GetExpireTimeOperation.GetExpireTimeTask(
                    conn.identity(), "acc-3").execute(conn);

            assertThat(r.success()).isTrue();
            // past-date 不作为 PASSWORD_EXPIRED 分类 — 解析成功 = 已拿到答案
            assertThat(r.<Instant>data("expireTime"))
                    .isEqualTo(Instant.parse("1970-01-01T00:00:00Z"));
        }
    }

    @Test
    @DisplayName("chage exit=1 (用户不存在) → fail + UNKNOWN + 错误信息")
    void chageUserNotFound_fail() {
        setCanned("chage: user '" + TEST_USER + "' does not exist in /etc/passwd\n", 1);

        try (SshConnection conn = connect()) {
            TaskResult r = new GetExpireTimeOperation.GetExpireTimeTask(
                    conn.identity(), "acc-4").execute(conn);

            assertThat(r.success()).isFalse();
            assertThat(r.failureReason()).contains("does not exist");
            assertThat(r.category().orElse(null)).isEqualTo(FailureCategory.UNKNOWN);
            assertThat(r.targetId()).isEqualTo("acc-4");
        }
    }

    @Test
    @DisplayName("parse 失败: chage 输出无 Password expires 行 → fail + 包含 'Password expires' 解析错误")
    void unparseableOutput_fail() {
        setCanned(
                "Last password change                                    : Jan 01, 2024\n"
                        + "Account expires                                         : never\n",
                0);

        try (SshConnection conn = connect()) {
            TaskResult r = new GetExpireTimeOperation.GetExpireTimeTask(
                    conn.identity(), "acc-5").execute(conn);

            assertThat(r.success()).isFalse();
            assertThat(r.failureReason()).contains("Password expires");
        }
    }
}
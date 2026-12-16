package io.github.alablan.stoneplus.ssh;

import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.JschSshConnection;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.SshException;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link JschSshConnection} 直连 in-JVM sshd 单元测试 (不走 Pipeline).
 * <p>
 * 验证 SSH 客户端基础能力: exec / exit code / timeout / close.
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
class JschSshConnectionIT {

    @BeforeAll
    static void setupCanned() {
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on("echo OK", CannedCommands.Output.ok("OK\n"))
                .on("echo hello", CannedCommands.Output.ok("hello\n"))
                .on("cat /etc/os-release", CannedCommands.Output.ok(
                        "NAME=\"Ubuntu\"\nVERSION=\"22.04.3 LTS (Jammy Jellyfish)\"\nID=ubuntu\nVERSION_ID=\"22.04\"\n"))
                .on("exit 1", CannedCommands.Output.fail("oops", 1))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());
    }

    @AfterAll
    static void cleanup() {
        // 不停止 server, 跨测试类共享
    }

    private SshConnection newConnection() {
        HostIdentity identity = new HostIdentity("127.0.0.1",
                EmbeddedSshdExtension.user(), EmbeddedSshdExtension.port());
        return new JschSshConnection(identity, EmbeddedSshdExtension.password());
    }

    @Test
    @DisplayName("exec('echo OK') -> exit=0, stdout='OK\\n'")
    void execEchoOk() {
        try (SshConnection conn = newConnection()) {
            SshConnection.CommandResult r = conn.exec("echo OK", 5_000);
            assertThat(r.exitCode()).isEqualTo(0);
            assertThat(r.stdout()).contains("OK");
            assertThat(r.isSuccess()).isTrue();
        }
    }

    @Test
    @DisplayName("exec 多次命令复用同一连接")
    void execMultipleCommandsSameConnection() {
        try (SshConnection conn = newConnection()) {
            SshConnection.CommandResult r1 = conn.exec("echo OK", 5_000);
            SshConnection.CommandResult r2 = conn.exec("echo hello", 5_000);
            assertThat(r1.stdout()).contains("OK");
            assertThat(r2.stdout()).contains("hello");
        }
    }

    @Test
    @DisplayName("exec 多行输出 (cat /etc/os-release)")
    void execMultiLineOutput() {
        try (SshConnection conn = newConnection()) {
            SshConnection.CommandResult r = conn.exec("cat /etc/os-release", 5_000);
            assertThat(r.exitCode()).isEqualTo(0);
            assertThat(r.stdout())
                    .contains("NAME=\"Ubuntu\"")
                    .contains("VERSION_ID=\"22.04\"")
                    .contains("ID=ubuntu");
        }
    }

    @Test
    @DisplayName("exit=1 命令 -> isSuccess=false, 不会抛异常")
    void execFailReturnsNonZeroExit() {
        try (SshConnection conn = newConnection()) {
            SshConnection.CommandResult r = conn.exec("exit 1", 5_000);
            assertThat(r.exitCode()).isEqualTo(1);
            assertThat(r.isSuccess()).isFalse();
            assertThat(r.failed()).isTrue();
        }
    }

    @Test
    @DisplayName("连接关闭后 isConnected() == false")
    void closedConnectionNotConnected() {
        SshConnection conn = newConnection();
        assertThat(conn.isConnected()).isTrue();
        conn.close();
        assertThat(conn.isConnected()).isFalse();
    }

    @Test
    @DisplayName("关闭后操作抛 SshException")
    void execAfterCloseThrows() {
        SshConnection conn = newConnection();
        conn.close();
        assertThatThrownBy(() -> conn.exec("echo OK", 1_000))
                .isInstanceOf(SshException.class)
                .hasMessageContaining("SSH 未连接");
    }

    @Test
    @DisplayName("错误密码 -> SshException 包装连接失败")
    void wrongPasswordThrows() {
        HostIdentity identity = new HostIdentity("127.0.0.1",
                EmbeddedSshdExtension.user(), EmbeddedSshdExtension.port());
        assertThatThrownBy(() -> new JschSshConnection(identity, "WRONG_PASSWORD"))
                .isInstanceOf(SshException.class)
                .hasMessageContaining("SSH 连接失败");
    }
}

package io.github.alablan.stoneplus.file.io;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.dto.ScopeKind;
import io.github.alablan.stoneplus.file.elevated.SudoCommands;
import io.github.alablan.stoneplus.file.elevated.SudoSession;
import io.github.alablan.stoneplus.file.service.PathGuard;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * {@link SudoFileIo} 单测 — 重点是"写"这一条最危险的路径.
 * <p>
 * 高权限保存四步 (建临时目录 → SFTP 落临时文件 → root 侧重定向覆盖 → 清理), 每一步都钉死:
 * 临时目录必须落在 /tmp, 覆盖必须走 {@code >} 重定向 (保 inode / 属主 / 权限位),
 * 清理失败不能把一次成功的保存变成失败.
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class SudoFileIoTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Mock
    private RemoteFileTransport transport;

    private final List<String> commands = new ArrayList<>();
    private final List<String> stdins = new ArrayList<>();
    private ByteArrayOutputStream sftpSink;

    private FileScope scope;
    private SudoSession sudo;

    @BeforeEach
    void setUp() throws IOException {
        scope = new FileScope("h1", "a1", "/home/ops", true, ScopeKind.HOST, false,
                new HostIdentity("10.0.0.1", "ops", 22), AccountType.SUDO_NOPASS);
        sudo = SudoSession.of(transport, AccountType.SUDO_NOPASS, null, TIMEOUT);
        sftpSink = new ByteArrayOutputStream();

        lenient().when(transport.username()).thenReturn("ops");
        lenient().when(transport.execBytes(anyString(), any(), any())).thenAnswer(inv -> {
            String command = inv.getArgument(0);
            commands.add(command);
            stdins.add(inv.getArgument(1));
            if (command.startsWith("mktemp ")) {
                return text(0, "/tmp/stone-plus-sudo-Ab12\n", "");
            }
            return text(0, "", "");
        });
        lenient().when(transport.write(anyString(), anyInt(), any())).thenReturn(sftpSink);
    }

    private static RemoteFileTransport.RawExecResult text(int exit, String stdout, String stderr) {
        return new RemoteFileTransport.RawExecResult(exit, stdout.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                stderr, false);
    }

    private SudoFileIo io(SudoSession session) {
        return new SudoFileIo(scope, transport, session, new PathGuard());
    }

    // ============== 覆盖写 ==============

    @Test
    void overwrite_runsFourStepsInOrder() throws IOException {
        io(sudo).overwrite("/etc/ssh/sshd_config", "Port 22\n".getBytes());

        assertThat(commands).hasSize(3);
        assertThat(commands.get(0)).isEqualTo("mktemp -d /tmp/stone-plus-sudo-XXXXXX");
        // 内容经 SFTP 落到临时文件 (密码已占 stdin, 内容不能也走 stdin)
        assertThat(commands.get(1)).isEqualTo(
                "LC_ALL=C sudo -n -p '' sh -c 'cat -- \"$1\" > \"$2\"' stone-plus "
                        + "'/tmp/stone-plus-sudo-Ab12/payload' '/etc/ssh/sshd_config'");
        assertThat(commands.get(2)).isEqualTo("rm -rf -- '/tmp/stone-plus-sudo-Ab12'");
        // 内容真的写进了临时文件时 SFTP 通道被用上
        assertThat(sftpSink.toString(java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("Port 22\n");
    }

    @Test
    void overwrite_neverUsesTeeOrRmOnTarget() throws IOException {
        io(sudo).overwrite("/etc/ssh/sshd_config", "x".getBytes());

        String writeCmd = commands.get(1);
        assertThat(writeCmd).doesNotContain("tee");
        assertThat(writeCmd).doesNotContain("rm ");
        // > 是原地截断: inode / 属主 / 权限位都不变
        assertThat(writeCmd).contains("> \"$2\"");
    }

    @Test
    void overwrite_sudoPass_feedsPasswordOnStdinButNotContent() throws IOException {
        SudoSession passSession = SudoSession.of(transport, AccountType.SUDO_PASS, "s3cr3t", TIMEOUT);

        io(passSession).overwrite("/etc/ssh/sshd_config", "Port 22\n".getBytes());

        assertThat(commands.get(1)).startsWith("LC_ALL=C sudo -S -p '' sh -c ");
        assertThat(stdins.get(1)).isEqualTo("s3cr3t\n");
        // 密码与内容绝不能同时走 stdin
        assertThat(stdins.get(1)).doesNotContain("Port 22");
    }

    @Test
    void overwrite_rejectsTempDirOutsideTmp() throws IOException {
        // 用 doAnswer 重设桩: when(...) 形式会先跑一遍旧桩, 把 "" 记进 commands 干扰断言
        doAnswer(inv -> {
            commands.add(inv.getArgument(0));
            return text(0, "/etc/eye-of-sauron\n", "");
        }).when(transport).execBytes(anyString(), any(), any());

        assertThatThrownBy(() -> io(sudo).overwrite("/etc/passwd", "x".getBytes()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("临时目录创建结果异常");
        // 畸形临时目录: 既不能继续写入, 也不允许 finally 去 rm 那个路径
        assertThat(commands).containsExactly("mktemp -d /tmp/stone-plus-sudo-XXXXXX");
    }

    @Test
    void overwrite_cleanupFailureDoesNotFailTheSave() throws IOException {
        // 内容已经写进目标了; 清理失败最多在 /tmp 留一份垃圾, 不该把成功改判成失败
        doAnswer(inv -> {
            String command = inv.getArgument(0);
            commands.add(command);
            if (command.startsWith("mktemp ")) {
                return text(0, "/tmp/stone-plus-sudo-Ab12\n", "");
            }
            if (command.startsWith("rm -rf ")) {
                return text(1, "", "rm: cannot remove: Permission denied");
            }
            return text(0, "", "");
        }).when(transport).execBytes(anyString(), any(), any());

        io(sudo).overwrite("/etc/passwd", "x".getBytes());

        assertThat(commands).hasSize(3);
    }

    // ============== 读 ==============

    @Test
    void readPrefix_returnsRawBytesWithoutCharsetConversion() throws IOException {
        // GBK 的 "你好" — 经字符串往返就损坏了, 必须原样回传字节
        byte[] gbk = {(byte) 0xC4, (byte) 0xE3, (byte) 0xBA, (byte) 0xC3};
        doAnswer(inv -> {
            commands.add(inv.getArgument(0));
            return new RemoteFileTransport.RawExecResult(0, gbk, "", false);
        }).when(transport).execBytes(anyString(), any(), any());

        byte[] read = io(sudo).readPrefix("/etc/legacy.conf", 1024);

        assertThat(read).isEqualTo(gbk);
        assertThat(commands).containsExactly("LC_ALL=C sudo -n -p '' head -c 1024 -- '/etc/legacy.conf'");
    }

    @Test
    void md5_reusesPlainChannelParser() throws IOException {
        when(transport.execBytes(anyString(), any(), any())).thenReturn(
                text(0, "D41D8CD98F00B204E9800998ECF8427E  /etc/passwd\n", ""));

        assertThat(io(sudo).md5("/etc/passwd")).isEqualTo("d41d8cd98f00b204e9800998ecf8427e");
    }

    @Test
    void md5_unavailableReturnsNull_neverAFakeValue() throws IOException {
        when(transport.execBytes(anyString(), any(), any())).thenReturn(text(1, "", "md5sum: not found"));

        assertThat(io(sudo).md5("/etc/passwd")).isNull();
    }

    @Test
    void stat_parsesFindPrintfOutput() throws IOException {
        // 用 String.join 拼 NUL — 直接写字面量会踩 Java 八进制转义 (\04211 会被解析成 "11")
        String payload = String.join("\0", "/etc/ssh/sshd_config", "f", "4211", "root", "root",
                "1758000000.0", "600") + "\0";
        when(transport.execBytes(anyString(), any(), any())).thenReturn(text(0, payload, ""));

        RemoteFileStat stat = io(sudo).stat("/etc/ssh/sshd_config");

        assertThat(stat.regularFile()).isTrue();
        assertThat(stat.size()).isEqualTo(4211);
        assertThat(stat.owner()).isEqualTo("root");
        assertThat(stat.permBits()).isEqualTo(0600);
    }

    @Test
    void stat_missingPathIsNotFound() throws IOException {
        when(transport.execBytes(anyString(), any(), any())).thenReturn(text(1, "", ""));

        assertThatThrownBy(() -> io(sudo).stat("/nope"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("路径不存在");
    }

    @Test
    void close_delegatesToTransport() {
        io(sudo).close();

        org.mockito.Mockito.verify(transport).close();
    }

    @Test
    void commandBuildersMatchSudoCommands() {
        // 防止有人把命令字面量抄成第二份 (两处必然漂移)
        assertThat(SudoCommands.readPrefix("/x", 10)).isEqualTo("head -c 10 -- '/x'");
        assertThat(SudoCommands.overwriteFrom("/tmp/a", "/b")).contains("cat -- \"$1\" > \"$2\"");
    }

    // ============== readRange (V13.6 tail) ==============

    @Test
    void readRange_returnsRawBytes() throws IOException {
        byte[] gbk = {(byte) 0xC4, (byte) 0xE3, (byte) 0xBA, (byte) 0xC3};
        doAnswer(inv -> {
            commands.add(inv.getArgument(0));
            return new RemoteFileTransport.RawExecResult(0, gbk, "", false);
        }).when(transport).execBytes(anyString(), any(), any());

        byte[] read = io(sudo).readRange("/var/log/app.log", 1024L, 256);

        assertThat(read).isEqualTo(gbk);
        assertThat(commands).containsExactly(
                "LC_ALL=C sudo -n -p '' tail -c +1025 -- '/var/log/app.log' | head -c 256");
    }

    @Test
    void readRange_lengthZeroDoesNotTouchRemote() throws IOException {
        io(sudo).readRange("/var/log/app.log", 0L, 0);

        assertThat(commands).isEmpty();
        org.mockito.Mockito.verifyNoInteractions(transport);
    }

    @Test
    void readRange_tailFailureMaskedByPipe_isSurfaced() throws IOException {
        // 管道退出码来自 head (恒 0) — tail 读不到文件时 stderr 有话,
        // 必须靠 stderr 把失败翻出来, 不能把空输出当成功
        when(transport.execBytes(anyString(), any(), any())).thenReturn(
                text(0, "", "tail: cannot open '/var/log/app.log': Permission denied"));

        assertThatThrownBy(() -> io(sudo).readRange("/var/log/app.log", 1024L, 256))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Permission denied");
    }

    @Test
    void readRange_sudoLevelFailureStillClassified() throws IOException {
        // 提权环节的失败 (密码错) 不能被误报成"文件读取失败" — assertSudoOk 先分清责任方
        when(transport.execBytes(anyString(), any(), any())).thenReturn(
                text(1, "", "Sorry, try again."));

        assertThatThrownBy(() -> io(sudo).readRange("/var/log/app.log", 1024L, 256))
                .isInstanceOf(BusinessException.class);
    }
}

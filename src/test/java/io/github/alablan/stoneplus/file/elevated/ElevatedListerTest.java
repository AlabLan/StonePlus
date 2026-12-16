package io.github.alablan.stoneplus.file.elevated;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.host.entity.AccountType;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * {@link ElevatedLister} 单测 — 重点是"空输出"的歧义消解.
 * <p>
 * 列目录是管道命令, 退出码来自 {@code head}: 提权失败与"真的空目录"都表现为空输出.
 * 分不清的话, 用户提权失败时会看到"这个目录是空的" —— 比报错危险得多.
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class ElevatedListerTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Mock
    private RemoteFileTransport transport;

    private final List<String> commands = new ArrayList<>();
    private ElevatedLister lister;

    @BeforeEach
    void setUp() {
        lister = new ElevatedLister(new StonePlusProperties());
    }

    private static RemoteFileTransport.RawExecResult text(int exit, String stdout, String stderr) {
        return new RemoteFileTransport.RawExecResult(exit, stdout.getBytes(StandardCharsets.UTF_8), stderr, false);
    }

    private SudoSession session() {
        return SudoSession.of(transport, AccountType.SUDO_NOPASS, null, TIMEOUT);
    }

    private static int codeOf(ThrowingCallable callable) {
        try {
            callable.call();
        } catch (BusinessException e) {
            return e.getCode();
        } catch (Throwable t) {
            throw new AssertionError("期望 BusinessException, 实际: " + t, t);
        }
        throw new AssertionError("期望抛出 BusinessException, 但没有异常");
    }

    private void stubByCommand(String listOutput, RemoteFileTransport.RawExecResult testDirReply)
            throws IOException {
        when(transport.execBytes(anyString(), any(), any())).thenAnswer(inv -> {
            String command = inv.getArgument(0);
            commands.add(command);
            if (command.contains("find -P")) {
                return text(0, listOutput, "");
            }
            return testDirReply;
        });
    }

    @Test
    void nonEmptyOutput_isParsed() throws IOException {
        stubByCommand(String.join("\0", "sshd_config", "f", "4211", "root", "root", "1.0", "600") + "\0",
                text(0, "", ""));

        ElevatedListing.Listing listing = lister.list(session(), "/etc/ssh");

        assertThat(listing.entries()).hasSize(1);
        assertThat(listing.entries().get(0).name()).isEqualTo("sshd_config");
        assertThat(commands.get(0)).contains("find -P '/etc/ssh'");
    }

    @Test
    void emptyOutputWithExistingDirectory_isEmptyListing() throws IOException {
        stubByCommand("", text(0, "", ""));

        ElevatedListing.Listing listing = lister.list(session(), "/root/empty");

        assertThat(listing.entries()).isEmpty();
        assertThat(listing.truncated()).isFalse();
        // 空输出必须补一次 test -d 才能下"空目录"的结论
        assertThat(commands).hasSize(2);
        assertThat(commands.get(1)).contains("test -d -- '/root/empty'");
    }

    @Test
    void emptyOutputAndDirectoryMissing_isNotFound() throws IOException {
        stubByCommand("", text(1, "", ""));

        assertThat(codeOf(() -> lister.list(session(), "/root/nope")))
                .isEqualTo(ResultCode.FILE_NOT_FOUND.getCode());
    }

    @Test
    void emptyOutputAndDirectoryNotADirectory_isNotFound() throws IOException {
        // test -d 对普通文件返回非 0 → 与"不是目录"同义, 一样给 FILE_NOT_FOUND
        stubByCommand("", text(1, "", ""));

        assertThat(codeOf(() -> lister.list(session(), "/etc/hosts")))
                .isEqualTo(ResultCode.FILE_NOT_FOUND.getCode());
    }

    @Test
    void sudoFailureDuringProbe_isReportedAsPrivilegeProblemNotAsEmptyDir() throws IOException {
        // 用真 SudoSession + 真 transport 桩, 让 assertSudoOk 参与判定
        lenient().when(transport.username()).thenReturn("ops");
        when(transport.execBytes(anyString(), any(), any())).thenAnswer(inv -> {
            String command = inv.getArgument(0);
            commands.add(command);
            if (command.contains("find -P")) {
                return text(0, "", "");
            }
            return text(1, "", "ops is not in the sudoers file\n");
        });

        assertThat(codeOf(() -> lister.list(session(), "/root")))
                .isEqualTo(ResultCode.FILE_NO_SUDO_PRIVILEGE.getCode());
    }

    @Test
    void byteCapIsAppliedFromConfiguration() throws IOException {
        stubByCommand(String.join("\0", "a", "f", "1", "root", "root", "1.0", "644") + "\0", text(0, "", ""));

        lister.list(session(), "/root");

        long cap = new StonePlusProperties().getFile().getElevatedListMaxBytes();
        assertThat(commands.get(0)).endsWith("| head -c " + cap);
    }
}

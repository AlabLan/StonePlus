package io.github.alablan.stoneplus.file.io;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.dto.ScopeKind;
import io.github.alablan.stoneplus.file.elevated.SudoCommands;
import io.github.alablan.stoneplus.file.service.PathGuard;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.common.SftpConstants;
import org.apache.sshd.sftp.common.SftpException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link SftpFileIo#readRange} 的循环语义与回落 — PROPOSAL_FILE_TAIL §9.4.
 * <p>
 * 三个坑必须锁死 (都是"读出来的不是文件内容"级别的):
 * <ol>
 *   <li>EOF 返回 <b>-1</b> (sshd-sftp 2.13.2 契约) — 循环必须停;</li>
 *   <li>"零长度 DATA 包"返回 0 (协议校验只要求 dlen ≥ 0) — 0 当"继续"会死循环;</li>
 *   <li>SSH_FX_OP_UNSUPPORTED 回落 exec tail -c, 其余状态码原样翻译.</li>
 * </ol>
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class SftpFileIoReadRangeTest {

    @Mock
    private RemoteFileTransport transport;

    @Mock
    private SftpClient.CloseableHandle handle;

    private SftpFileIo io;

    @BeforeEach
    void setUp() throws IOException {
        FileScope scope = new FileScope("h1", "a1", "/home/ops", true, ScopeKind.HOST, false,
                new HostIdentity("10.0.0.1", "ops", 22), AccountType.NORMAL);
        io = new SftpFileIo(scope, transport, new PathGuard(), Duration.ofSeconds(10));
        lenient().when(transport.username()).thenReturn("ops");
        lenient().when(transport.openHandle(anyString())).thenReturn(handle);
    }

    @Test
    void eofMinusOneStopsTheLoop() throws IOException {
        // 服务器一次 read 就报 EOF — 只发生一次 readAt, 返回空数组
        when(transport.readAt(any(), anyLong(), any(byte[].class), anyInt(), anyInt(),
                any(AtomicReference.class))).thenReturn(-1);

        byte[] read = io.readRange("/var/log/app.log", 1024L, 256);

        assertThat(read).isEmpty();
        verify(transport, times(1)).readAt(any(SftpClient.Handle.class), anyLong(),
                any(byte[].class), anyInt(), anyInt(), any(AtomicReference.class));
        // 不经 exec 回落
        verify(transport, never()).execBytes(anyString(), any(), any());
    }

    @Test
    void chunkedReadAssemblesInOrder() throws IOException {
        // 第一片 3 字节, 第二片报 EOF — 返回已读到的 3 字节
        AtomicInteger calls = new AtomicInteger();
        when(transport.readAt(any(), anyLong(), any(byte[].class), anyInt(), anyInt(),
                any(AtomicReference.class))).thenAnswer(inv -> {
                    byte[] buf = inv.getArgument(2);
                    int off = inv.getArgument(3);
                    if (calls.getAndIncrement() == 0) {
                        System.arraycopy("abc".getBytes(java.nio.charset.StandardCharsets.UTF_8), 0, buf, off, 3);
                        return 3;
                    }
                    return -1;
                });

        byte[] read = io.readRange("/var/log/app.log", 0L, 256);

        assertThat(read).isEqualTo("abc".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    void zeroLengthDataPacketStops_notInfiniteLoop() throws IOException {
        // 协议校验只要求 dlen >= 0: 异常服务端可返回 0 且不置 EOF —
        // 循环判据必须是 r <= 0 break, 0 当"暂时没数据"重试就死循环
        when(transport.readAt(any(), anyLong(), any(byte[].class), anyInt(), anyInt(),
                any(AtomicReference.class))).thenReturn(0);

        byte[] read = io.readRange("/var/log/app.log", 1024L, 256);

        assertThat(read).isEmpty();
        verify(transport, times(1)).readAt(any(SftpClient.Handle.class), anyLong(),
                any(byte[].class), anyInt(), anyInt(), any(AtomicReference.class));
    }

    @Test
    void opUnsupportedFallsBackToTailExec() throws IOException {
        // 少数服务端不支持 v3 offset 读 → exec tail -c 回落 (登录身份)
        when(transport.readAt(any(), anyLong(), any(byte[].class), anyInt(), anyInt(),
                any(AtomicReference.class)))
                .thenThrow(new SftpException(SftpConstants.SSH_FX_OP_UNSUPPORTED, "unsupported"));
        byte[] fallback = "tail-bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        when(transport.execBytes(anyString(), any(), any()))
                .thenReturn(new RemoteFileTransport.RawExecResult(0, fallback, "", false));

        byte[] read = io.readRange("/var/log/app.log", 1_048_576L, 262_144);

        assertThat(read).isEqualTo(fallback);
        // 命令字面量复用 SudoCommands.readRange (同一份, 不允许抄第二份)
        verify(transport).execBytes(
                SudoCommands.readRange("/var/log/app.log", 1_048_576L, 262_144), null, Duration.ofSeconds(10));
    }

    @Test
    void fallback_tailFailureMaskedByPipe_isSurfaced() throws IOException {
        // 回落命令是管道: tail 读不到文件 (权限不足) 时 head 照样退出 0,
        // 退出码拦不住 — 必须靠 stderr 把失败翻出来, 不能把空输出当成功
        // (与 SudoFileIo.readRange 同款行为, 2026-10-28 补齐)
        when(transport.readAt(any(), anyLong(), any(byte[].class), anyInt(), anyInt(),
                any(AtomicReference.class)))
                .thenThrow(new SftpException(SftpConstants.SSH_FX_OP_UNSUPPORTED, "unsupported"));
        when(transport.execBytes(anyString(), any(), any())).thenReturn(
                new RemoteFileTransport.RawExecResult(0, new byte[0],
                        "tail: cannot open '/var/log/app.log': Permission denied", false));

        assertThatThrownBy(() -> io.readRange("/var/log/app.log", 1024L, 256))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Permission denied");
    }

    @Test
    void permissionDeniedIsTranslated_notFallback() throws IOException {
        // 权限不足是真实业务失败 — 回落到 tail 也读不到, 原样翻译 (30_111)
        when(transport.readAt(any(), anyLong(), any(byte[].class), anyInt(), anyInt(),
                any(AtomicReference.class)))
                .thenThrow(new SftpException(SftpConstants.SSH_FX_PERMISSION_DENIED, "Permission denied"));

        assertThatThrownBy(() -> io.readRange("/root/secret.log", 0L, 256))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("权限不足");
        verify(transport, never()).execBytes(anyString(), any(), any());
    }

    @Test
    void lengthZeroDoesNotTouchRemote() throws IOException {
        assertThat(io.readRange("/var/log/app.log", 0L, 0)).isEmpty();

        verify(transport, never()).openHandle(anyString());
        verify(transport, never()).readAt(any(), anyLong(), any(byte[].class), anyInt(), anyInt(),
                any(AtomicReference.class));
    }
}

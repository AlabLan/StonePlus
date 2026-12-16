package io.github.alablan.stoneplus.file.io;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.ShellQuote;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.elevated.SudoCommands;
import io.github.alablan.stoneplus.file.elevated.SudoSession;
import io.github.alablan.stoneplus.file.service.FileErrorTranslator;
import io.github.alablan.stoneplus.file.service.PathGuard;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.common.SftpConstants;
import org.apache.sshd.sftp.common.SftpException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * {@link FileIo} 的普通通道实现 (V13.5) — 即 v1 起就在用的 SFTP 链路, 这里只是把它
 * 收进接口, <b>行为逐条对齐原实现</b> (哪些用 stat / 哪些用 lstat / 命令字面量都没动):
 * 高权限改造不该顺手改掉已经验收过的普通路径.
 *
 * @author Yanglf
 */
@Slf4j
public final class SftpFileIo implements FileIo {

    /** SFTP 读缓冲 — 与 v1 一致 */
    private static final int READ_BUFFER_SIZE = 16 * 1024;

    private final FileScope scope;
    private final RemoteFileTransport transport;
    private final PathGuard pathGuard;
    private final Duration probeTimeout;

    public SftpFileIo(FileScope scope, RemoteFileTransport transport, PathGuard pathGuard,
                      Duration probeTimeout) {
        this.scope = scope;
        this.transport = transport;
        this.pathGuard = pathGuard;
        this.probeTimeout = probeTimeout;
    }

    @Override
    public String canonical(String requestedPath) {
        return pathGuard.guard(transport, scope, requestedPath);
    }

    /**
     * 属性 — 走 <b>lstat</b>.
     * <p>
     * 选择 lstat 而不是 stat: ① 与目录列表 (DirEntry 自带 lstat 语义) 与类型探测同一口径;
     * ② 万一 SFTP 服务端的 realpath 没做软链解析, lstat 会如实报"这是软链"从而拒绝编辑 ——
     * 宁可拦住一个, 不可顺着软链改掉别的文件.
     */
    @Override
    public RemoteFileStat stat(String canonical) {
        SftpClient.Attributes a;
        try {
            a = transport.lstat(canonical);
        } catch (Exception e) {
            throw FileErrorTranslator.wrap(e, "读取", transport.username(), canonical);
        }
        return new RemoteFileStat(
                a.isRegularFile(),
                a.isDirectory(),
                a.isSymbolicLink(),
                a.getSize(),
                blankToNull(a.getOwner()),
                blankToNull(a.getGroup()),
                a.getModifyTime() == null ? null : a.getModifyTime().toInstant(),
                io.github.alablan.stoneplus.file.service.PosixPermissions.permBits(a.getPermissions()));
    }

    @Override
    public String md5(String canonical) {
        try {
            return transport.md5(canonical, probeTimeout);
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public byte[] readPrefix(String canonical, int maxBytes) {
        try (InputStream in = transport.read(canonical, READ_BUFFER_SIZE)) {
            return in.readNBytes(maxBytes);
        } catch (Exception e) {
            throw FileErrorTranslator.wrap(e, "读取", transport.username(), canonical);
        }
    }

    /**
     * 按偏移读 — SFTP 协议原生 offset 读 (SSH_FXP_READ), 只传输窗口字节
     * (10GB 文件读末尾 256KB 也只有 256KB 过网络).
     * <p>
     * 少数 SFTP 服务端对 v3 offset 读支持不完整 ({@code SSH_FX_OP_UNSUPPORTED}):
     * 回落 exec {@code tail -c +N | head -c LEN} 一次 (登录身份, 权限面不变;
     * {@code mimeEncoding} 已有 exec 先例). 其余状态码 (权限 / 不存在 / 连接)
     * 是真实业务失败, 原样翻译, 不做无意义的回落.
     */
    @Override
    public byte[] readRange(String canonical, long offset, int length) {
        if (length <= 0) {
            return new byte[0];
        }
        try {
            return readRangeBySftp(canonical, offset, length);
        } catch (SftpException e) {
            if (e.getStatus() == SftpConstants.SSH_FX_OP_UNSUPPORTED) {
                log.debug("[file] SFTP 服务器不支持 offset 读, 回落 exec tail -c: {}", canonical);
                return readRangeByTail(canonical, offset, length);
            }
            throw FileErrorTranslator.translate(e, "读取", transport.username(), canonical);
        } catch (IOException e) {
            throw FileErrorTranslator.translate(e, "读取", transport.username(), canonical);
        }
    }

    private byte[] readRangeBySftp(String canonical, long offset, int length) throws IOException {
        byte[] buf = new byte[length];
        int n = 0;
        try (SftpClient.CloseableHandle handle = transport.openHandle(canonical)) {
            // eof 标志本通道不消费 — 停止判据只用返回值 (r <= 0);
            // 参数仅为对齐 RemoteFileTransport.readAt 的契约注释, 传进来不读
            AtomicReference<Boolean> eof = new AtomicReference<>();
            while (n < length) {
                int r = transport.readAt(handle, offset + n, buf, n, length - n, eof);
                // EOF 返回 -1; "零长度 DATA 包"返回 0 (协议校验只要求 dlen >= 0, 异常服务端可能出现)
                // — 两种情况都不能继续等: -1 再等会死循环, 0 当 EOF 会把慢速传输误判成文件结束
                if (r <= 0) {
                    break;
                }
                n += r;
            }
        }
        return Arrays.copyOf(buf, n);
    }

    /**
     * SFTP offset 读不可用时的回落 — 命令字面量复用 {@link SudoCommands#readRange} (同一份).
     * <p>
     * 管道退出码取自 head: tail 读不到文件 (权限不足) 时 head 照样退出 0,
     * {@code exitOk} 拦不住 — 所以退出码之外还要查 stderr, 把被管道掩盖的
     * tail 失败翻出来 (与 {@code SudoFileIo.readRange} 同一条教训,
     * 空输出不能当成功).
     */
    private byte[] readRangeByTail(String canonical, long offset, int length) {
        try {
            RemoteFileTransport.RawExecResult r =
                    transport.execBytes(SudoCommands.readRange(canonical, offset, length), null, probeTimeout);
            if (!r.exitOk()) {
                throw new BusinessException(ResultCode.FILE_OPERATION_FAILED,
                        "账号 " + transport.username() + " 无法读取 " + canonical
                                + "（tail 回落读取失败: 退出码 " + r.exitCode() + "）");
            }
            if (!r.stderr().isBlank()) {
                throw new BusinessException(ResultCode.FILE_OPERATION_FAILED,
                        "账号 " + transport.username() + " 无法读取 " + canonical
                                + "（远端返回：" + SudoSession.failureReason(r) + "）");
            }
            return r.stdout();
        } catch (IOException e) {
            throw FileErrorTranslator.translate(e, "读取", transport.username(), canonical);
        }
    }

    @Override
    public String mimeEncoding(String canonical) {
        try {
            var r = transport.exec("file -b --mime-encoding -- " + ShellQuote.quote(canonical), probeTimeout);
            return r.exitOk() ? r.stdout().trim().toLowerCase() : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 覆盖写 — {@code Write|Create|Truncate}, 原地截断.
     * <p>
     * 不用"删了重建"的原因 (SPEC §4.6 硬约束 1): 删除会静默改掉属主与权限位,
     * 一个 600 root 的配置文件被登录用户编辑后就变成登录用户所有.
     */
    @Override
    public void overwrite(String canonical, byte[] content) {
        try (OutputStream out = transport.write(canonical, 32 * 1024, List.of(
                SftpClient.OpenMode.Write, SftpClient.OpenMode.Create, SftpClient.OpenMode.Truncate))) {
            out.write(content);
            out.flush();
        } catch (IOException e) {
            throw FileErrorTranslator.wrap(e, "修改", transport.username(), canonical);
        }
    }

    @Override
    public void close() {
        transport.close();
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v;
    }
}

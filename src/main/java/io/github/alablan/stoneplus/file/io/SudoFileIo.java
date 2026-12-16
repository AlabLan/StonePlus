package io.github.alablan.stoneplus.file.io;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.elevated.ElevatedListing;
import io.github.alablan.stoneplus.file.elevated.SudoCommands;
import io.github.alablan.stoneplus.file.elevated.SudoSession;
import io.github.alablan.stoneplus.file.service.FileErrorTranslator;
import io.github.alablan.stoneplus.file.service.PathGuard;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.sftp.client.SftpClient;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

/**
 * {@link FileIo} 的 sudo 高权限实现 (V13.5) — SFTP 无法提权, 所以这条路径上
 * <b>所有远端原语都改走 exec 命令通道</b>, 结果装配成与普通通道完全相同的出参.
 *
 * <h2>通道分工 (设计核心)</h2>
 * <ul>
 *   <li><b>读走 stdout</b>: 内容用 {@code sudo head -c} 拿原始字节 (不转字符串 ——
 *       GBK 文件经字符串往返就损坏了)</li>
 *   <li><b>属性走 {@code find -printf}</b> 而不是 {@code stat}/{@code ls}: 机器可读、
 *       NUL 分隔、不受 locale 影响 ({@code stat -c %F} 会输出本地化文本)</li>
 *   <li><b>密码走 stdin</b> ({@code sudo -S}), 与命令不抢通道</li>
 *   <li><b>写走"临时文件 + root 侧重定向"</b>: 密码已占 stdin, 内容只能绕开它 ——
 *       登录用户 SFTP 落 {@code /tmp} 临时目录, 再由 root 侧 {@code cat tmp > 目标}
 *       原地截断覆盖 (保 inode / 属主 / 权限位)</li>
 * </ul>
 *
 * @author Yanglf
 */
@Slf4j
public final class SudoFileIo implements FileIo {

    /** SFTP 写临时文件的缓冲 (与普通通道覆盖写同口径) */
    private static final int WRITE_BUFFER_SIZE = 32 * 1024;

    /** 临时目录前缀白名单 — mktemp 的输出必须落在这里, 否则拒绝继续 (防被远端输出带偏) */
    private static final String TEMP_ROOT = "/tmp/";

    private final FileScope scope;
    private final RemoteFileTransport transport;
    private final SudoSession sudo;
    private final PathGuard pathGuard;

    public SudoFileIo(FileScope scope, RemoteFileTransport transport, SudoSession sudo, PathGuard pathGuard) {
        this.scope = scope;
        this.transport = transport;
        this.sudo = sudo;
        this.pathGuard = pathGuard;
    }

    @Override
    public String canonical(String requestedPath) {
        return pathGuard.guardElevated(sudo, scope, requestedPath);
    }

    @Override
    public RemoteFileStat stat(String canonical) {
        String stdout;
        try {
            RemoteFileTransport.RawExecResult r = sudo.run(SudoCommands.statPath(canonical));
            // 先分清责任方: 提权坏了要报提权, 不能伪装成"文件不存在"
            sudo.assertSudoOk(r, "读取", canonical);
            stdout = r.exitOk() ? r.stdoutText() : "";
        } catch (IOException e) {
            throw FileErrorTranslator.translate(e, "读取", transport.username(), canonical);
        }
        List<ElevatedListing.Entry> entries = ElevatedListing.parse(stdout, 0).entries();
        if (entries.isEmpty()) {
            throw new BusinessException(ResultCode.FILE_NOT_FOUND,
                    FileErrorTranslator.message("读取", transport.username(), canonical,
                            "路径不存在或无法读取其属性", 0));
        }
        return entries.get(0).stat();
    }

    @Override
    public String md5(String canonical) {
        try {
            RemoteFileTransport.RawExecResult r = sudo.run(SudoCommands.md5(canonical));
            return RemoteFileTransport.parseMd5(r.asText());
        } catch (Exception e) {
            // 与普通通道同口径: 拿不到就返回 null, 由调用方 (CAS) 走拒绝路径 ——
            // 这里绝不能编一个假 md5 出来
            log.debug("[file] 高权限 md5 获取失败 (按不可用处理): {} — {}", canonical, e.toString());
            return null;
        }
    }

    @Override
    public byte[] readPrefix(String canonical, int maxBytes) {
        try {
            RemoteFileTransport.RawExecResult r = sudo.run(SudoCommands.readPrefix(canonical, maxBytes));
            sudo.assertOk(r, "读取", canonical);
            return r.stdout();
        } catch (IOException e) {
            throw FileErrorTranslator.translate(e, "读取", transport.username(), canonical);
        }
    }

    /**
     * 按偏移读 — {@code tail -c +N | head -c LEN} (字面量见 {@link SudoCommands#readRange}).
     * <p>
     * <b>管道退出码来自 head</b>: tail 读不到文件 (权限不足) 时 head 照样退出 0,
     * {@code assertOk} 的"命令自身失败"分支拦不住 — 所以先 {@code assertSudoOk}
     * 分清提权失败, 再用 stderr 判定 tail 是否真的成功 (与 ElevatedLister 的
     * 空输出歧义消解同一族问题).
     */
    @Override
    public byte[] readRange(String canonical, long offset, int length) {
        if (length <= 0) {
            return new byte[0];
        }
        try {
            RemoteFileTransport.RawExecResult r = sudo.run(SudoCommands.readRange(canonical, offset, length));
            sudo.assertSudoOk(r, "读取", canonical);
            if (!r.exitOk()) {
                throw new BusinessException(ResultCode.FILE_OPERATION_FAILED,
                        "账号 " + transport.username() + " 高权限读取 " + canonical
                                + "（tail 管道失败: " + SudoSession.failureReason(r) + "）");
            }
            if (!r.stderr().isBlank()) {
                // head 退出 0 但 tail 有抱怨 (权限不足 / 读取错误) — 管道把退出码掩盖了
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
            RemoteFileTransport.RawExecResult r = sudo.run(SudoCommands.mimeEncoding(canonical));
            return r.exitOk() ? r.stdoutText().trim().toLowerCase() : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 覆盖写 — 四步 (见类注释): 建临时目录 → SFTP 写临时文件 → root 侧重定向覆盖 → 清理.
     * <p>
     * <b>清理只对"已通过白名单的临时目录"生效</b>: tempDir 变量在路径校验通过之前保持 null,
     * 否则远端返回一个畸形路径时, finally 里的 {@code rm -rf} 会跟着去删那个畸形路径 ——
     * 这是 root 通道上最不该出现的失误.
     */
    @Override
    public void overwrite(String canonical, byte[] content) {
        String tempDir = null;
        try {
            RemoteFileTransport.RawExecResult mk = sudo.runAsLogin(SudoCommands.mktempDir());
            sudo.assertOk(mk, "修改", canonical);
            String created = mk.stdoutText().trim();
            if (!created.startsWith(TEMP_ROOT) || created.contains("..")) {
                throw new BusinessException(ResultCode.FILE_OPERATION_FAILED,
                        "远端临时目录创建结果异常 (" + created + "), 已中止保存");
            }
            tempDir = created;
            String tempFile = tempDir + "/payload";
            try (OutputStream out = transport.write(tempFile, WRITE_BUFFER_SIZE,
                    List.of(SftpClient.OpenMode.Write, SftpClient.OpenMode.Create, SftpClient.OpenMode.Truncate))) {
                out.write(content);
                out.flush();
            }

            RemoteFileTransport.RawExecResult w = sudo.run(SudoCommands.overwriteFrom(tempFile, canonical));
            sudo.assertOk(w, "修改", canonical);
        } catch (IOException e) {
            throw FileErrorTranslator.translate(e, "修改", transport.username(), canonical);
        } finally {
            cleanupQuietly(tempDir, canonical);
        }
    }

    /**
     * 清理临时目录 — <b>尽力而为</b>: 内容已经写进目标了, 这里失败不该把一次成功的保存
     * 变成失败 (最多在 /tmp 留一份垃圾, 由系统 tmpwatch/systemd-tmpfiles 兜底).
     */
    private void cleanupQuietly(String tempDir, String canonical) {
        if (tempDir == null || tempDir.isEmpty()) {
            return;
        }
        try {
            sudo.runAsLogin(SudoCommands.removeTree(tempDir));
        } catch (Exception e) {
            log.warn("[file] 高权限保存后清理临时目录失败 (不影响保存结果): {} — {}",
                    tempDir, e.toString());
        }
    }

    @Override
    public void close() {
        transport.close();
    }
}

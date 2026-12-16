package io.github.alablan.stoneplus.release.placement;

import io.github.alablan.stoneplus.common.util.ShellQuote;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import org.apache.sshd.sftp.client.SftpClient;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * transport 侧 probe 实现 (BA2 从 {@code ReleasePreviewService} 内部类提为顶层, BA3 行执行器
 * RESOLVE 步跨包复用) — 只读四件套: stat+readDir / 限深 find (find 输出 {@code -print}
 * 客户端侧过滤, 规避 GNU/BusyBox 差异) / 单文件 stat (probe 侦察元数据).
 * <p>
 * 同一 transport 上的调用由调用方保证串行 (同身份锁内); transport 用完由调用方 close
 * (一任务一连接红线).
 *
 * @author Yanglf
 */
public final class TransportPlacementProbe implements PlacementProbe {

    private final RemoteFileTransport transport;
    private final Duration timeout;

    public TransportPlacementProbe(RemoteFileTransport transport, Duration timeout) {
        this.transport = transport;
        this.timeout = timeout;
    }

    @Override
    public DirSnapshot statDir(String absPath) {
        try {
            transport.stat(absPath);
        } catch (org.apache.sshd.sftp.common.SftpException e) {
            if (e.getStatus() == org.apache.sshd.sftp.common.SftpConstants.SSH_FX_NO_SUCH_FILE) {
                return DirSnapshot.missing(absPath);
            }
            return DirSnapshot.unreadable(absPath);
        } catch (IOException e) {
            throw new IllegalStateException("stat 失败: " + absPath, e);
        }
        try {
            List<EntryMeta> entries = new ArrayList<>();
            for (SftpClient.DirEntry entry : transport.readDir(absPath)) {
                String name = entry.getFilename();
                if (".".equals(name) || "..".equals(name)) {
                    continue;
                }
                // 仅普通文件进清单 (目录/软链不是落位匹配对象; 软链到文件由执行侧处理)
                if (entry.getAttributes().isRegularFile()) {
                    long mtimeMillis = entry.getAttributes().getModifyTime() == null
                            ? -1L : entry.getAttributes().getModifyTime().toMillis();
                    entries.add(new EntryMeta(name, entry.getAttributes().getSize(), mtimeMillis));
                }
            }
            return DirSnapshot.of(absPath, entries);
        } catch (IOException e) {
            // 存在但读不了 (权限) — 与不存在区分 (DirSnapshot 契约)
            return DirSnapshot.unreadable(absPath);
        }
    }

    @Override
    public List<String> findFiles(String root, int depth) {
        try {
            RemoteFileTransport.ExecResult r = transport.exec(
                    "find " + ShellQuote.quote(root) + " -maxdepth " + depth + " -type f -print", timeout);
            if (!r.exitOk()) {
                return List.of();
            }
            return r.stdout().lines().map(String::trim).filter(s -> !s.isEmpty()).toList();
        } catch (Exception e) {
            return List.of();   // 侦察尽力而为, 不抛
        }
    }

    @Override
    public EntryMeta statFile(String absPath) {
        SftpClient.Attributes attrs;
        try {
            attrs = transport.stat(absPath);
        } catch (org.apache.sshd.sftp.common.SftpException e) {
            return null;   // 不存在 / 无权 — 调用方跳过该条
        } catch (IOException e) {
            return null;   // 传输层异常 — 元数据尽力而为
        }
        if (attrs == null || !attrs.isRegularFile()) {
            return null;
        }
        java.nio.file.attribute.FileTime mtime = attrs.getModifyTime();
        return new EntryMeta(nameOf(absPath), attrs.getSize(),
                mtime == null ? -1L : mtime.toMillis());
    }

    /** 末段名称: /a/b/c → c (与 PlacementResolver.nameOf 同规则, 避免 cross 依赖方向问题) */
    private static String nameOf(String path) {
        String p = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        int idx = p.lastIndexOf('/');
        return idx < 0 ? p : p.substring(idx + 1);
    }
}

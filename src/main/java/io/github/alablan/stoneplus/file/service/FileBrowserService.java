package io.github.alablan.stoneplus.file.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.detect.TextDetector;
import io.github.alablan.stoneplus.file.dto.FileEntry;
import io.github.alablan.stoneplus.file.dto.FileListResponse;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.dto.PreviewResponse;
import io.github.alablan.stoneplus.file.dto.TextKind;
import io.github.alablan.stoneplus.file.elevated.ElevatedLister;
import io.github.alablan.stoneplus.file.elevated.ElevatedListing;
import io.github.alablan.stoneplus.file.elevated.SudoSession;
import io.github.alablan.stoneplus.file.elevated.SudoSessionFactory;
import io.github.alablan.stoneplus.file.io.FileIo;
import io.github.alablan.stoneplus.file.io.FileIoFactory;
import io.github.alablan.stoneplus.file.io.RemoteFileStat;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.sftp.client.SftpClient;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 文件浏览服务 — 列目录 + 文本探测预览/编辑打开 (SPEC_FILE_MANAGEMENT §4.1 / §4.6 / §4.7).
 * <p>
 * 每个请求一个 transport (同步自建连接、跑完即关), 与 systemd status-sync 同形态.
 *
 * <h2>两条通道 (V13.5)</h2>
 * 普通列目录走 SFTP readdir; 高权限列目录走 exec + {@code find -printf} (SFTP 无法提权).
 * <b>高权限列目录仍然按登录用户判定 readable / writable</b>: root 只是让用户"看得见"
 * 那些本来进不去的目录, 不改变"这个账号自己能不能改"这个事实 ——
 * 否则界面上每一行的复制 / 改名 / 删除都会变成"能点但点了报权限不足".
 * 于是"看不见"由开关解决, "动不了"由行内的高权限预览 / 编辑解决, 两件事互不干扰.
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileBrowserService {

    private final RemoteFileTransportFactory transportFactory;
    private final PathGuard pathGuard;
    private final TextDetector textDetector;
    private final StonePlusProperties properties;
    private final FileIoFactory fileIoFactory;
    private final SudoSessionFactory sudoSessionFactory;
    private final ElevatedLister elevatedLister;

    /**
     * 列目录 — 目录优先, 其次按名称; 条目数超上限截断并标记 truncated.
     *
     * @param elevated 高权限列目录 (走 sudo, 能进登录用户读不了的目录);
     *                 权限预判定仍按<b>登录用户</b>口径 (见类注释)
     */
    public FileListResponse list(FileScope scope, String requestedPath, CanonicalPathRef canonicalRef,
                                 boolean elevated) {
        return elevated
                ? listElevated(scope, requestedPath, canonicalRef)
                : listBySftp(scope, requestedPath, canonicalRef);
    }

    /** 普通列目录 — v1 起的 SFTP 路径, 行为未变 */
    private FileListResponse listBySftp(FileScope scope, String requestedPath, CanonicalPathRef canonicalRef) {
        try (RemoteFileTransport transport = transportFactory.open(scope.identity())) {
            String canonical = pathGuard.guard(transport, scope, requestedPath);
            canonicalRef.set(canonical);
            SftpClient.Attributes attrs;
            try {
                attrs = transport.stat(canonical);
            } catch (Exception e) {
                throw FileErrorTranslator.wrap(e, "遍历", transport.username(), canonical);
            }
            if (!attrs.isDirectory()) {
                throw new BusinessException(ResultCode.FILE_PATH_INVALID, "目标路径不是目录: " + canonical);
            }
            java.util.Collection<SftpClient.DirEntry> raw;
            try {
                raw = transport.readDir(canonical);
            } catch (Exception e) {
                throw FileErrorTranslator.wrap(e, "遍历", transport.username(), canonical);
            }

            int limit = properties.getFile().getListEntryLimit();
            List<SftpClient.DirEntry> kept = new ArrayList<>();
            int total = 0;
            for (SftpClient.DirEntry de : raw) {
                String name = de.getFilename();
                if (".".equals(name) || "..".equals(name)) {
                    continue;
                }
                total++;
                if (kept.size() < limit) {
                    kept.add(de);
                }
            }

            // SFTP v3 (OpenSSH) 的 readdir 只带数字 uid/gid, getOwner()/getGroup() 恒空 —
            // 一次 awk 解析 /etc/passwd + /etc/group 把 uid/gid 映射成名字 (任意条目数成本恒定);
            // 同时取登录 uid: "是否属主"必须按 uid 比对, 按名字比对在 v3 下永远 false
            java.util.Set<Integer> uids = new java.util.HashSet<>();
            java.util.Set<Integer> gids = new java.util.HashSet<>();
            for (SftpClient.DirEntry de : kept) {
                uids.add(de.getAttributes().getUserId());
                gids.add(de.getAttributes().getGroupId());
            }
            RemoteFileTransport.IdNames idNames = transport.resolveIdNames(uids, gids, probeTimeout());
            int sessionUid = transport.userId(probeTimeout());

            List<FileEntry> entries = new ArrayList<>(kept.size());
            for (SftpClient.DirEntry de : kept) {
                entries.add(toEntry(transport, canonical, de.getFilename(), de, idNames, sessionUid));
            }
            return buildResponse(scope, canonical, entries, total, false);
        }
    }

    /**
     * 高权限列目录 — exec 通道 + {@code find -printf} (SFTP 无法提权, 详见
     * {@code SudoCommands.listDir} 的注释).
     * <p>
     * 权限预判定: 登录 uid / 主组取自同一条连接的 {@code id -u} / {@code id -gn}
     * (非提权命令, 与普通通道同一口径). <b>ROOT 账号时登录身份就是 root</b>,
     * 此时自然会全判可读可写 —— 那是事实, 不是 bug.
     */
    private FileListResponse listElevated(FileScope scope, String requestedPath, CanonicalPathRef canonicalRef) {
        try (RemoteFileTransport transport = transportFactory.open(scope.identity())) {
            SudoSession sudo = sudoSessionFactory.open(scope, transport);
            String canonical = pathGuard.guardElevated(sudo, scope, requestedPath);
            canonicalRef.set(canonical);

            ElevatedListing.Listing listing;
            try {
                listing = elevatedLister.list(sudo, canonical);
            } catch (BusinessException e) {
                throw e;
            } catch (IOException e) {
                throw FileErrorTranslator.translate(e, "遍历", transport.username(), canonical);
            }

            int sessionUid = transport.userId(probeTimeout());
            String primaryGroup = transport.primaryGroup(probeTimeout());
            boolean isRoot = sessionUid == 0 || (sessionUid < 0 && "root".equals(transport.username()));
            String username = transport.username();

            int limit = properties.getFile().getListEntryLimit();
            List<FileEntry> entries = new ArrayList<>(Math.min(listing.entries().size(), limit));
            for (ElevatedListing.Entry e : listing.entries()) {
                if (entries.size() >= limit) {
                    break;
                }
                RemoteFileStat s = e.stat();
                boolean isOwner = username != null && username.equals(s.owner());
                boolean inGroup = primaryGroup != null && primaryGroup.equals(s.group());
                entries.add(assembleEntry(canonical, e.name(), s, isOwner, inGroup, isRoot));
            }
            return buildResponse(scope, canonical, entries, listing.entries().size(), listing.truncated());
        }
    }

    /**
     * 探测 + 读内容 — 预览与编辑打开共用 (SPEC §4.6 步骤 ②③ / §4.7).
     * <p>
     * V13.5: 通道差异收敛在 {@link FileIo} —— 截断 / 编码 / md5 / 类型判定这一整套
     * 规则对两条通道完全相同, 高权限下"能读"不意味着"可以放松校验".
     *
     * @param editIntent true=编辑打开 (超编辑上限直接拒绝); false=预览 (超预览上限截断)
     * @param elevated   true=以 sudo/root 身份读取
     */
    public PreviewResponse preview(FileScope scope, String requestedPath, boolean editIntent,
                                   CanonicalPathRef canonicalRef, boolean elevated) {
        try (FileIo io = fileIoFactory.open(scope, elevated)) {
            String canonical = io.canonical(requestedPath);
            canonicalRef.set(canonical);
            RemoteFileStat stat = io.stat(canonical);
            long size = stat.size();

            TextDetector.DetectResult det = textDetector.detect(io, canonical, size);
            // §3.1: BINARY 与 UNKNOWN 文案必须分开, 且无"强制编辑"逃生门
            switch (det.kind()) {
                case BINARY -> throw new BusinessException(ResultCode.FILE_NOT_TEXT,
                        "这是二进制文件, 无法在线编辑");
                case UNKNOWN -> throw new BusinessException(ResultCode.FILE_TYPE_UNDETECTED,
                        "无法判断此文件是否为文本文件, 已阻止编辑以避免损坏");
                case TEXT -> { /* 放行 */ }
            }

            long editLimit = properties.getFile().getMaxEditBytes();
            long previewLimit = properties.getFile().getMaxPreviewBytes();
            if (editIntent && det.tooLarge()) {
                throw new BusinessException(ResultCode.FILE_TOO_LARGE,
                        "文件过大 (" + humanBytes(size) + ", 上限 " + humanBytes(editLimit) + "), 请下载后本地编辑");
            }
            long limit = editIntent ? editLimit : previewLimit;

            byte[] content = io.readPrefix(canonical, (int) Math.min(limit + 1, Integer.MAX_VALUE));
            boolean truncated = false;
            if (content.length > limit) {
                truncated = true;
                byte[] cut = new byte[(int) limit];
                System.arraycopy(content, 0, cut, 0, (int) limit);
                content = cut;
            }

            // md5 只有两个用途: ① 编辑 CAS 的基线 (intent=edit, 超编辑上限根本进不来)
            // ② 小文件给 UI 展示. 大文件一律不算 —— md5sum 是远端全文件扫描,
            //    一个 10GB 日志每次点预览都算一次等于把远端当校和机用,
            //    而只读预览 (truncated=true 必然只读) 根本用不上它.
            // null 在前端展示为 "—"; 编辑链路不受影响 (size <= editLimit 必有 md5).
            String md5 = (editIntent || size <= editLimit) ? io.md5(canonical) : null;

            return new PreviewResponse(TextKind.TEXT, det.encoding(), detectLineEnding(content),
                    size, md5, decode(content, det.encoding()), truncated);
        }
    }

    // ============== 内部 ==============

    /**
     * 条目装配 + 排序 + 截断 (两条通道共用).
     *
     * @param keptUnsorted   已经按上限裁剪过的条目 (顺序 = 远端返回顺序)
     * @param total          远端遍历到的条目总数 (可能远大于 keptUnsorted)
     * @param upstreamTruncated 上游已经截断 (高权限通道的字节上限命中时 true)
     */
    private FileListResponse buildResponse(FileScope scope, String canonical, List<FileEntry> keptUnsorted,
                                           int total, boolean upstreamTruncated) {
        int limit = properties.getFile().getListEntryLimit();
        List<FileEntry> kept = new ArrayList<>(keptUnsorted);
        kept.sort(Comparator
                .comparing((FileEntry e) -> !e.directory())
                .thenComparing(FileEntry::name, String.CASE_INSENSITIVE_ORDER));
        boolean truncated = upstreamTruncated || total > kept.size();
        // SPEC §11.1.2: truncated 时给用户"全量至少 ≥ 上限"的提示, 引导用终端
        int estimatedTotal = truncated ? Math.max(total, limit) : total;
        return new FileListResponse(scope.root(), scope.allowEscape(),
                breadcrumbs(canonical), kept, total, truncated, estimatedTotal);
    }

    /**
     * DirEntry → 出参条目.
     * <p>
     * 属主/组名: SFTP v3 (OpenSSH) 只有数字 uid/gid — 优先用协议自带名字 (v4 服务器),
     * 空时查 {@code idNames} 映射; 名字也查不到回退显示数字 (对齐 {@code ls -n} 语义, 不装瞎).
     * <p>
     * 权限近似预判定 (不考虑 ACL): <b>属主按 uid 比对</b> (v3 下名字恒空, 按名字比对永远 false —
     * 会使非 root 登录一律按 other 位判定, 可写文件被误置灰); 主组按名字比对; root 按 uid=0 特判
     * (root 读写无视 9 位权限位, 不判会误置灰).
     */
    private FileEntry toEntry(RemoteFileTransport transport, String parent, String name,
                              SftpClient.DirEntry de, RemoteFileTransport.IdNames idNames, int sessionUid) {
        SftpClient.Attributes a = de.getAttributes();
        boolean symlink = a.isSymbolicLink();
        boolean dir = !symlink && a.isDirectory();

        int uid = a.getUserId();
        int gid = a.getGroupId();
        // 标志位缺失时 getUserId() 默认返 0 — 不检查会把"未知属主"误判成 root 名下
        boolean hasUid = a.getFlags().contains(SftpClient.Attribute.UidGid);
        boolean hasGid = a.getFlags().contains(SftpClient.Attribute.UidGid);
        String owner = a.getOwner();
        if (owner == null || owner.isBlank()) {
            owner = hasUid
                    ? idNames.users().getOrDefault(uid, String.valueOf(uid))
                    : "";
        }
        String group = a.getGroup();
        if (group == null || group.isBlank()) {
            group = hasGid
                    ? idNames.groups().getOrDefault(gid, String.valueOf(gid))
                    : "";
        }

        boolean isOwner = sessionUid >= 0 && hasUid
                ? uid == sessionUid
                : (transport.username() != null && transport.username().equals(owner));
        String primaryGroup = transport.primaryGroup(probeTimeout());
        boolean inGroup = primaryGroup != null && primaryGroup.equals(group);
        boolean isRoot = sessionUid == 0 || (sessionUid < 0 && "root".equals(transport.username()));

        RemoteFileStat stat = new RemoteFileStat(a.isRegularFile(), dir, symlink, a.getSize(),
                owner, group, a.getModifyTime() == null ? null : a.getModifyTime().toInstant(),
                PosixPermissions.permBits(a.getPermissions()));
        return assembleEntry(parent, name, stat, isOwner, inGroup, isRoot);
    }

    /**
     * 两条通道共用的条目装配 — 只负责把 {@link RemoteFileStat} + 权限判定结果变成出参.
     * <p>
     * 单点的意义: "同一个文件在开不开高权限时长得不一样"是这类改造最容易出的偏差,
     * 类型字符 / 权限字符串 / readable 的算法只留一份就没有漂移空间.
     */
    private FileEntry assembleEntry(String parent, String name, RemoteFileStat s,
                                    boolean isOwner, boolean inGroup, boolean isRoot) {
        int permBits = s.permBits();
        char typeChar = s.directory() ? 'd' : (s.symbolicLink() ? 'l' : '-');
        int triple = PosixPermissions.effectiveTriple(permBits, isOwner, inGroup, isRoot);
        return new FileEntry(
                name,
                joinPath(parent, name),
                s.directory(),
                s.symbolicLink(),
                s.size(),
                PosixPermissions.toDisplay(typeChar, permBits),
                permBits,
                s.owner() == null ? "" : s.owner(),
                s.group() == null ? "" : s.group(),
                s.modifyTime(),
                PosixPermissions.canRead(triple),
                PosixPermissions.canWrite(triple));
    }

    /** 目录优先拼接 (canonical 无尾部斜杠) */
    static String joinPath(String parent, String name) {
        if (parent.endsWith("/")) {
            return parent + name;
        }
        return parent + "/" + name;
    }

    /** 逐级面包屑路径: / , /opt , /opt/app ... */
    static List<String> breadcrumbs(String canonical) {
        List<String> crumbs = new ArrayList<>();
        crumbs.add("/");
        if (canonical.equals("/")) {
            return crumbs;
        }
        String[] parts = canonical.substring(1).split("/", -1);
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            sb.append('/').append(part);
            crumbs.add(sb.toString());
        }
        return crumbs;
    }

    private String detectLineEnding(byte[] content) {
        for (int i = 0; i < content.length; i++) {
            if (content[i] == '\r') {
                return "CRLF";
            }
            if (content[i] == '\n') {
                return "LF";
            }
        }
        return "LF";
    }

    /** 按探测编码解码; 编码未知 / 不受 JVM 支持时退 UTF-8 (前端会明示"编码未识别") */
    private String decode(byte[] content, String encoding) {
        if (encoding == null) {
            return new String(content, StandardCharsets.UTF_8);
        }
        try {
            return new String(content, Charset.forName(encoding));
        } catch (Exception e) {
            log.debug("[file] 编码 {} 不受支持, 退 UTF-8", encoding);
            return new String(content, StandardCharsets.UTF_8);
        }
    }

    private String humanBytes(long bytes) {
        if (bytes >= 1024 * 1024) {
            return String.format("%.1f MB", bytes / 1024.0 / 1024.0);
        }
        return String.format("%.1f KB", bytes / 1024.0);
    }

    private Duration probeTimeout() {
        return properties.getFile().getProbeTimeout();
    }
}

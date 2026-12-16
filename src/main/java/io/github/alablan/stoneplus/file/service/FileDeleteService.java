package io.github.alablan.stoneplus.file.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.dto.DeleteFailure;
import io.github.alablan.stoneplus.file.dto.DeleteItem;
import io.github.alablan.stoneplus.file.dto.DeletePreviewResponse;
import io.github.alablan.stoneplus.file.dto.DeleteResult;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.common.SftpException;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 递归删除 — 两阶段: 预览清单 + 执行 (SPEC_FILE_MANAGEMENT §4.8).
 * <p>
 * 四个钉死的设计点:
 * <ol>
 *     <li>清单只用于展示, <b>执行必须重新遍历并逐条校验</b> — 预览到确认之间
 *         软链可能被替换 (TOCTOU), 把前端清单当执行计划 = 把路径合法性校验交给客户端</li>
 *     <li>遍历上限 条目数/时间 双闸, 命中则 scanLimitHit=true — 文案必须诚实说"未完全统计"</li>
 *     <li>执行时总数超上限直接拒绝 — 引导走终端, 避免 HTTP 请求挂几分钟</li>
 *     <li>单条失败不中止, 删完汇总 — 中止会留半删状态, 而半删状态用户无法二次清理</li>
 * </ol>
 * 顺序: 深度优先后序 (先文件后目录最后根), 天然可按顺序执行.
 *
 * @author Yanglf
 */
@Slf4j
@Service
public class FileDeleteService {

    private static final String DELETE_CONFIRM_WORD = "删除";

    private final RemoteFileTransportFactory transportFactory;
    private final PathGuard pathGuard;
    private final StonePlusProperties properties;

    public FileDeleteService(RemoteFileTransportFactory transportFactory,
                             PathGuard pathGuard,
                             StonePlusProperties properties) {
        this.transportFactory = transportFactory;
        this.pathGuard = pathGuard;
        this.properties = properties;
    }

    /**
     * 阶段一: 预览清单 (只展示, 不参与执行).
     */
    public DeletePreviewResponse preview(FileScope scope, String requestedPath, CanonicalPathRef canonicalRef) {
        try (RemoteFileTransport transport = transportFactory.open(scope.identity())) {
            String canonical = pathGuard.guard(transport, scope, requestedPath);
            canonicalRef.set(canonical);
            ScanResult scan = scan(transport, scope, canonical);
            int displayLimit = properties.getFile().getDeletePreviewItems();
            List<DeleteItem> shown = scan.items().subList(0, Math.min(displayLimit, scan.items().size()));
            return new DeletePreviewResponse(shown, scan.totalCount(),
                    scan.totalCount() > shown.size(), scan.hitLimit());
        }
    }

    /**
     * 阶段二: 执行 — 重新遍历 + 逐条校验 + 后序删除 + 汇总失败.
     */
    public DeleteResult delete(FileScope scope, String requestedPath, String confirm, CanonicalPathRef canonicalRef) {
        if (!DELETE_CONFIRM_WORD.equals(confirm)) {
            throw new BusinessException(ResultCode.FILE_CONFIRM_REQUIRED,
                    "删除确认词不正确 (需要输入「" + DELETE_CONFIRM_WORD + "」)");
        }
        try (RemoteFileTransport transport = transportFactory.open(scope.identity())) {
            String canonical = pathGuard.guard(transport, scope, requestedPath);
            canonicalRef.set(canonical);
            // ② 重新遍历 — 不复用预览结果 (防 TOCTOU)
            ScanResult scan = scan(transport, scope, canonical);
            if (scan.hitLimit()) {
                throw new BusinessException(ResultCode.FILE_DELETE_TOO_MANY,
                        "待删条目超过上限 (" + properties.getFile().getDeleteMaxItems() + " 项或 "
                                + properties.getFile().getDeleteScanTimeLimit().getSeconds() + "s 未遍历完), 请通过终端处理");
            }

            int deleted = 0;
            List<DeleteFailure> failures = new ArrayList<>();
            for (DeleteItem item : scan.items()) {
                // 逐条轻量校验: 路径必须仍在 scope 内 (服务端构造路径的前缀断言)
                pathGuard.assertWithinScope(scope, item.path());
                try {
                    if (item.directory()) {
                        // 目录在扫描后可能被换成软链 — lstat 复核: 软链按文件删, 防误闯越界目录
                        SftpClient.Attributes attrs = transport.lstat(item.path());
                        if (attrs.isSymbolicLink() || !attrs.isDirectory()) {
                            transport.remove(item.path());
                        } else {
                            transport.rmdir(item.path());
                        }
                    } else {
                        transport.remove(item.path());
                    }
                    deleted++;
                } catch (SftpException e) {
                    failures.add(new DeleteFailure(item.path(),
                            FileErrorTranslator.message("删除", transport.username(), item.path(),
                                    FileErrorTranslator.describe(e.getStatus()), e.getStatus())));
                } catch (IOException e) {
                    // P1-2 (Review §): 走 FileErrorTranslator 统一三要素文案, 不再手写
                    failures.add(new DeleteFailure(item.path(),
                            FileErrorTranslator.translate(e, "删除", transport.username(), item.path()).getMessage()));
                }
            }
            log.info("[file] 删除完成: {} 成功 / {} 失败 ({}@{} path={})",
                    deleted, failures.size(), transport.username(), scope.identity().ip(), canonical);
            return new DeleteResult(deleted, failures.size(), failures);
        }
    }

    // ============== 遍历 ==============

    /**
     * 深度优先后序遍历 — 先文件后目录最后根, 结果顺序即安全删除顺序.
     * 软链不跟随 (作为条目本身记录); 上限 条目数 / 时间 任一命中即停.
     * <p>
     * 根路径先 lstat 判型: 根是普通文件 / 软链时直接作为单条目清单返回 —
     * 不判型直接 readDir, 单文件删除 (最高频操作) 会因服务器拒绝 OPENDIR 而
     * SSH_FX_FAILURE 整单失败. TOCTOU 语义不变: 执行阶段仍重新遍历 + 逐条校验.
     */
    private ScanResult scan(RemoteFileTransport transport, FileScope scope, String canonicalRoot) {
        // ① 根判型 — lstat 不跟随软链, 软链根按文件 (链接本身) 删
        SftpClient.Attributes rootAttrs;
        try {
            rootAttrs = transport.lstat(canonicalRoot);
        } catch (Exception e) {
            throw FileErrorTranslator.wrap(e, "删除", transport.username(), canonicalRoot);
        }
        boolean rootIsDir = !rootAttrs.isSymbolicLink() && rootAttrs.isDirectory();

        // ② 单文件 / 软链根: 清单就是它自己
        if (!rootIsDir) {
            List<DeleteItem> single = List.of(
                    new DeleteItem(canonicalRoot, false, rootAttrs.getSize(), 0));
            return new ScanResult(single, 1, false);
        }

        // ③ 目录根: 深度优先后序遍历
        int maxItems = properties.getFile().getDeleteMaxItems();
        Instant deadline = Instant.now().plus(properties.getFile().getDeleteScanTimeLimit());
        List<DeleteItem> items = new ArrayList<>();
        boolean hit = !scanDir(transport, scope, canonicalRoot, 0, items, maxItems, deadline);
        return new ScanResult(items, items.size(), hit);
    }

    private record ScanResult(List<DeleteItem> items, int totalCount, boolean hitLimit) {
    }

    /**
     * @return false = 命中上限 (调用方沿调用链短路); true = 该子树完整遍历
     */
    private boolean scanDir(RemoteFileTransport transport, FileScope scope, String dir,
                            int depth, List<DeleteItem> items, int maxItems, Instant deadline) {
        if (items.size() >= maxItems || Instant.now().isAfter(deadline)) {
            return false;
        }
        java.util.Collection<SftpClient.DirEntry> entries;
        try {
            entries = transport.readDir(dir);
        } catch (Exception e) {
            throw FileErrorTranslator.wrap(e, "遍历", transport.username(), dir);
        }
        List<String> childDirs = new ArrayList<>();
        for (SftpClient.DirEntry de : entries) {
            String name = de.getFilename();
            if (".".equals(name) || "..".equals(name)) {
                continue;
            }
            if (items.size() >= maxItems || Instant.now().isAfter(deadline)) {
                return false;
            }
            String childPath = FileBrowserService.joinPath(dir, name);
            SftpClient.Attributes a = de.getAttributes();
            boolean symlink = a.isSymbolicLink();
            boolean isDir = !symlink && a.isDirectory();
            if (isDir) {
                childDirs.add(childPath);
            } else {
                // 文件与软链: 软链不跟随, 作为条目本身记录
                items.add(new DeleteItem(childPath, false, a.getSize(), depth));
            }
        }
        for (String childDir : childDirs) {
            if (!scanDir(transport, scope, childDir, depth + 1, items, maxItems, deadline)) {
                return false;
            }
            if (items.size() >= maxItems || Instant.now().isAfter(deadline)) {
                return false;
            }
        }
        // 后序: 子树全部记录后再记录目录自身
        items.add(new DeleteItem(dir, true, 0, depth));
        return true;
    }
}

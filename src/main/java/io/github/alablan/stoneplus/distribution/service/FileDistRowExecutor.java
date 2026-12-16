package io.github.alablan.stoneplus.distribution.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.ShellQuote;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.distribution.entity.FileDistItem;
import io.github.alablan.stoneplus.distribution.enums.FileDistErrorCategory;
import io.github.alablan.stoneplus.distribution.enums.FileDistExistPolicy;
import io.github.alablan.stoneplus.distribution.enums.FileDistItemStatus;
import io.github.alablan.stoneplus.distribution.enums.FileDistSrcLocation;
import io.github.alablan.stoneplus.distribution.enums.FileDistSrcType;
import io.github.alablan.stoneplus.distribution.enums.FileDistStage;
import io.github.alablan.stoneplus.distribution.mapper.FileDistItemMapper;
import io.github.alablan.stoneplus.distribution.support.DistCommandLog;
import io.github.alablan.stoneplus.distribution.support.FileDistPaths;
import io.github.alablan.stoneplus.distribution.support.FileDistTimeBudget;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.sftp.client.SftpClient;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * 单行状态机执行器 (SPEC_FILE_DISTRIBUTION §4).
 * <p>
 * 状态机 (按源位置 × 源类型分叉): RECHECK → (PACK) → SOURCE_MD5 → SKIP_CHECK →
 * MKDIR → PRE_SHELL → TRANSFER → VERIFY → BACKUP → MOVE/UNPACK → POST_SHELL.
 * <p>
 * 关键约束的落点:
 * <ul>
 *     <li><b>临时名 + 校验后落位</b> — 传输写 {@code .stoneplus-dist-tmp} /
 *     临时 tar, VERIFY 通过后才 mv/解包落位, post 命令永远看不到半截文件 (§0.5);</li>
 *     <li><b>BACKUP 在 VERIFY 之后</b> — 没传成绝不覆盖, 也不白备份 (§0.5);</li>
 *     <li><b>md5 是成功判据</b> (§0.4) — 远端源两侧 md5sum; 本机源 MessageDigest
 *     随流算 (不跑远端命令), 不一致即失败并清理临时文件;</li>
 *     <li><b>命令日志行终态一次性写</b> (§4.1) — 内存累积, 终态 UPDATE 一并落库;
 *     打包/md5 按源去重执行, 其命令日志记在触发计算的那一行 (组内其余行复用结果);</li>
 *     <li><b>进度节流回写</b> — TRANSFER 中 时间+字节 双阈值才 UPDATE (§4);</li>
 *     <li><b>单写者</b> — 本类是行状态的唯一写者 (取消路径只翻 DB 里 PENDING 的行),
 *     无乐观锁需求.</li>
 * </ul>
 * <p>
 * 超时模型: 行级超时在阶段边界与传输循环内自查 (超了抛 RowFail(TIMEOUT)),
 * 不依赖线程 interrupt — MINA 阻塞等待在 JDK 21 上的 interrupt 行为不可靠
 * (§0.11 钉死坑的同族问题); 超时行的底层传输若仍卡在 TCP 层, 由 NIO2 的
 * 写超时/连接超时自然解套, 不做暴力 thread stop.
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class FileDistRowExecutor {

    private static final int SFTP_BUFFER_SIZE = 32 * 1024;
    private static final int COPY_BUFFER_SIZE = 64 * 1024;

    private final FileDistItemMapper itemMapper;
    private final RemoteFileTransportFactory transportFactory;
    private final HostMapper hostMapper;
    private final HostAccountMapper accountMapper;
    private final StonePlusProperties properties;

    public FileDistRowExecutor(FileDistItemMapper itemMapper, RemoteFileTransportFactory transportFactory,
                               HostMapper hostMapper, HostAccountMapper accountMapper,
                               StonePlusProperties properties) {
        this.itemMapper = itemMapper;
        this.transportFactory = transportFactory;
        this.hostMapper = hostMapper;
        this.accountMapper = accountMapper;
        this.properties = properties;
    }

    /** 行级失败 — category/文案给用户, stage 落 fail_stage (二期行级重试的依据) */
    static final class RowFail extends RuntimeException {
        private final FileDistStage stage;
        private final FileDistErrorCategory category;

        RowFail(FileDistStage stage, FileDistErrorCategory category, String message) {
            super(message);
            this.stage = stage;
            this.category = category;
        }

        FileDistStage stage() {
            return stage;
        }

        FileDistErrorCategory category() {
            return category;
        }
    }

    /** 取消 — 与失败分开: 行状态写 CANCELLED 而非 FAILED */
    private static final class RowCancelled extends RuntimeException {
    }

    /** 传输结果: 字节数 + 本机源随流算出的 md5 (远端源为 null) */
    private record TransferResult(long bytes, String localMd5) {
    }

    public void run(FileDistItem item, FileDistRunContext ctx) {
        long startMs = System.currentTimeMillis();
        long rowDeadline = rowDeadlineOf(item, startMs, ctx);
        DistCommandLog logs = new DistCommandLog();
        RemoteFileTransport srcT = null;
        RemoteFileTransport dstT = null;
        String tmpPath = null;
        String stagingPath = null;
        FileDistStage currentStage = FileDistStage.RECHECK;

        item.setStatus(FileDistItemStatus.RUNNING);
        item.setBytesTransferred(0L);
        try {
            // ---- RECHECK: 执行期复核 (导入→执行之间主机/账号可能被禁用) ----
            currentStage = FileDistStage.RECHECK;
            stage(item, currentStage);
            recheck(item);

            // ---- 源侧准备: md5 / 大小 (远端目录模式先打包, 任务内去重) ----
            String srcMd5 = null;
            String remoteReadPath = item.getSrcPath();
            if (item.getSrcLocation() == FileDistSrcLocation.REMOTE) {
                if (item.getSrcType() == FileDistSrcType.DIR) {
                    currentStage = FileDistStage.PACK;
                    stage(item, currentStage);
                    FileDistRunContext.PackInfo pack = packFor(item, ctx, logs);
                    remoteReadPath = pack.tarPath();
                    srcMd5 = pack.md5();
                    item.setSrcFileSize(pack.size());
                } else {
                    FileDistRunContext.SourceInfo si = sourceInfoFor(item, ctx, logs);
                    srcMd5 = si.md5();
                    item.setSrcFileSize(si.size());
                }
                item.setSrcMd5(srcMd5);
                saveItem(item);
                // 实测尺寸落库后重算 deadline 并取 max (只延不缩) — 防"预检后源文件变大"
                // 把行掐死在传输中段; 小文件不受影响 (基本值 floor, 重算结果不变)
                rowDeadline = Math.max(rowDeadline, rowDeadlineOf(item, startMs, ctx));
                checkDeadline(rowDeadline, currentStage);
                checkCancel(ctx);
                srcT = openTransport(item, true, currentStage);
            }

            // ---- SKIP_CHECK: 目标实时 stat, SKIP 策略命中 → 行 SKIPPED (不跑 backup/mkdir/pre/post) ----
            currentStage = FileDistStage.SKIP_CHECK;
            stage(item, currentStage);
            dstT = openTransport(item, false, currentStage);
            // 统一路径语义 (2026-10-16): 两种模式 dst_path 都 = 目标父目录,
            // 最终落位 = {dst_path}/{目标名称 || 源名称} — 文件模式获得改名能力,
            // 消除"文件写全路径 / 目录写父目录"的语义分裂 (用户连续两次被绕的根源)
            String dstParent = item.getDstPath();
            String targetPath = targetPathOf(item);
            boolean targetExists = statExists(dstT, targetPath, item);
            if (targetExists) {
                item.setDstExists(true);
                if (item.getExistPolicy() == FileDistExistPolicy.SKIP) {
                    item.setStatus(FileDistItemStatus.SKIPPED);
                    return;
                }
            }

            // ---- MKDIR: 目标父目录按需 mkdir -p (pre 命令很可能要操作目标目录) ----
            currentStage = FileDistStage.MKDIR;
            stage(item, currentStage);
            ensureParent(dstT, dstParent, item, logs, rowDeadline);

            // ---- PRE_SHELL ----
            currentStage = FileDistStage.PRE_SHELL;
            stage(item, currentStage);
            if (item.getPreCommand() != null && !item.getPreCommand().isBlank()) {
                execLogged(dstT, item.getPreCommand(), remaining(rowDeadline), currentStage, logs,
                        DistCommandLog.SOURCE_USER, FileDistErrorCategory.PRE_FAILED);
            }
            checkDeadline(rowDeadline, currentStage);
            checkCancel(ctx);

            // ---- TRANSFER: 源读流 → 目标写临时名; 进度节流回写 ----
            currentStage = FileDistStage.TRANSFER;
            stage(item, currentStage);
            // 文件临时名必须与最终文件同目录 (mv -f 原子落位依赖同文件系统) — 目标路径语义统一后取 targetPath
            tmpPath = item.getSrcType() == FileDistSrcType.FILE
                    ? FileDistPaths.tmpPath(targetPath)
                    : FileDistPaths.tmpPackPath(dstParent, item.getTaskId(), item.getRowNum());
            TransferResult tr = transfer(item, ctx, srcT, dstT, remoteReadPath, tmpPath, rowDeadline, logs);
            item.setBytesTransferred(tr.bytes());
            checkDeadline(rowDeadline, currentStage);

            // ---- VERIFY: 目标侧 md5 必须等于源侧 (§0.4 成功判据) ----
            currentStage = FileDistStage.VERIFY;
            stage(item, currentStage);
            String dstMd5 = remoteMd5(dstT, tmpPath, tr.bytes(), currentStage, logs);
            item.setDstMd5(dstMd5);
            if (dstMd5 == null) {
                throw new RowFail(currentStage, FileDistErrorCategory.TARGET_READ,
                        "无法计算目标侧校验值 (md5sum 不可用或读取失败), 临时文件已清理, 目标原文件未动");
            }
            String expectedMd5 = srcMd5 != null ? srcMd5 : tr.localMd5();
            if (expectedMd5 == null) {
                throw new RowFail(currentStage, FileDistErrorCategory.SOURCE_READ,
                        "无法获得源侧校验值, 无法确认传输完整性, 临时文件已清理, 目标原文件未动");
            }
            if (!expectedMd5.equalsIgnoreCase(dstMd5)) {
                throw new RowFail(currentStage, FileDistErrorCategory.VERIFY_MISMATCH,
                        "传输完成但校验不符 (源 " + expectedMd5 + " / 目标 " + dstMd5 + "),"
                                + " 临时文件已清理, 目标原文件未动");
            }

            // ---- BACKUP: 已存在 + 备份后覆盖 (文件 cp -p 保留属主 / 目录 mv 改名零拷贝) ----
            if (targetExists && item.getExistPolicy() == FileDistExistPolicy.BACKUP_OVERWRITE) {
                currentStage = FileDistStage.BACKUP;
                stage(item, currentStage);
                String backup = FileDistPaths.backupPath(targetPath, Instant.now(),
                        properties.getFileDist().getBackupTimestampZone());
                String cmd = (item.getSrcType() == FileDistSrcType.FILE ? "cp -p -- " : "mv -- ")
                        + ShellQuote.quote(targetPath) + " " + ShellQuote.quote(backup);
                execLogged(dstT, cmd, remaining(rowDeadline), currentStage, logs,
                        DistCommandLog.SOURCE_PLATFORM, FileDistErrorCategory.BACKUP_FAILED);
                item.setBackupPath(backup);
            }
            checkDeadline(rowDeadline, currentStage);

            // ---- MOVE / UNPACK: 校验通过才落位 ----
            if (item.getSrcType() == FileDistSrcType.FILE) {
                currentStage = FileDistStage.MOVE;
                stage(item, currentStage);
                execLogged(dstT, "mv -f -- " + ShellQuote.quote(tmpPath) + " " + ShellQuote.quote(targetPath),
                        remaining(rowDeadline), currentStage, logs,
                        DistCommandLog.SOURCE_PLATFORM, FileDistErrorCategory.MOVE_FAILED);
                tmpPath = null;
            } else {
                currentStage = FileDistStage.UNPACK;
                stage(item, currentStage);
                // 解包进暂存目录再整体落位 (2026-10-16 修复): 直接解包到 dstParent 时,
                // 解出目录 {dstParent}/{源目录名} 会与源目录同路径 (同主机同父目录自复制
                // 场景), tar 解包覆盖源目录后 mv 改名 = "移动"而非"复制"。暂存隔离后
                // 源目录永不触碰; 暂存在 dstParent 下 → mv 同文件系统原子落位。
                stagingPath = FileDistPaths.unpackStagingPath(dstParent, item.getTaskId(), item.getRowNum());
                execLogged(dstT, "mkdir -p -- " + ShellQuote.quote(stagingPath),
                        remaining(rowDeadline), currentStage, logs,
                        DistCommandLog.SOURCE_PLATFORM, FileDistErrorCategory.UNPACK_FAILED);
                execLogged(dstT, "tar -xf " + ShellQuote.quote(tmpPath) + " -C " + ShellQuote.quote(stagingPath),
                        remaining(rowDeadline), currentStage, logs,
                        DistCommandLog.SOURCE_PLATFORM, FileDistErrorCategory.UNPACK_FAILED);
                String unpackedPath = FileDistPaths.joinPath(stagingPath, FileDistPaths.nameOf(item.getSrcPath()));
                execLogged(dstT, "mv -- " + ShellQuote.quote(unpackedPath) + " " + ShellQuote.quote(targetPath),
                        remaining(rowDeadline), currentStage, logs,
                        DistCommandLog.SOURCE_PLATFORM, FileDistErrorCategory.UNPACK_FAILED);
                // 清理目标侧临时 tar + 暂存目录 (平台标记文件, 尽力清理, 失败不影响行结果)
                cleanupRemoteQuietly(dstT, tmpPath);
                cleanupRemoteTreeQuietly(dstT, stagingPath);
                stagingPath = null;
                tmpPath = null;
            }
            checkDeadline(rowDeadline, currentStage);

            // ---- POST_SHELL: 失败 = 行失败但标注"文件已落位" (dst_md5 已落库, §0.6) ----
            currentStage = FileDistStage.POST_SHELL;
            stage(item, currentStage);
            if (item.getPostCommand() != null && !item.getPostCommand().isBlank()) {
                try {
                    execLogged(dstT, item.getPostCommand(), remaining(rowDeadline), currentStage, logs,
                            DistCommandLog.SOURCE_USER, FileDistErrorCategory.POST_FAILED);
                } catch (RowFail e) {
                    throw new RowFail(e.stage(), e.category(),
                            "文件已落位成功 (校验一致), 但传输后命令执行失败: " + e.getMessage());
                }
            }

            item.setStatus(FileDistItemStatus.SUCCESS);
        } catch (RowCancelled e) {
            item.setStatus(FileDistItemStatus.CANCELLED);
            // 取消同样清残留 (SPEC: 取消路径 finally 清理) — 之前只清了失败路径
            cleanupTargetResidue(dstT, tmpPath, stagingPath);
        } catch (RowFail e) {
            item.setStatus(FileDistItemStatus.FAILED);
            item.setFailStage(e.stage());
            item.setErrorCategory(e.category());
            item.setErrorMessage(truncate(e.getMessage(), 1000));
            cleanupTargetResidue(dstT, tmpPath, stagingPath);
        } catch (Exception e) {
            log.error("[file-dist] 行执行未预期异常: taskId={}, rowNum={}", item.getTaskId(), item.getRowNum(), e);
            item.setStatus(FileDistItemStatus.FAILED);
            item.setFailStage(currentStage);
            item.setErrorCategory(FileDistErrorCategory.INTERNAL);
            item.setErrorMessage(truncate("分发过程出现未预期错误: " + rootMessage(e), 1000));
            cleanupTargetResidue(dstT, tmpPath, stagingPath);
        } finally {
            if (srcT != null) {
                srcT.close();
            }
            if (dstT != null) {
                dstT.close();
            }
            item.setDurationMs(System.currentTimeMillis() - startMs);
            item.setCommandLog(logs.toJson());
            itemMapper.updateById(item);
        }
    }

    // ============== 阶段实现 ==============

    /** 执行期复核: 主机/账号状态重查 DB (快速失败, 文案说清哪一侧被动了) */
    private void recheck(FileDistItem item) {
        Host dstHost = hostMapper.selectById(item.getDstHostId());
        if (dstHost == null || dstHost.getStatus() == HostStatus.DISABLED) {
            throw new RowFail(FileDistStage.RECHECK, FileDistErrorCategory.TARGET_CONNECT,
                    "目标主机 " + item.getDstIp() + " 已被禁用或已删除, 无法分发");
        }
        HostAccount dstAccount = accountMapper.selectById(item.getDstAccountId());
        if (dstAccount == null) {
            throw new RowFail(FileDistStage.RECHECK, FileDistErrorCategory.TARGET_AUTH,
                    "目标账号 " + item.getDstUsername() + "@" + item.getDstIp() + " 已被删除, 无法分发");
        }
        if (item.getSrcLocation() == FileDistSrcLocation.REMOTE) {
            Host srcHost = hostMapper.selectById(item.getSrcHostId());
            if (srcHost == null || srcHost.getStatus() == HostStatus.DISABLED) {
                throw new RowFail(FileDistStage.RECHECK, FileDistErrorCategory.SOURCE_CONNECT,
                        "源主机 " + item.getSrcIp() + " 已被禁用或已删除, 无法读取源文件");
            }
            HostAccount srcAccount = accountMapper.selectById(item.getSrcAccountId());
            if (srcAccount == null) {
                throw new RowFail(FileDistStage.RECHECK, FileDistErrorCategory.SOURCE_AUTH,
                        "源账号 " + item.getSrcUsername() + "@" + item.getSrcIp() + " 已被删除, 无法读取源文件");
            }
        }
    }

    /** 远端源文件 md5 + 大小 — 按 (主机, 账号, 路径) 任务内缓存, 组内只算一次 */
    private FileDistRunContext.SourceInfo sourceInfoFor(FileDistItem item, FileDistRunContext ctx,
                                                        DistCommandLog logs) {
        String key = FileDistRunContext.sourceKey(item.getSrcHostId(), item.getSrcAccountId(), item.getSrcPath());
        CompletableFuture<FileDistRunContext.SourceInfo> future =
                ctx.sourceCache.computeIfAbsent(key, k -> computeSourceInfo(item, logs));
        try {
            return future.join();
        } catch (RuntimeException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof RowFail rf) {
                throw rf;
            }
            throw new RowFail(FileDistStage.SOURCE_MD5, FileDistErrorCategory.SOURCE_READ,
                    "源文件校验值获取失败: " + rootMessage(cause));
        }
    }

    private CompletableFuture<FileDistRunContext.SourceInfo> computeSourceInfo(FileDistItem item, DistCommandLog logs) {
        CompletableFuture<FileDistRunContext.SourceInfo> future = new CompletableFuture<>();
        try (RemoteFileTransport t = transportFactory.open(new HostIdentity(item.getSrcIp(), item.getSrcUsername()))) {
            // 先 stat 后 md5: md5 超时按文件大小计价 (调换顺序不影响失败语义, stat 失败同归 SOURCE_READ)
            SftpClient.Attributes attrs = t.stat(item.getSrcPath());
            String md5 = remoteMd5(t, item.getSrcPath(), attrs.getSize(), FileDistStage.SOURCE_MD5, logs);
            if (md5 == null) {
                future.completeExceptionally(new RowFail(FileDistStage.SOURCE_MD5, FileDistErrorCategory.SOURCE_READ,
                        "无法计算源文件 " + item.getSrcPath() + " 的校验值 (md5sum 不可用或无读权限)"));
                return future;
            }
            future.complete(new FileDistRunContext.SourceInfo(md5, attrs.getSize()));
        } catch (BusinessException e) {
            boolean auth = e.getResultCode() == ResultCode.HOST_AUTH_FAILED;
            future.completeExceptionally(new RowFail(FileDistStage.SOURCE_MD5,
                    auth ? FileDistErrorCategory.SOURCE_AUTH : FileDistErrorCategory.SOURCE_CONNECT,
                    "源主机 " + item.getSrcIp() + (auth ? " 账号认证失败" : " 连接失败") + ": " + e.getMessage()));
        } catch (Exception e) {
            future.completeExceptionally(new RowFail(FileDistStage.SOURCE_MD5, FileDistErrorCategory.SOURCE_READ,
                    "源文件信息获取失败: " + rootMessage(e)));
        }
        return future;
    }

    /**
     * 远端目录打包 — 按 (主机, 账号, 源目录) 任务内去重只跑一次 (80 行同源只打一次包).
     * 平台写 tar 命令固定模板, 不压缩 (§0.2 判据: 内网带宽充裕, 单核 gzip 收益为负);
     * 打包产物落源目录同盘父目录 (`.stoneplus-dist-pack.<taskId>.tar`), 任务终态时尽力清理.
     */
    private FileDistRunContext.PackInfo packFor(FileDistItem item, FileDistRunContext ctx, DistCommandLog logs) {
        String key = FileDistRunContext.packKey(item.getSrcHostId(), item.getSrcAccountId(), item.getSrcPath());
        CompletableFuture<FileDistRunContext.PackInfo> future =
                ctx.packCache.computeIfAbsent(key, k -> computePack(item, ctx, logs));
        try {
            return future.join();
        } catch (RuntimeException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof RowFail rf) {
                // 组内所有行都因同一个打包失败而失败 — 文案说明是共源问题
                throw new RowFail(rf.stage(), rf.category(),
                        rf.getMessage() + " (共用该源目录的所有行均未传输)");
            }
            throw new RowFail(FileDistStage.PACK, FileDistErrorCategory.PACK_FAILED,
                    "源目录打包失败: " + rootMessage(cause));
        }
    }

    private CompletableFuture<FileDistRunContext.PackInfo> computePack(FileDistItem item, FileDistRunContext ctx,
                                                                       DistCommandLog logs) {
        CompletableFuture<FileDistRunContext.PackInfo> future = new CompletableFuture<>();
        try (RemoteFileTransport t = transportFactory.open(new HostIdentity(item.getSrcIp(), item.getSrcUsername()))) {
            String parent = FileDistPaths.parentOf(item.getSrcPath());
            String dirName = FileDistPaths.nameOf(item.getSrcPath());
            // 产物名含源目录名 (与打包去重 key 对齐): 同任务同父目录下不同子目录的多行
            // 各自打包, 若只含 taskId 会并发写同一 tar 交错损坏 (用户 row-7 场景推演发现)
            String tarPath = FileDistPaths.packPath(parent, ctx.taskId, dirName);
            // 打包超时动态化: max(packTimeout, du估算/20MB/s) — du 估算在预检期已落库,
            // 未知 (null) 时按 -1 走基本值兜底
            Long duEstimate = item.getSrcFileSize();
            long deadlineMs = System.currentTimeMillis() + FileDistTimeBudget
                    .packBudget(properties.getFileDist(), duEstimate != null ? duEstimate : -1L).toMillis();
            String cmd = "tar -cf " + ShellQuote.quote(tarPath) + " -C " + ShellQuote.quote(parent) + " "
                    + ShellQuote.quote(dirName);
            long startMs = System.currentTimeMillis();
            RemoteFileTransport.ExecResult r = t.exec(cmd,
                    Duration.ofMillis(Math.max(deadlineMs - startMs, 1000)));
            logs.add(FileDistStage.PACK.name(), cmd, r.exitCode(), r.stdout(), r.stderr(),
                    System.currentTimeMillis() - startMs, DistCommandLog.SOURCE_PLATFORM);
            if (!r.exitOk()) {
                // 打包失败要清掉半截 tar, 否则源盘被残骸占满 (打包文件可能很大)
                cleanupRemoteQuietly(t, tarPath);
                future.completeExceptionally(new RowFail(FileDistStage.PACK, FileDistErrorCategory.PACK_FAILED,
                        "源目录 " + item.getSrcPath() + " 打包失败: " + tailText(r, 400)));
                return future;
            }
            // 先 stat 后 md5 (同 computeSourceInfo): md5 超时按 tar 产物大小计价
            long size = -1;
            try {
                size = t.stat(tarPath).getSize();
            } catch (IOException ignored) {
                // 大小拿不到只影响进度条分母
            }
            String md5 = remoteMd5(t, tarPath, size, FileDistStage.PACK, logs);
            if (md5 == null) {
                cleanupRemoteQuietly(t, tarPath);
                future.completeExceptionally(new RowFail(FileDistStage.PACK, FileDistErrorCategory.PACK_FAILED,
                        "打包产物校验值计算失败 (md5sum 不可用), 已清理打包文件"));
                return future;
            }
            ctx.packCleanups.add(new FileDistRunContext.PackCleanup(item.getSrcIp(), item.getSrcUsername(), tarPath));
            future.complete(new FileDistRunContext.PackInfo(tarPath, md5, size));
        } catch (BusinessException e) {
            boolean auth = e.getResultCode() == ResultCode.HOST_AUTH_FAILED;
            future.completeExceptionally(new RowFail(FileDistStage.PACK,
                    auth ? FileDistErrorCategory.SOURCE_AUTH : FileDistErrorCategory.SOURCE_CONNECT,
                    "源主机 " + item.getSrcIp() + (auth ? " 账号认证失败" : " 连接失败") + ", 无法打包: " + e.getMessage()));
        } catch (Exception e) {
            future.completeExceptionally(new RowFail(FileDistStage.PACK, FileDistErrorCategory.PACK_FAILED,
                    "源目录打包失败: " + rootMessage(e)));
        }
        return future;
    }

    /**
     * 传输: 源读流 → 目标 SFTP 写临时名. 本机源用 MessageDigest 随流算 md5
     * (不跑远端命令); 进度按 时间+字节 双阈值节流回写; 每块检查取消与超时.
     */
    private TransferResult transfer(FileDistItem item, FileDistRunContext ctx, RemoteFileTransport srcT,
                                    RemoteFileTransport dstT, String remoteReadPath, String tmpPath,
                                    long rowDeadline, DistCommandLog logs) {
        long progressMinBytes = properties.getFileDist().getProgressMinBytes();
        long progressIntervalMs = properties.getFileDist().getProgressInterval().toMillis();

        Process localTar = null;
        boolean localPackPermitHeld = false;
        MessageDigest digest = null;
        InputStream in;
        if (item.getSrcLocation() == FileDistSrcLocation.LOCAL) {
            try {
                if (item.getSrcType() == FileDistSrcType.FILE) {
                    digest = newDigest();
                    in = new DigestInputStream(Files.newInputStream(Path.of(item.getSrcPath())), digest);
                } else {
                    // 本机目录: tar -cf - 流式直出 (stdout 直接接传输管道, 零平台临时文件);
                    // 并发管道 ≤ localPackConcurrency (防 20 路并行 tar 的本地 CPU/IO 尖峰)
                    ctx.localPackPermits.acquire();
                    localPackPermitHeld = true;
                    localTar = new ProcessBuilder("tar", "-cf", "-",
                            "-C", FileDistPaths.parentOf(item.getSrcPath()),
                            FileDistPaths.nameOf(item.getSrcPath()))
                            .redirectErrorStream(false).start();
                    digest = newDigest();
                    in = new DigestInputStream(localTar.getInputStream(), digest);
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                if (localPackPermitHeld) {
                    ctx.localPackPermits.release();
                }
                throw new RowCancelled();
            } catch (IOException e) {
                if (localPackPermitHeld) {
                    ctx.localPackPermits.release();
                }
                throw new RowFail(FileDistStage.TRANSFER, FileDistErrorCategory.SOURCE_LOCAL_READ,
                        "本地源 " + item.getSrcPath() + " 无法读取或打包进程启动失败: " + rootMessage(e));
            }
        } else {
            try {
                in = srcT.read(remoteReadPath, SFTP_BUFFER_SIZE);
            } catch (IOException e) {
                throw new RowFail(FileDistStage.TRANSFER, FileDistErrorCategory.SOURCE_READ,
                        "源主机 " + item.getSrcIp() + " 读取 " + remoteReadPath + " 失败: " + rootMessage(e));
            }
        }

        long total = 0;
        long lastProgressMs = System.currentTimeMillis();
        long lastProgressBytes = 0;
        try (InputStream source = in;
             OutputStream out = dstT.write(tmpPath, SFTP_BUFFER_SIZE,
                     List.of(SftpClient.OpenMode.Write, SftpClient.OpenMode.Create, SftpClient.OpenMode.Truncate))) {
            byte[] buf = new byte[COPY_BUFFER_SIZE];
            int n;
            while ((n = source.read(buf)) != -1) {
                out.write(buf, 0, n);
                total += n;
                if (ctx.cancelled) {
                    throw new RowCancelled();
                }
                if (System.currentTimeMillis() > rowDeadline) {
                    throw new RowFail(FileDistStage.TRANSFER, FileDistErrorCategory.TIMEOUT,
                            "传输超时 (已传 " + humanSize(total) + "), 临时文件已清理, 目标原文件未动");
                }
                long now = System.currentTimeMillis();
                if (total - lastProgressBytes >= progressMinBytes && now - lastProgressMs >= progressIntervalMs) {
                    // 双阈值节流: 慢链路 2s 心跳、快链路自适应; 20 并发也就 ~50 updates/s
                    itemMapper.updateProgress(item.getId(), total);
                    lastProgressMs = now;
                    lastProgressBytes = total;
                }
            }
            // 目录模式 0 字节兜底: 合法目录的 tar 也有 ~10KB 头块, 0 字节 = 打包必已失败
            // (空文件是合法源, 故仅限目录模式; 本机/远端目录通用)
            if (item.getSrcType() == FileDistSrcType.DIR && total == 0) {
                throw new RowFail(FileDistStage.TRANSFER,
                        item.getSrcLocation() == FileDistSrcLocation.LOCAL
                                ? FileDistErrorCategory.SOURCE_LOCAL_READ : FileDistErrorCategory.SOURCE_READ,
                        "目录打包无输出 (0 字节), 源目录可能不可读, 临时文件已清理, 目标原文件未动");
            }
            // 本机 tar 退出码兜底: tar 失败走 stderr, stdout 表现为提前 EOF 而非异常 —
            // 不查退出码, 空/截断 tar 会因 DigestInputStream 对同一流自算自校而"成功"
            if (localTar != null) {
                checkLocalTarExit(localTar, item);
            }
            out.flush();
        } catch (RowCancelled | RowFail e) {
            // 中途失败/取消: 已传字节数随终态落库 — 否则终态 updateById 用内存里的 0
            // 覆盖掉传输循环节流回写的进度值, 前端"已传/平均速度"展示失真
            item.setBytesTransferred(total);
            throw e;
        } catch (IOException e) {
            if (ctx.cancelled) {
                throw new RowCancelled();
            }
            throw new RowFail(FileDistStage.TRANSFER, FileDistErrorCategory.TRANSFER_INTERRUPTED,
                    "传输中断于 " + humanSize(total) + (item.getSrcFileSize() != null
                            ? "/" + humanSize(item.getSrcFileSize()) : "")
                            + ": " + rootMessage(e));
        } finally {
            if (localPackPermitHeld) {
                ctx.localPackPermits.release();
            }
            if (localTar != null && localTar.isAlive()) {
                localTar.destroy();
            }
        }
        return new TransferResult(total, digest == null ? null : hex(digest.digest()));
    }

    /**
     * 本机 tar 退出码检查 — 在 stdout EOF 之后调用 (tar 已退出或即将退出).
     * 失败取 stderr 尾部给用户; 10s 内不退出按异常强制中止.
     */
    private void checkLocalTarExit(Process tar, FileDistItem item) {
        try {
            if (!tar.waitFor(10, TimeUnit.SECONDS)) {
                tar.destroyForcibly();
                throw new RowFail(FileDistStage.TRANSFER, FileDistErrorCategory.SOURCE_LOCAL_READ,
                        "本机目录打包进程未正常结束, 已中止, 临时文件已清理, 目标原文件未动");
            }
            if (tar.exitValue() != 0) {
                String stderr;
                try {
                    stderr = new String(tar.getErrorStream().readAllBytes()).strip();
                } catch (IOException e) {
                    stderr = "";
                }
                String reason = stderr.isEmpty() ? "退出码 " + tar.exitValue()
                        : (stderr.length() > 400 ? "..." + stderr.substring(stderr.length() - 400) : stderr);
                throw new RowFail(FileDistStage.TRANSFER, FileDistErrorCategory.SOURCE_LOCAL_READ,
                        "本机目录 " + item.getSrcPath() + " 打包失败: " + reason);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RowCancelled();
        }
    }

    // ============== 目标侧辅助 ==============

    private void ensureParent(RemoteFileTransport dstT, String parent, FileDistItem item,
                              DistCommandLog logs, long rowDeadline) {
        if (statExists(dstT, parent, item)) {
            return;
        }
        if (!Boolean.TRUE.equals(item.getMkdirFlag())) {
            throw new RowFail(FileDistStage.MKDIR, FileDistErrorCategory.TARGET_NOT_FOUND,
                    "目标父目录 " + parent + " 不存在, 且该行未勾选「目录不存在时创建」");
        }
        execLogged(dstT, "mkdir -p -- " + ShellQuote.quote(parent), remaining(rowDeadline),
                FileDistStage.MKDIR, logs, DistCommandLog.SOURCE_PLATFORM, FileDistErrorCategory.MKDIR_FAILED);
    }

    /** exec + 命令日志 + 非零退出抛 RowFail */
    private void execLogged(RemoteFileTransport t, String command, Duration timeout,
                            FileDistStage stage, DistCommandLog logs, String source,
                            FileDistErrorCategory failCategory) {
        RemoteFileTransport.ExecResult r;
        long startMs = System.currentTimeMillis();
        try {
            r = t.exec(command, timeout);
        } catch (IOException e) {
            logs.add(stage.name(), command, null, "", "命令通道异常: " + rootMessage(e), 0, source);
            throw new RowFail(stage, failCategory, "命令执行通道异常: " + rootMessage(e));
        }
        logs.add(stage.name(), command, r.exitCode(), r.stdout(), r.stderr(),
                System.currentTimeMillis() - startMs, source);
        if (!r.exitOk()) {
            String reason = r.timedOut() ? "命令超时" : "退出码 " + r.exitCode();
            throw new RowFail(stage, failCategory, "命令执行失败 (" + reason + "): " + tailText(r, 400));
        }
    }

    /**
     * 目标/源侧 md5sum (临时文件 / 源文件 / 打包产物), 失败返回 null 由调用方定性.
     * 超时 = max(probeTimeout, size/md5ReadSpeed) — 20GB 级 md5sum 读盘需分钟级,
     * 固定 10s probeTimeout 在大文件下必炸 (sizeBytes ≤0 时退化为 probeTimeout).
     */
    private String remoteMd5(RemoteFileTransport t, String path, long sizeBytes, FileDistStage stage,
                             DistCommandLog logs) {
        String cmd = "md5sum -- " + ShellQuote.quote(path);
        long startMs = System.currentTimeMillis();
        try {
            RemoteFileTransport.ExecResult r = t.exec(cmd,
                    FileDistTimeBudget.md5Budget(properties, sizeBytes));
            logs.add(stage.name(), cmd, r.exitCode(), r.stdout(), r.stderr(),
                    System.currentTimeMillis() - startMs, DistCommandLog.SOURCE_PLATFORM);
            return RemoteFileTransport.parseMd5(r);
        } catch (IOException e) {
            logs.add(stage.name(), cmd, null, "", "命令通道异常: " + rootMessage(e), 0,
                    DistCommandLog.SOURCE_PLATFORM);
            return null;
        }
    }

    /** 行失败/取消后的目标侧残留清理 — 半截临时文件/暂存目录都顶平台标记, 能清则清 (§0.5) */
    private void cleanupTargetResidue(RemoteFileTransport dstT, String tmpPath, String stagingPath) {
        if (dstT == null) {
            return;
        }
        if (tmpPath != null) {
            cleanupRemoteQuietly(dstT, tmpPath);
        }
        if (stagingPath != null) {
            cleanupRemoteTreeQuietly(dstT, stagingPath);
        }
    }

    private void cleanupRemoteTreeQuietly(RemoteFileTransport t, String path) {
        try {
            t.exec("rm -rf -- " + ShellQuote.quote(path), properties.getFile().getProbeTimeout());
        } catch (Exception e) {
            log.warn("[file-dist] 远端目录清理失败 (残留可按平台标记识别): {}", path);
        }
    }

    private void cleanupRemoteQuietly(RemoteFileTransport t, String path) {
        try {
            t.exec("rm -f -- " + ShellQuote.quote(path), properties.getFile().getProbeTimeout());
        } catch (Exception e) {
            log.warn("[file-dist] 远端文件清理失败 (残留可按平台标记识别): {}", path);
        }
    }

    private RemoteFileTransport openTransport(FileDistItem item, boolean sourceSide, FileDistStage failStage) {
        String ip = sourceSide ? item.getSrcIp() : item.getDstIp();
        String user = sourceSide ? item.getSrcUsername() : item.getDstUsername();
        try {
            return transportFactory.open(new HostIdentity(ip, user));
        } catch (BusinessException e) {
            String side = sourceSide ? "源" : "目标";
            boolean auth = e.getResultCode() == ResultCode.HOST_AUTH_FAILED;
            FileDistErrorCategory category = sourceSide
                    ? (auth ? FileDistErrorCategory.SOURCE_AUTH : FileDistErrorCategory.SOURCE_CONNECT)
                    : (auth ? FileDistErrorCategory.TARGET_AUTH : FileDistErrorCategory.TARGET_CONNECT);
            throw new RowFail(failStage, category,
                    side + (auth ? "账号 " + user + "@" + ip + " 认证失败, 请检查账号密码"
                            : "主机 " + ip + " 连接失败, 请确认主机可达"));
        }
    }

    // ============== 小工具 ==============

    private void stage(FileDistItem item, FileDistStage stage) {
        item.setStage(stage);
        itemMapper.updateById(item);
    }

    private void saveItem(FileDistItem item) {
        itemMapper.updateById(item);
    }

    /**
     * 最终落位路径 — 统一语义 (2026-10-16): 两种模式 dst_path 都 = 目标父目录,
     * 最终落位 = {dst_path}/{目标名称 || 源名称}。文件模式由此获得改名能力
     * (旧语义"文件模式 dst_path = 含文件名完整路径、目标名称不可填"已废除)。
     */
    static String targetPathOf(FileDistItem item) {
        String name = item.getDstName() != null ? item.getDstName() : FileDistPaths.nameOf(item.getSrcPath());
        return FileDistPaths.joinPath(item.getDstPath(), name);
    }

    private boolean statExists(RemoteFileTransport t, String path, FileDistItem item) {
        try {
            t.stat(path);
            return true;
        } catch (org.apache.sshd.sftp.common.SftpException e) {
            if (e.getStatus() == org.apache.sshd.sftp.common.SftpConstants.SSH_FX_NO_SUCH_FILE) {
                return false;
            }
            throw new RowFail(FileDistStage.SKIP_CHECK, FileDistErrorCategory.TARGET_READ,
                    "无法访问目标落位路径 " + path + " (账号 " + item.getDstUsername() + "): " + e.getMessage());
        } catch (IOException e) {
            throw new RowFail(FileDistStage.SKIP_CHECK, FileDistErrorCategory.TARGET_READ,
                    "无法访问目标落位路径 " + path + ": " + rootMessage(e));
        }
    }

    /**
     * 行级生效 deadline = min(start + 行预算, 任务级 deadline).
     * 行预算 = max(rowTimeout 基本值, rowOverheadBase + 尺寸/500KB/s) — 尺寸用
     * item.src_file_size 当前值 (初始 = 预检落库值, PACK/SOURCE_MD5 实测后重算取 max).
     */
    private long rowDeadlineOf(FileDistItem item, long startMs, FileDistRunContext ctx) {
        long budgetMs = FileDistTimeBudget.rowBudget(properties.getFileDist(), item.getSrcFileSize()).toMillis();
        return Math.min(startMs + budgetMs, ctx.deadline.toEpochMilli());
    }

    private void checkDeadline(long rowDeadline, FileDistStage stage) {
        if (System.currentTimeMillis() > rowDeadline) {
            throw new RowFail(stage, FileDistErrorCategory.TIMEOUT, "执行超时 (行级超时上限), 已停止");
        }
    }

    private void checkCancel(FileDistRunContext ctx) {
        if (ctx.cancelled) {
            throw new RowCancelled();
        }
    }

    private static Duration remaining(long rowDeadline) {
        long ms = rowDeadline - System.currentTimeMillis();
        return Duration.ofMillis(Math.max(ms, 1000));
    }

    private static MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JDK 缺少 MD5", e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static String tailText(RemoteFileTransport.ExecResult r, int limit) {
        String out = (r.stderr() == null || r.stderr().isBlank()) ? r.stdout() : r.stderr();
        if (out == null || out.isBlank()) {
            return "(无输出)";
        }
        String trimmed = out.strip();
        return trimmed.length() > limit ? "..." + trimmed.substring(trimmed.length() - limit) : trimmed;
    }

    private static String humanSize(long bytes) {
        if (bytes < 0) {
            return "未知";
        }
        if (bytes < 1024L * 1024) {
            return String.format("%.0fKB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format("%.1fMB", bytes / 1024.0 / 1024.0);
        }
        return String.format("%.2fGB", bytes / 1024.0 / 1024.0 / 1024.0);
    }

    private static String rootMessage(Throwable e) {
        String msg = e.getMessage();
        return msg == null || msg.isBlank() ? e.getClass().getSimpleName() : msg;
    }

    private static String truncate(String s, int max) {
        if (s == null || s.length() <= max) {
            return s;
        }
        return s.substring(0, max);
    }
}

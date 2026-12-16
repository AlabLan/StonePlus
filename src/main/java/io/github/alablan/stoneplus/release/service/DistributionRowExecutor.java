package io.github.alablan.stoneplus.release.service;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.common.util.ShellQuote;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.release.entity.ReleaseArtifact;
import io.github.alablan.stoneplus.release.entity.ReleaseItem;
import io.github.alablan.stoneplus.release.enums.PlacementAction;
import io.github.alablan.stoneplus.release.enums.ReleaseErrorCategory;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStage;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStatus;
import io.github.alablan.stoneplus.release.mapper.ReleaseArtifactMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseItemMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseTaskMapper;
import io.github.alablan.stoneplus.release.placement.FilePlacement;
import io.github.alablan.stoneplus.release.placement.PlacementProbe;
import io.github.alablan.stoneplus.release.placement.PlacementResolver;
import io.github.alablan.stoneplus.release.placement.PlacementSpec;
import io.github.alablan.stoneplus.release.placement.ResolvedFile;
import io.github.alablan.stoneplus.release.placement.ResolvedFiles;
import io.github.alablan.stoneplus.release.placement.TransportPlacementProbe;
import io.github.alablan.stoneplus.release.service.ArtifactService.ArtifactFileEntry;
import io.github.alablan.stoneplus.release.support.ReleaseCommandLog;
import io.github.alablan.stoneplus.release.support.ReleasePaths;
import io.github.alablan.stoneplus.release.support.ReleaseSnapshots;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.sftp.client.SftpClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * 分发行执行器 (SPEC_RELEASE_ROLLBACK_V2 §7 拆分; v2 两阶段第一段) —
 * RESOLVE (逐文件解析落位目录与命中清单) → TRANSFER (逐文件传 tmp + sha256 校验),
 * 完成后行置 DISTRIBUTED (待重启静止态). 服务不中断, 可提前触发、幂等重入.
 * <p>
 * 幂等三保险 (与 v1 行为对齐): RESOLVE 每次重探以实况为准;
 * tmp 已存在且 sha256 对 → 跳过传输; 命中清单空 = 新增文件 (P5, 不报错).
 * <p>
 * 红线: 只传 tmp 不动目标文件 — 目标文件在重启段的 REPLACE 才被触碰.
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class DistributionRowExecutor extends ReleaseRowSupport {

    private static final int SFTP_BUFFER_SIZE = 32 * 1024;
    /** 进度回写双阈值 (时间+字节), 镜像 file-dist 节流策略 */
    private static final long PROGRESS_MIN_BYTES = 1024L * 1024;
    private static final long PROGRESS_INTERVAL_MS = 2000;

    private final RemoteFileTransportFactory transportFactory;
    private final ReleaseArtifactMapper artifactMapper;
    private final ReleaseTaskMapper taskMapper;
    private final HostMapper hostMapper;
    private final HostAccountMapper accountMapper;

    public DistributionRowExecutor(ReleaseItemMapper itemMapper,
                                   RemoteFileTransportFactory transportFactory,
                                   ReleaseArtifactMapper artifactMapper,
                                   ReleaseTaskMapper taskMapper,
                                   HostMapper hostMapper, HostAccountMapper accountMapper,
                                   StonePlusProperties properties) {
        super(itemMapper, properties);
        this.transportFactory = transportFactory;
        this.artifactMapper = artifactMapper;
        this.taskMapper = taskMapper;
        this.hostMapper = hostMapper;
        this.accountMapper = accountMapper;
    }

    @Override
    protected RemoteFileTransportFactory transportFactory() {
        return transportFactory;
    }

    /** 逐文件解析计划 (resolved_json 形状) */
    record ResolvedPlan(List<FileResolved> files) {
    }

    /** 单文件执行计划 (RESOLVE 产物, TRANSFER/重启段 REPLACE 消费) */
    record FileResolved(String artifactFile, String targetDir,
                        List<String> willBackupNames, boolean isNewFile) {
    }

    /** 分发行执行入口 — RESOLVE → TRANSFER → 行置 DISTRIBUTED */
    public void run(ReleaseItem item, ReleaseRunContext ctx) {
        long startMs = System.currentTimeMillis();
        // 机械回放行 (回滚单按账本恢复): 无文件可传 — 直接置 DISTRIBUTED。
        // 判据 = placement_json 单文件名 restore (回滚行构造统一形状);
        // 重启执行器 isRestore 按同一标记 + backup/after 两账判定。
        if ("restore".equals(restoreMarkerOf(item))) {
            item.setStatus(ReleaseItemStatus.DISTRIBUTED);
            item.setStartedAt(Instant.ofEpochMilli(startMs));
            item.setDurationMs(System.currentTimeMillis() - startMs);
            item.setFinishedAt(Instant.now());
            itemMapper.updateById(item);
            log.info("[release] 回滚行短路分发 (机械回放, 免传输): itemId={}", item.getId());
            return;
        }
        ReleaseCommandLog logs = new ReleaseCommandLog();
        StageTimeline timeline = new StageTimeline(item.getId(), itemMapper, item.getStageStatesJson());
        RemoteFileTransport transport = null;
        ReleaseItemStage currentStage = ReleaseItemStage.RESOLVE;
        List<String> tmpPaths = new ArrayList<>();
        int transferredTotal = 0;

        item.setStatus(ReleaseItemStatus.RUNNING);
        item.setBytesTransferred(0L);
        item.setStartedAt(Instant.ofEpochMilli(startMs));
        try {
            // ---- 执行期复核 + 依赖装载 ----
            HostIdentity identity = recheck(item);
            PlacementSpec spec = parsePlacementSpec(item);
            List<FilePlacement> plan = spec.files();
            ReleaseArtifact artifact = loadArtifact(item);
            long rowDeadline = rowDeadlineOf(item, startMs, ctx, artifact);

            // ---- 1 RESOLVE (逐文件) ----
            currentStage = ReleaseItemStage.RESOLVE;
            timeline.enter(currentStage);
            stage(item, currentStage);
            transport = openTransport(identity, currentStage);
            ResolvedPlan resolved = resolveFiles(item, spec, plan, transport, ctx, rowDeadline, logs, timeline);
            item.setResolvedJson(JsonUtils.toJson(resolved));
            timeline.success(currentStage);
            saveItem(item);
            checkDeadline(rowDeadline, currentStage);
            ctx.checkCancel();

            // ---- 2 TRANSFER (逐文件 tmp + sha256) ----
            currentStage = ReleaseItemStage.TRANSFER;
            timeline.enter(currentStage);
            stage(item, currentStage);
            transferredTotal = transferAll(item, artifact, resolved, transport, ctx,
                    rowDeadline, logs, timeline, tmpPaths);
            timeline.success(currentStage);

            // ---- 分发完成 → 行置 DISTRIBUTED (待重启静止态) ----
            // stage 列显式清 null: MP NOT_NULL 策略下 finally 的 updateById 会跳过内存
            // setStage(null), 残留 TRANSFER (评审 P1); markDistributed SQL 直接写 NULL.
            itemMapper.markDistributed(item.getId());
            item.setBytesTransferred((long) transferredTotal);
            item.setStatus(ReleaseItemStatus.DISTRIBUTED);
            item.setStage(null);
        } catch (ReleaseRowSignals.RowCancelled e) {
            item.setStatus(ReleaseItemStatus.CANCELLED);
            timeline.failed(currentStage);
            cleanupAll(transport, tmpPaths);
        } catch (ReleaseRowSignals.RowFail e) {
            item.setStatus(ReleaseItemStatus.FAILED);
            item.setFailStage(e.stage());
            item.setErrorCategory(e.category());
            item.setErrorMessage(truncate(e.getMessage()));
            timeline.failed(e.stage());
            cleanupAll(transport, tmpPaths);
        } catch (Exception e) {
            log.error("[release] 分发行执行未预期异常: releaseId={}, rowNum={}",
                    item.getReleaseId(), item.getRowNum(), e);
            item.setStatus(ReleaseItemStatus.FAILED);
            item.setFailStage(currentStage);
            item.setErrorCategory(ReleaseErrorCategory.INTERNAL);
            item.setErrorMessage(truncate("分发过程出现未预期错误: " + rootMessage(e)));
            timeline.failed(currentStage);
            cleanupAll(transport, tmpPaths);
        } finally {
            if (transport != null) {
                transport.close();
            }
            item.setDurationMs(System.currentTimeMillis() - startMs);
            item.setFinishedAt(Instant.now());
            item.setCommandLog(logs.toJson());
            // 快照对象带出的旧 stage_states_json 必须清空 — 否则 MP 非空更新会把
            // 阶段边界 flush 写好的全景覆盖回旧值 (与重启段同坑, 评审 P1).
            // 分发失败回 DRAFT→重分发路径尤其会踩到.
            item.setStageStatesJson(null);
            itemMapper.updateById(item);
        }
    }

    private void cleanupAll(RemoteFileTransport transport, List<String> tmpPaths) {
        if (transport == null) {
            return;
        }
        for (String p : tmpPaths) {
            cleanupRemoteQuietly(transport, p);
        }
    }

    // ============== RESOLVE (逐文件) ==============

    private ResolvedPlan resolveFiles(ReleaseItem item, PlacementSpec spec,
                                      List<FilePlacement> plan,
                                      RemoteFileTransport t, ReleaseRunContext ctx,
                                      long rowDeadline, ReleaseCommandLog logs,
                                      StageTimeline timeline) {
        PlacementResolver.ResolveInput input = new PlacementResolver.ResolveInput(
                item.getDeployPath(), null, previousSnapshot(item.getProcessId()));
        PlacementProbe probe = new TransportPlacementProbe(t, properties.getProcess().getProbeTimeout());
        ResolvedFiles resolved;
        try {
            resolved = PlacementResolver.resolveFiles(
                    new PlacementSpec(spec.targetDir(), plan), input, probe);
        } catch (ReleaseRowSignals.RowFail e) {
            throw e;
        } catch (Exception e) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.RESOLVE,
                    ReleaseErrorCategory.RESOLVE_UNRESOLVED, "落位解析失败: " + rootMessage(e));
        }
        if (!resolved.allResolved()) {
            List<String> reasons = resolved.files().stream()
                    .filter(f -> !f.resolved())
                    .map(f -> f.artifactFile() + ": " + f.unresolvedReason())
                    .toList();
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.RESOLVE,
                    ReleaseErrorCategory.RESOLVE_UNRESOLVED, "落位未解析: " + reasons);
        }
        if (resolved.anyMultiHit()) {
            // D7: 多命中必须在创建发布单时确认 (confirmedFiles 冻结) — 执行期不再拦截用户
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.RESOLVE,
                    ReleaseErrorCategory.RESOLVE_UNRESOLVED,
                    "目录内命中多个文件且未经人工确认, 请回滚后重新创建发布单并确认落位文件清单");
        }
        List<FileResolved> out = new ArrayList<>(resolved.files().size());
        for (ResolvedFile f : resolved.files()) {
            out.add(new FileResolved(f.artifactFile(), f.targetDir(),
                    f.hitFiles().stream().map(h -> h.name()).toList(),
                    f.hitFiles().isEmpty()));
        }
        return new ResolvedPlan(out);
    }

    // ============== TRANSFER (逐文件) ==============

    private int transferAll(ReleaseItem item, ReleaseArtifact artifact, ResolvedPlan plan,
                            RemoteFileTransport t, ReleaseRunContext ctx, long rowDeadline,
                            ReleaseCommandLog logs, StageTimeline timeline, List<String> tmpPaths) {
        int total = 0;
        int seq = 0;
        for (FileResolved fr : plan.files()) {
            seq++;
            ArtifactFileEntry entry = manifestEntry(artifact, fr.artifactFile());
            if (entry == null) {
                throw new ReleaseRowSignals.RowFail(ReleaseItemStage.TRANSFER,
                        ReleaseErrorCategory.TARGET_NOT_FOUND,
                        "包清单缺少文件 " + fr.artifactFile() + " (制品可能已变更, 请重新创建发布单)");
            }
            // tmp 与最终落位同目录 (mv 原子落位依赖同文件系统); 逐文件带序号防并发撞名
            String tmpPath = ReleasePaths.tmpPath(fr.targetDir(), fr.artifactFile(),
                    item.getId() + "." + seq);
            tmpPaths.add(tmpPath);
            long transferred = transferOne(item, entry, tmpPath, t, ctx, rowDeadline, logs);
            // 按实际传输字节累加 — 幂等短路 (tmp 指纹一致) 返回 0, 不能虚报 bytes_transferred
            total += (int) Math.min(transferred, Integer.MAX_VALUE);
            ctx.checkCancel();
        }
        return total;
    }

    /** 单文件传输: 磁盘预检 (首文件) → 幂等短路 → 流式写 + 随流 sha256 → D9 校验；返回实际传输字节 (短路=0) */
    private long transferOne(ReleaseItem item, ArtifactFileEntry entry, String tmpPath,
                             RemoteFileTransport t, ReleaseRunContext ctx, long rowDeadline,
                             ReleaseCommandLog logs) {
        long size = entry.size();
        // 幂等: tmp 已存在且 sha256 对 → 跳过传输 (重试从 RESOLVE 进的天然短路)
        if (entry.sha256() != null) {
            String existing = remoteSha256Quietly(t, tmpPath, size, ReleaseItemStage.TRANSFER, logs, rowDeadline);
            if (entry.sha256().equalsIgnoreCase(existing)) {
                log.info("[release] tmp 已存在且指纹一致, 跳过传输: itemId={}, file={}",
                        item.getId(), entry.fileName());
                return 0;
            }
        }
        // 流式写 + 随流 sha256 (本地文件做指纹缺失时的兜底比对源)
        java.security.MessageDigest digest = newSha256();
        long transferred = 0;
        long lastProgressMs = System.currentTimeMillis();
        long lastProgressBytes = 0;
        try (InputStream in = new java.security.DigestInputStream(
                java.nio.file.Files.newInputStream(Path.of(entry.storePath())), digest);
             OutputStream out = t.write(tmpPath, SFTP_BUFFER_SIZE,
                     List.of(SftpClient.OpenMode.Write, SftpClient.OpenMode.Create,
                             SftpClient.OpenMode.Truncate))) {
            byte[] buf = new byte[COPY_BUFFER_SIZE];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                transferred += n;
                ctx.checkCancel();
                if (System.currentTimeMillis() > rowDeadline) {
                    throw new ReleaseRowSignals.RowFail(ReleaseItemStage.TRANSFER,
                            ReleaseErrorCategory.TIMEOUT,
                            "传输超时 (已传 " + humanSize(transferred) + "), 临时文件已清理, 目标原文件未动");
                }
                long now = System.currentTimeMillis();
                if (transferred - lastProgressBytes >= PROGRESS_MIN_BYTES
                        && now - lastProgressMs >= PROGRESS_INTERVAL_MS) {
                    itemMapper.updateProgress(item.getId(), item.getBytesTransferred() + transferred);
                    lastProgressMs = now;
                    lastProgressBytes = transferred;
                }
            }
            out.flush();
        } catch (ReleaseRowSignals.RowCancelled | ReleaseRowSignals.RowFail e) {
            throw e;
        } catch (IOException e) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.TRANSFER,
                    ReleaseErrorCategory.TRANSFER_INTERRUPTED,
                    "传输中断于 " + humanSize(transferred) + ": " + rootMessage(e) + " ("
                            + entry.fileName() + ")");
        }
        // D9: 目标机 sha256sum 对库中指纹 (缺失 → 对随流本地 hash)
        String expected = entry.sha256() != null ? entry.sha256() : hex(digest.digest());
        String remote = remoteSha256Strict(t, tmpPath, size, ReleaseItemStage.TRANSFER, logs, rowDeadline);
        if (remote == null) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.TRANSFER,
                    ReleaseErrorCategory.HASH_MISMATCH,
                    "无法计算目标侧校验值 (sha256sum 不可用或读取失败), 临时文件已清理, 目标原文件未动 ("
                            + entry.fileName() + ")");
        }
        if (!remote.equalsIgnoreCase(expected)) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.TRANSFER,
                    ReleaseErrorCategory.HASH_MISMATCH,
                    "传输完成但校验不符 (期望 " + shortHash(expected) + " / 实际 " + shortHash(remote)
                            + "), 临时文件已清理, 目标原文件未动 (" + entry.fileName() + ")");
        }
        return transferred;
    }

    private String remoteSha256Strict(RemoteFileTransport t, String path, long sizeBytes,
                                      ReleaseItemStage stage, ReleaseCommandLog logs, long rowDeadline) {
        return remoteSha256Quietly(t, path, sizeBytes, stage, logs, rowDeadline);
    }

    // ============== 前置复核与装载 ==============

    private HostIdentity recheck(ReleaseItem item) {
        Host host = hostMapper.selectById(item.getHostId());
        if (host == null || host.getStatus() == HostStatus.DISABLED) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.RESOLVE,
                    ReleaseErrorCategory.TARGET_CONNECT,
                    "目标主机 " + item.getIp() + " 已被禁用或已删除, 无法发版");
        }
        HostAccount account = accountMapper.selectById(item.getAccountId());
        if (account == null) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.RESOLVE,
                    ReleaseErrorCategory.TARGET_AUTH,
                    "目标账号 " + item.getUsername() + "@" + item.getIp() + " 已被删除, 无法发版");
        }
        int port = host.getSshPort() != null ? host.getSshPort() : 22;
        return new HostIdentity(item.getIp(), item.getUsername(), port);
    }

    /** 回滚行标记提取 (与 RestartRowExecutor.isRestore 同判据, 这里只读文件名) */
    private String restoreMarkerOf(ReleaseItem item) {
        PlacementSpec spec = JsonUtils.fromJson(item.getPlacementJson(), PlacementSpec.class);
        if (spec == null || spec.files() == null || spec.files().size() != 1) {
            return null;
        }
        return spec.files().get(0).artifactFile();
    }

    private PlacementSpec parsePlacementSpec(ReleaseItem item) {
        PlacementSpec spec = JsonUtils.fromJson(item.getPlacementJson(), PlacementSpec.class);
        if (spec == null || spec.files() == null || spec.files().isEmpty()) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.RESOLVE,
                    ReleaseErrorCategory.RESOLVE_UNRESOLVED,
                    "落位计划解析失败 (placement_json 无逐文件计划)");
        }
        return spec;
    }

    private ReleaseArtifact loadArtifact(ReleaseItem item) {
        if (item.getToArtifactId() == null) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.RESOLVE,
                    ReleaseErrorCategory.RESOLVE_UNRESOLVED, "行未关联目标制品包, 无法分发");
        }
        ReleaseArtifact artifact = artifactMapper.selectById(item.getToArtifactId());
        if (artifact == null) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.RESOLVE,
                    ReleaseErrorCategory.TARGET_NOT_FOUND, "目标制品包不存在 (可能已被删除)");
        }
        if (artifact.getStorePath() == null) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.RESOLVE,
                    ReleaseErrorCategory.TARGET_NOT_FOUND,
                    "制品 " + artifact.getArtifactVersion() + " 为存量登记 (平台无文件)");
        }
        return artifact;
    }

    /** manifest 中找单文件条目 (找不到 = 制品被变更, 如实失败) */
    private ArtifactFileEntry manifestEntry(ReleaseArtifact artifact, String fileName) {
        for (ArtifactFileEntry e : ArtifactService.parseManifest(artifact.getManifestJson())) {
            if (e.fileName().equals(fileName)) {
                return e;
            }
        }
        return null;
    }

    private List<ReleaseSnapshots.FileEntry> previousSnapshot(String processId) {
        ReleaseItem last = itemMapper.selectLatestSuccessByProcessId(processId);
        return last == null ? null : ReleaseSnapshots.parse(last.getAfterSnapshotJson());
    }

    /** 行级生效 deadline = min(start + 行预算, 任务级 deadline); 尺寸用包 totalSize */
    private long rowDeadlineOf(ReleaseItem item, long startMs, ReleaseRunContext ctx,
                               ReleaseArtifact artifact) {
        Long size = artifact.getTotalSize();
        long budgetMs = io.github.alablan.stoneplus.release.support.ReleaseTimeBudget
                .rowBudget(properties.getRelease(), properties.getProcess(), size).toMillis();
        return Math.min(startMs + budgetMs, ctx.deadline.toEpochMilli());
    }
}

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
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.ops.ProcessBatchSupport;
import io.github.alablan.stoneplus.process.ops.start.ProcessStartSupport;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopSupport;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.process.service.internal.ProcessHealthChecker;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternMatcher;
import io.github.alablan.stoneplus.release.entity.ReleaseItem;
import io.github.alablan.stoneplus.release.entity.ReleaseTask;
import io.github.alablan.stoneplus.release.enums.PlacementAction;
import io.github.alablan.stoneplus.release.enums.ReleaseErrorCategory;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStage;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStatus;
import io.github.alablan.stoneplus.release.mapper.ReleaseItemMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseTaskMapper;
import io.github.alablan.stoneplus.release.placement.FilePlacement;
import io.github.alablan.stoneplus.release.placement.PlacementSpec;
import io.github.alablan.stoneplus.release.service.DistributionRowExecutor.ResolvedPlan;
import io.github.alablan.stoneplus.release.service.DistributionRowExecutor.FileResolved;
import io.github.alablan.stoneplus.release.support.ReleaseCommandLog;
import io.github.alablan.stoneplus.release.support.ReleaseOutcomeMapping;
import io.github.alablan.stoneplus.release.support.ReleasePaths;
import io.github.alablan.stoneplus.release.support.ReleaseSnapshots;
import io.github.alablan.stoneplus.release.support.ReleaseStopPolicy;
import io.github.alablan.stoneplus.release.support.ReleaseTimeBudget;
import io.github.alablan.stoneplus.ssh.core.CommandRecord;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.LoggingSshConnection;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.common.SftpConstants;
import org.apache.sshd.sftp.common.SftpException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 重启行执行器 (SPEC_RELEASE_ROLLBACK_V2 §7 拆分; v2 两阶段第二段) —
 * STOP (红线 I6: 停止未验证绝不落位) → BACKUP (逐文件 cp -p 原名记账) →
 * REPLACE (逐文件 mv tmp → 目标名; 多文件失败走 I12 行内补偿) →
 * START (D13) → VERIFY (probe ×N) → SUCCESS.
 * <p>
 * I12 行内补偿: REPLACE 第 N 个文件失败 → 停止后续文件, 已落位文件按本次
 * backup_manifest 逐个恢复; 补偿也失败 → 行 FAILED + 文案标注「补偿未完成, 需人工核查」.
 * <p>
 * 回滚行 (机械回放, 2026-11-27) 走 RESOLVE(备份校验) → STOP →
 * REPLACE(按 backup_manifest + after_snapshot 两账逆放: cp 备份回原名 +
 * 删新文件) → START → VERIFY — 无传输/无新备份/不重传制品包,
 * 与包内文件命名无关 (多文件天然支持)。回滚单禁止再回滚
 * (回滚行账本方向是"回滚前", 再逆放会反向)。
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class RestartRowExecutor extends ReleaseRowSupport {

    /** RESTORE_RESOLVE 对备份文件的 sha256 抽验上限 (§6.2 步 1: stat + sha256 抽验) */
    private static final int RESTORE_SPOT_CHECK_LIMIT = 3;

    private final RemoteFileTransportFactory transportFactory;
    private final ReleaseTaskMapper taskMapper;
    private final ReleaseSshConnector sshConnector;
    private final HostMapper hostMapper;
    private final HostAccountMapper accountMapper;
    private final ProcessRestartSteps restartSteps;

    public RestartRowExecutor(ReleaseItemMapper itemMapper,
                              RemoteFileTransportFactory transportFactory,
                              ReleaseTaskMapper taskMapper, ReleaseSshConnector sshConnector,
                              HostMapper hostMapper, HostAccountMapper accountMapper,
                              ProcessRestartSteps restartSteps,
                              StonePlusProperties properties) {
        super(itemMapper, properties);
        this.transportFactory = transportFactory;
        this.taskMapper = taskMapper;
        this.sshConnector = sshConnector;
        this.hostMapper = hostMapper;
        this.accountMapper = accountMapper;
        this.restartSteps = restartSteps;
    }

    @Override
    protected RemoteFileTransportFactory transportFactory() {
        return transportFactory;
    }

    /** 重启行执行入口 — STOP → BACKUP(回滚行跳过) → REPLACE(回滚行=机械回放) → START → VERIFY → SUCCESS */
    public void run(ReleaseItem item, ReleaseRunContext ctx) {
        long startMs = System.currentTimeMillis();
        // 续写分发段命令日志 (两段衔接: 行终态写回 = 分发+重启完整历史, 不覆盖)
        ReleaseCommandLog logs = ReleaseCommandLog.continuingFrom(item.getCommandLog());
        // 预载分发段已写的阶段全景 (两段衔接: 整列覆盖写不抹前段)
        StageTimeline timeline = new StageTimeline(
                item.getId(), itemMapper, item.getStageStatesJson());
        RemoteFileTransport transport = null;
        LoggingSshConnection sshConn = null;
        ReleaseItemStage currentStage = ReleaseItemStage.STOP;
        int sshDrained = 0;
        String backupRoot = null;

        item.setStatus(ReleaseItemStatus.RUNNING);
        item.setStartedAt(Instant.ofEpochMilli(startMs));
        try {
            // ---- 执行期复核 + 依赖装载 ----
            HostIdentity identity = recheck(item);
            List<FilePlacement> plan = parsePlacement(item);
            ProcessManaged process = loadProcess(item);
            boolean restore = isRestore(item);
            ReleaseTask task = taskMapper.selectById(item.getReleaseId());
            long rowDeadline = rowDeadlineOf(item, task, startMs, ctx);

            // ---- 1 STOP (ssh 通道; 红线 I6: 六态非 {STOPPED,ALREADY_DEAD} 绝不进入 BACKUP) ----
            currentStage = ReleaseItemStage.STOP;
            timeline.enter(currentStage);
            stage(item, currentStage);
            sshConn = openSsh(sshConnector, identity, currentStage);
            int drainedBeforeStop = sshDrained;
            process = restartSteps.stopPhase(item.getId(), process,
                    ReleaseStopPolicy.isForce(task),
                    ReleaseStopPolicy.effectiveReviveWatchSeconds(task, properties.getProcess()),
                    sshConn, logs);
            sshDrained = drainSshRecords(sshConn, drainedBeforeStop, ReleaseItemStage.STOP, logs);
            timeline.success(currentStage);
            checkDeadline(rowDeadline, currentStage);
            ctx.checkCancel();

            // ---- 2 RESTORE 准备 (transport 通道; 机械回放无 BACKUP — 备份来自源行账本) ----
            transport = openTransport(identity, currentStage);
            if (restore) {
                backupRoot = item.getBackupRoot();
                if (backupRoot == null || backupRoot.isBlank()) {
                    throw new ReleaseRowSignals.RowFail(ReleaseItemStage.REPLACE,
                            ReleaseErrorCategory.REPLACE_FAILED,
                            "回滚行缺少备份根记录 (backup_root), 无法恢复; 请人工检查备份目录");
                }
            } else {
                currentStage = ReleaseItemStage.BACKUP;
                timeline.enter(currentStage);
                stage(item, currentStage);
                backupRoot = ReleasePaths.backupRoot(item.getDeployPath(), item.getId());
                backup(item, plan, transport, backupRoot, rowDeadline, logs);
                timeline.success(currentStage);
                checkDeadline(rowDeadline, currentStage);
                ctx.checkCancel();
            }

            // ---- 3 REPLACE (transport 通道; 落位完成写 after_snapshot_json) ----
            currentStage = ReleaseItemStage.REPLACE;
            timeline.enter(currentStage);
            stage(item, currentStage);
            if (restore) {
                replaceByManifest(item, transport, rowDeadline, logs);
            } else {
                replaceAllWithCompensation(item, plan, backupRoot, transport, rowDeadline, logs);
            }
            timeline.success(currentStage);
            saveItem(item);
            checkDeadline(rowDeadline, currentStage);
            ctx.checkCancel();

            // ---- 4 START (ssh 通道; D13: START_PRE_MATCH_READY → FAILED) ----
            currentStage = ReleaseItemStage.START;
            timeline.enter(currentStage);
            stage(item, currentStage);
            int drainedBeforeStart = sshDrained;
            process = restartSteps.startPhase(item.getId(), process, identity, sshConn, logs);
            sshDrained = drainSshRecords(sshConn, drainedBeforeStart, ReleaseItemStage.START, logs);
            timeline.success(currentStage);
            checkDeadline(rowDeadline, currentStage);
            ctx.checkCancel();

            // ---- 5 VERIFY (ssh 通道; probe ×N 连续 ALIVE → SUCCESS) ----
            currentStage = ReleaseItemStage.VERIFY;
            timeline.enter(currentStage);
            stage(item, currentStage);
            ReleaseTask verifyTask = taskMapper.selectById(item.getReleaseId());
            int probes = verifyTask != null && verifyTask.getVerifyProbeCount() != null
                    && verifyTask.getVerifyProbeCount() > 0
                    ? verifyTask.getVerifyProbeCount()
                    : properties.getRelease().getVerifyProbeCount();
            restartSteps.verifyPhase(item.getId(), process, sshConn, logs, sshDrained,
                    probes, " — 文件已机械回放 (回滚侧), 可经发布向导重发新版本");

            item.setStatus(ReleaseItemStatus.SUCCESS);
            timeline.success(currentStage);
        } catch (ReleaseRowSignals.RowCancelled e) {
            item.setStatus(ReleaseItemStatus.CANCELLED);
            timeline.failed(currentStage);
        } catch (ReleaseRowSignals.RowFail e) {
            item.setStatus(ReleaseItemStatus.FAILED);
            item.setFailStage(e.stage());
            item.setErrorCategory(e.category());
            item.setErrorMessage(truncate(e.getMessage()));
            timeline.failed(e.stage());
        } catch (Exception e) {
            log.error("[release] 重启行执行未预期异常: releaseId={}, rowNum={}",
                    item.getReleaseId(), item.getRowNum(), e);
            item.setStatus(ReleaseItemStatus.FAILED);
            item.setFailStage(currentStage);
            item.setErrorCategory(ReleaseErrorCategory.INTERNAL);
            item.setErrorMessage(truncate("重启过程出现未预期错误: " + rootMessage(e)));
            timeline.failed(currentStage);
        } finally {
            if (transport != null) {
                transport.close();
            }
            if (sshConn != null) {
                sshConn.close();
            }
            item.setDurationMs(System.currentTimeMillis() - startMs);
            item.setFinishedAt(Instant.now());
            item.setCommandLog(logs.toJson());
            // 快照对象带出的旧 stage_states_json 必须清空 — 否则 MP 非空更新
            // 会把阶段边界 flush 写好的全景覆盖回分发段的旧值 (v2 实证)
            item.setStageStatesJson(null);
            itemMapper.updateById(item);
        }
    }

    // ============== 步 1 STOP ==============

    /**
     * 停止阶段 — 状态门 = STOP_CANDIDATES (仅 ACTIVE), 非 ACTIVE 跳过记 no-op;
     * 结局映射 + process 状态持久化均照单条 stop op (ProcessStopResultHandler).
     * <p>
     * 停止策略单级覆盖: stopMode=FORCE → force=true (直接 KILL); 否则/NULL → 优雅.
     * stopObserveSeconds 非空 → 单级拉起观察窗 (0=单轮裁决), 否则取全局配置.
     */
    // ============== 步 2 BACKUP (逐文件) ==============

    /**
     * 备份 — 按 RESOLVE 清单执行 (D8 原名记账): 逐文件 cp -p 原名入备份根;
     * 命中为空 = 新增文件, 无可备份 (回滚时删除). 幂等: 已有条目跳过.
     */
    private void backup(ReleaseItem item, List<FilePlacement> plan, RemoteFileTransport t,
                        String backupRoot, long rowDeadline, ReleaseCommandLog logs) {
        List<ResolvedPlan> resolvedPlans = parseResolved(item);
        List<ReleaseSnapshots.FileEntry> entries = new ArrayList<>();
        // 前次清单 (补分发重入场景): 重跑 RESOLVE 命中的"旧文件"可能已是上次落位的新文件
        // (同名覆盖/版本改名 — 命中按 pattern 实况), 循环后须合并仍在盘的前次条目,
        // 否则真旧版备份被挤出 manifest, RESTORE_MANIFEST 回滚拿不到旧内容 (2026-11-25)
        List<ReleaseSnapshots.FileEntry> previousManifest =
                ReleaseSnapshots.parse(item.getBackupManifestJson());
        boolean any = false;
        execLogged(t, "mkdir -p -- " + ShellQuote.quote(backupRoot), remaining(rowDeadline),
                ReleaseItemStage.BACKUP, logs, ReleaseCommandLog.SOURCE_PLATFORM,
                ReleaseErrorCategory.BACKUP_FAILED);
        for (ResolvedPlan rp : resolvedPlans) {
            for (FileResolved fr : rp.files()) {
                for (String hitName : fr.willBackupNames()) {
                    any = true;
                    String targetPath = ReleasePaths.joinPath(fr.targetDir(), hitName);
                    String bakPath = ReleasePaths.backupFilePath(backupRoot, hitName);
                    if (pathExistsQuietly(t, bakPath)) {
                        // 幂等: 备份根已有同名条目 → 跳过 cp (重跑 RESOLVE 命中的"旧文件"
                        // 可能已是上次落位的新文件, 覆盖备份会毁掉真备份)
                        entries.add(new ReleaseSnapshots.FileEntry(targetPath, hitName,
                                statSizeQuietly(t, bakPath), -1L, bakPath,
                                remoteSha256Quietly(t, bakPath, statSizeQuietly(t, bakPath),
                                        ReleaseItemStage.BACKUP, logs, rowDeadline)));
                        continue;
                    }
                    backupOneFile(t, targetPath, bakPath, rowDeadline, logs);
                    long size = statSizeQuietly(t, bakPath);
                    entries.add(new ReleaseSnapshots.FileEntry(targetPath, hitName,
                            size, -1L, bakPath, remoteSha256Quietly(t, bakPath, size,
                            ReleaseItemStage.BACKUP, logs, rowDeadline)));
                }
            }
        }
        if (previousManifest != null) {
            java.util.Set<String> coveredBak = new java.util.HashSet<>();
            for (ReleaseSnapshots.FileEntry e : entries) {
                if (e.bakPath() != null) {
                    coveredBak.add(e.bakPath());
                }
            }
            for (ReleaseSnapshots.FileEntry prev : previousManifest) {
                // coveredBak.add 返回 false = 本轮已覆盖同一备份文件; 在盘才保留 (被人工清过的备份不复活)
                if (prev.bakPath() != null && coveredBak.add(prev.bakPath())
                        && pathExistsQuietly(t, prev.bakPath())) {
                    any = true;
                    entries.add(prev);
                }
            }
        }
        item.setBackupRoot(backupRoot);
        item.setBackupManifestJson(any ? ReleaseSnapshots.toJson(entries) : null);
        saveItem(item);
    }

    private void backupOneFile(RemoteFileTransport t, String targetPath, String bakPath,
                               long rowDeadline, ReleaseCommandLog logs) {
        execLogged(t, "mkdir -p -- " + ShellQuote.quote(ReleasePaths.parentOf(bakPath)),
                remaining(rowDeadline), ReleaseItemStage.BACKUP, logs,
                ReleaseCommandLog.SOURCE_PLATFORM, ReleaseErrorCategory.BACKUP_FAILED);
        execLogged(t, "cp -p -- " + ShellQuote.quote(targetPath) + " " + ShellQuote.quote(bakPath),
                remaining(rowDeadline), ReleaseItemStage.BACKUP, logs,
                ReleaseCommandLog.SOURCE_PLATFORM, ReleaseErrorCategory.BACKUP_FAILED);
    }

    // ============== 步 3 REPLACE (逐文件 + I12 补偿) ==============

    /**
     * 逐文件落位 + I12 行内补偿: 第 N 个文件失败 → 停止后续文件, 已落位文件按
     * 本次 backup_manifest 逐个恢复; 补偿也失败 → 文案标注「补偿未完成, 需人工核查」.
     * <p>
     * 配对键 = BACKUP 步记下的命中旧名 (hitName), <b>不是</b>落位后的新名 (artifactFile) —
     * 版本改名 (app-1.0.jar → app-2.0.jar) 时两者不同名, 按新名配对必然失配.
     * 每个成功落位的 fr 记下自己的 willBackupNames, 补偿时按旧名找备份 + 删新名 + cp 回原名.
     */
    void replaceAllWithCompensation(ReleaseItem item, List<FilePlacement> plan,
                                    String backupRoot, RemoteFileTransport t,
                                    long rowDeadline, ReleaseCommandLog logs) {
        List<ResolvedPlan> resolvedPlans = parseResolved(item);
        List<FileResolved> ordered = new ArrayList<>();
        for (ResolvedPlan rp : resolvedPlans) {
            ordered.addAll(rp.files());
        }
        List<ReleaseSnapshots.FileEntry> backupManifest =
                ReleaseSnapshots.parse(item.getBackupManifestJson());
        /** 已落位文件及其配对键 (hitName 列表) — I12 补偿的唯一真相源 */
        List<PlacedForCompensation> placed = new ArrayList<>();
        ReleaseRowSignals.RowFail firstFailure = null;
        for (FileResolved fr : ordered) {
            String tmpPath = tmpPathOf(item, fr);
            try {
                replaceOne(fr, tmpPath, t, rowDeadline, logs);
                placed.add(new PlacedForCompensation(
                        ReleasePaths.joinPath(fr.targetDir(), fr.artifactFile()),
                        fr.artifactFile(), fr.willBackupNames(), fr.targetDir()));
                // 落位成功清 tmp
                cleanupRemoteQuietly(t, tmpPath);
            } catch (ReleaseRowSignals.RowFail e) {
                firstFailure = e;
                break;   // I12: 停止后续文件
            }
        }
        if (firstFailure != null) {
            // I12 补偿: 删新名 + 按命中旧名从备份恢复 (零命中新增只删不恢复)
            String compensateMsg = compensate(placed, backupManifest, t, rowDeadline, logs);
            // 补偿后磁盘实况 = 旧文件恢复/新文件删除, 与落位清单相反 → FAILED 行不写基线,
            // 置 null 让下次 RESOLVE 重探 (last SUCCESS 行才作验账基线, FAILED 行本不该被引用)
            item.setAfterSnapshotJson(null);
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.REPLACE,
                    firstFailure.category(),
                    firstFailure.getMessage() + compensateMsg);
        }
        // 全量成功: after_snapshot = 本轮落位的新文件清单
        List<ReleaseSnapshots.FileEntry> afterSnapshot = placed.stream()
                .map(p -> new ReleaseSnapshots.FileEntry(p.newPath(), p.newName(), -1L, -1L))
                .toList();
        item.setAfterSnapshotJson(ReleaseSnapshots.toJson(afterSnapshot));
    }

    /** 已落位文件的补偿上下文 — 新名 (落位) + 旧名 (配对备份) + 目标目录 */
    private record PlacedForCompensation(String newPath, String newName,
                                         List<String> hitNames, String targetDir) {
    }

    /**
     * I12 补偿执行 — 双向: ①删除已落位的新名文件 ②按命中旧名从 backup_manifest 恢复到原名.
     * 零命中新增 (hitNames 空) 只删新名; 版本改名场景靠 hitName 配对, 不受 artifactFile 影响.
     */
    private String compensate(List<PlacedForCompensation> placed,
                              List<ReleaseSnapshots.FileEntry> backupManifest,
                              RemoteFileTransport t, long rowDeadline, ReleaseCommandLog logs) {
        if (placed.isEmpty()) {
            return " (I12 补偿: 无已落位文件)";
        }
        int ok = 0;
        int failed = 0;
        int removedNew = 0;
        for (PlacedForCompensation p : placed) {
            try {
                // ① 删除本次落位的新名文件 (含版本改名; 同名场景由 cp -p 覆盖回来)
                execLogged(t, "rm -f -- " + ShellQuote.quote(p.newPath()), remaining(rowDeadline),
                        ReleaseItemStage.REPLACE, logs, ReleaseCommandLog.SOURCE_PLATFORM,
                        ReleaseErrorCategory.REPLACE_FAILED);
                removedNew++;
                // ② 按命中旧名恢复 (每个 hitName 对应备份清单里的一条原名备份)
                for (String hitName : p.hitNames()) {
                    ReleaseSnapshots.FileEntry bak = backupManifest == null ? null : backupManifest.stream()
                            .filter(b -> b.name().equals(hitName)).findFirst().orElse(null);
                    if (bak == null) {
                        // 零命中新增 或 备份缺失 — 无旧文件可恢复, 新名已删即达一致状态
                        continue;
                    }
                    execLogged(t, "cp -p -- " + ShellQuote.quote(bak.bakPath()) + " "
                                    + ShellQuote.quote(ReleasePaths.joinPath(p.targetDir(), hitName)),
                            remaining(rowDeadline), ReleaseItemStage.REPLACE, logs,
                            ReleaseCommandLog.SOURCE_PLATFORM, ReleaseErrorCategory.REPLACE_FAILED);
                }
                ok++;
            } catch (Exception e) {
                log.warn("[release] I12 补偿失败 (新名 {}): {}", p.newName(), rootMessage(e));
                failed++;
            }
        }
        return failed == 0
                ? " (I12 补偿完成: 清理新文件 " + removedNew + " 个, 恢复旧文件 " + ok + " 组)"
                : " (I12 补偿未完成: 成功 " + ok + " 组, 失败 " + failed + " 组, 需人工核查)";
    }

    /**
     * 单文件落位: 删命中旧文件 (pattern 命中的全部旧版本) + mv -f 原子落位.
     * D3: 不再 mkdir -p targetDir — 落位目录不存在 = 路径写错, RESOLVE 已在
     * 创建/分发时阻断; 执行期目录消失则 mv/SFTP 写失败如实报 REPLACE_FAILED.
     */
    private void replaceOne(FileResolved fr, String tmpPath, RemoteFileTransport t,
                            long rowDeadline, ReleaseCommandLog logs) {
        String placedPath = ReleasePaths.joinPath(fr.targetDir(), fr.artifactFile());
        for (String hitName : fr.willBackupNames()) {
            String old = ReleasePaths.joinPath(fr.targetDir(), hitName);
            if (old.equals(placedPath)) {
                continue;   // 同名旧文件由 mv -f 覆盖, 不重复删
            }
            execLogged(t, "rm -f -- " + ShellQuote.quote(old), remaining(rowDeadline),
                    ReleaseItemStage.REPLACE, logs, ReleaseCommandLog.SOURCE_PLATFORM,
                    ReleaseErrorCategory.REPLACE_FAILED);
        }
        execLogged(t, "mv -f -- " + ShellQuote.quote(tmpPath) + " " + ShellQuote.quote(placedPath),
                remaining(rowDeadline), ReleaseItemStage.REPLACE, logs,
                ReleaseCommandLog.SOURCE_PLATFORM, ReleaseErrorCategory.REPLACE_FAILED);
    }

    /**
     * 机械回放落位 (2026-11-27 重写) — 按源行两份账逆放「本次发版触碰过的全部文件」:
     * <ol>
     *     <li>恢复: manifest 逐条 cp -p bakPath → 原名 (旧文件回到旧名字);
     *     每条先验 bakPath 在盘 — 缺失 = 备份被清理, 行 FAILED 点名 +
     *     提示经发布向导重发旧版本制品包 (不静默降级)</li>
     *     <li>删除新文件: after_snapshot 中 name ∉ manifest names 的条目 rm -f
     *     (版本改名的新文件 / 纯新增文件 — 发版前它们不存在或不是这个名字)</li>
     * </ol>
     * 幂等: 重跑恢复 = cp 覆盖回同名内容; 重跑删除 = rm -f 已删文件无害。
     */
    private void replaceByManifest(ReleaseItem item, RemoteFileTransport t,
                                   long rowDeadline, ReleaseCommandLog logs) {
        List<ReleaseSnapshots.FileEntry> manifest = ReleaseSnapshots.parse(item.getBackupManifestJson());
        List<ReleaseSnapshots.FileEntry> after = ReleaseSnapshots.parse(item.getAfterSnapshotJson());
        if (manifest == null && after == null) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.REPLACE,
                    ReleaseErrorCategory.RESOLVE_UNRESOLVED,
                    "回滚行无备份与落位账本记录, 无法机械回放");
        }
        java.util.Set<String> restoredNames = new java.util.HashSet<>();
        if (manifest != null) {
            for (ReleaseSnapshots.FileEntry e : manifest) {
                if (!pathExistsQuietly(t, e.bakPath())) {
                    throw new ReleaseRowSignals.RowFail(ReleaseItemStage.REPLACE,
                            ReleaseErrorCategory.REPLACE_FAILED,
                            "备份文件已不在盘上, 无法恢复: " + e.path()
                                    + " (备份 " + e.bakPath() + " 缺失); "
                                    + "请经发布向导重新发版旧版本制品包");
                }
                if (e.directory()) {
                    // 目录条目: 已回来则跳过 (重试幂等), 否则 mv 回原位
                    if (pathExistsQuietly(t, e.path())) {
                        restoredNames.add(e.name());
                        continue;
                    }
                    execLogged(t, "mv -- " + ShellQuote.quote(e.bakPath()) + " " + ShellQuote.quote(e.path()),
                            remaining(rowDeadline), ReleaseItemStage.REPLACE, logs,
                            ReleaseCommandLog.SOURCE_PLATFORM, ReleaseErrorCategory.REPLACE_FAILED);
                    restoredNames.add(e.name());
                    continue;
                }
                execLogged(t, "mkdir -p -- " + ShellQuote.quote(ReleasePaths.parentOf(e.path())),
                        remaining(rowDeadline), ReleaseItemStage.REPLACE, logs,
                        ReleaseCommandLog.SOURCE_PLATFORM, ReleaseErrorCategory.REPLACE_FAILED);
                execLogged(t, "cp -p -- " + ShellQuote.quote(e.bakPath()) + " " + ShellQuote.quote(e.path()),
                        remaining(rowDeadline), ReleaseItemStage.REPLACE, logs,
                        ReleaseCommandLog.SOURCE_PLATFORM, ReleaseErrorCategory.REPLACE_FAILED);
                restoredNames.add(e.name());
                if (e.sha256() != null) {
                    String restored = remoteSha256Quietly(t, e.path(), e.size(),
                            ReleaseItemStage.REPLACE, logs, rowDeadline);
                    if (restored == null || !restored.equalsIgnoreCase(e.sha256())) {
                        throw new ReleaseRowSignals.RowFail(ReleaseItemStage.REPLACE,
                                ReleaseErrorCategory.HASH_MISMATCH,
                                "恢复后指纹不符: " + e.path() + " (备份 " + shortHash(e.sha256())
                                        + " / 恢复后 " + (restored == null ? "无法计算" : shortHash(restored)) + ")");
                    }
                }
            }
        }
        // 删除本次发版新放的文件: after_snapshot 记账的文件, 若不是被恢复的
        // 旧名字 (版本改名新文件 / 纯新增), 发版前它们不存在 → 删除。
        // ⚠️ 不能用 e.directory() 过滤 — 正向 after_snapshot 以 size=-1 占位
        // (「未知大小」), 会被误判成目录条目全部跳过 (2026-11-27 实证)。
        // after_snapshot 记账的都是文件 (UNPACK 已删), 名字不在恢复集 → rm。
        if (after != null) {
            for (ReleaseSnapshots.FileEntry e : after) {
                if (restoredNames.contains(e.name())) {
                    continue;   // 被恢复的旧文件 (同名覆盖) 不动
                }
                execLogged(t, "rm -f -- " + ShellQuote.quote(e.path()),
                        remaining(rowDeadline), ReleaseItemStage.REPLACE, logs,
                        ReleaseCommandLog.SOURCE_PLATFORM, ReleaseErrorCategory.REPLACE_FAILED);
            }
        }
        // after_snapshot = 恢复后的实况 (下次 RESOLVE 的验账基线) —
        // 就是恢复的旧文件清单 (删除的新文件不在基线里)
        List<ReleaseSnapshots.FileEntry> baseline = new ArrayList<>();
        for (ReleaseSnapshots.FileEntry e : manifest == null ? List.<ReleaseSnapshots.FileEntry>of() : manifest) {
            if (e.directory()) {
                continue;
            }
            long size = statSizeQuietly(t, e.path());
            baseline.add(new ReleaseSnapshots.FileEntry(e.path(), e.name(), size, -1L));
        }
        item.setAfterSnapshotJson(baseline.isEmpty() ? null : ReleaseSnapshots.toJson(baseline));
    }

    // ============== 前置复核与装载 ==============

    private HostIdentity recheck(ReleaseItem item) {
        Host host = hostMapper.selectById(item.getHostId());
        if (host == null || host.getStatus() == HostStatus.DISABLED) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.STOP,
                    ReleaseErrorCategory.TARGET_CONNECT,
                    "目标主机 " + item.getIp() + " 已被禁用或已删除, 无法发版");
        }
        HostAccount account = accountMapper.selectById(item.getAccountId());
        if (account == null) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.STOP,
                    ReleaseErrorCategory.TARGET_AUTH,
                    "目标账号 " + item.getUsername() + "@" + item.getIp() + " 已被删除, 无法发版");
        }
        int port = host.getSshPort() != null ? host.getSshPort() : 22;
        return new HostIdentity(item.getIp(), item.getUsername(), port);
    }

    private List<FilePlacement> parsePlacement(ReleaseItem item) {
        PlacementSpec spec = JsonUtils.fromJson(item.getPlacementJson(), PlacementSpec.class);
        if (spec == null || spec.files() == null || spec.files().isEmpty()) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.STOP,
                    ReleaseErrorCategory.RESOLVE_UNRESOLVED,
                    "落位计划解析失败 (placement_json 无逐文件计划)");
        }
        return spec.files();
    }

    /**
     * 机械回放行判定 — placement_json 单文件名 restore (回滚行构造统一形状)
     * 且源行账本非空。回滚行的恢复完全按 backup_manifest + after_snapshot
     * 两份账逆放, 不重传制品包。
     */
    private boolean isRestore(ReleaseItem item) {
        PlacementSpec spec = JsonUtils.fromJson(item.getPlacementJson(), PlacementSpec.class);
        return spec != null && spec.files().size() == 1
                && "restore".equals(spec.files().get(0).artifactFile());
    }

    private ProcessManaged loadProcess(ReleaseItem item) {
        ProcessManaged process = restartSteps.loadProcessById(item.getProcessId());
        if (process == null) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.STOP,
                    ReleaseErrorCategory.RESOLVE_UNRESOLVED, "纳管记录不存在: " + item.getProcessId());
        }
        return process;
    }

    /** resolved_json → 执行计划 (分发段产出; 缺失 = 分发未完成, 如实失败) */
    private List<ResolvedPlan> parseResolved(ReleaseItem item) {
        if (item.getResolvedJson() == null || item.getResolvedJson().isBlank()) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.BACKUP,
                    ReleaseErrorCategory.RESOLVE_UNRESOLVED,
                    "行无分发解析结论 (resolved_json 缺失), 请先完成文件分发");
        }
        ResolvedPlan plan = JsonUtils.fromJson(item.getResolvedJson(), ResolvedPlan.class);
        if (plan == null || plan.files() == null || plan.files().isEmpty()) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.BACKUP,
                    ReleaseErrorCategory.RESOLVE_UNRESOLVED, "分发解析结论为空, 请先完成文件分发");
        }
        return List.of(plan);
    }

    /** tmp 路径重建 (与分发段同规则; 序号按文件在 plan 中的顺序 +1) */
    private String tmpPathOf(ReleaseItem item, FileResolved fr) {
        List<ResolvedPlan> plans = parseResolved(item);
        int seq = 0;
        for (ResolvedPlan rp : plans) {
            for (FileResolved f : rp.files()) {
                seq++;
                if (f.artifactFile().equals(fr.artifactFile())) {
                    return ReleasePaths.tmpPath(f.targetDir(), f.artifactFile(), item.getId() + "." + seq);
                }
            }
        }
        throw new ReleaseRowSignals.RowFail(ReleaseItemStage.REPLACE,
                ReleaseErrorCategory.REPLACE_FAILED, "文件 " + fr.artifactFile() + " 不在分发计划中");
    }

    /** 行级生效 deadline = min(start + 行预算, 任务级 deadline); 重启行无传输 (size null) */
    private long rowDeadlineOf(ReleaseItem item, ReleaseTask task, long startMs, ReleaseRunContext ctx) {
        long budgetMs = ReleaseTimeBudget.rowBudget(properties.getRelease(),
                properties.getProcess(), null,
                task == null ? null : task.getStopObserveSeconds()).toMillis();
        return Math.min(startMs + budgetMs, ctx.deadline.toEpochMilli());
    }
}

package io.github.alablan.stoneplus.release.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.release.dto.ReleaseListDirsRequest;
import io.github.alablan.stoneplus.release.dto.ReleaseListDirsVO;
import io.github.alablan.stoneplus.release.dto.ReleasePreviewProbeRequest;
import io.github.alablan.stoneplus.release.dto.ReleasePreviewProbeRequest.ProbeMode;
import io.github.alablan.stoneplus.release.dto.ReleasePreviewRequest;
import io.github.alablan.stoneplus.release.dto.ReleasePreviewVO;
import io.github.alablan.stoneplus.release.dto.ReleaseProbeVO;
import io.github.alablan.stoneplus.release.dto.ReleaseTaskCreateRequest.FileConfirm;
import io.github.alablan.stoneplus.release.dto.ReleaseTaskCreateRequest.InstanceConfirm;
import io.github.alablan.stoneplus.release.dto.ScopeInstance;
import io.github.alablan.stoneplus.release.entity.ReleaseArtifact;
import io.github.alablan.stoneplus.release.entity.ReleaseItem;
import io.github.alablan.stoneplus.release.mapper.ReleaseArtifactMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseItemMapper;
import io.github.alablan.stoneplus.release.placement.FilePlacement;
import io.github.alablan.stoneplus.release.placement.PlacementCache;
import io.github.alablan.stoneplus.release.placement.PlacementOverrides;
import io.github.alablan.stoneplus.release.placement.PlacementOverrides.Conflict;
import io.github.alablan.stoneplus.release.placement.PlacementOverrides.FileOverride;
import io.github.alablan.stoneplus.release.placement.PlacementOverrides.InstanceOverride;
import io.github.alablan.stoneplus.release.placement.PlacementProbe;
import io.github.alablan.stoneplus.release.placement.PlacementResolver;
import io.github.alablan.stoneplus.release.placement.PlacementResolver.ProbeRow;
import io.github.alablan.stoneplus.release.placement.PlacementSpec;
import io.github.alablan.stoneplus.release.placement.PlacementSpecValidator;
import io.github.alablan.stoneplus.release.placement.ResolvedFile;
import io.github.alablan.stoneplus.release.placement.ResolvedFiles;
import io.github.alablan.stoneplus.release.placement.TransportPlacementProbe;
import io.github.alablan.stoneplus.release.service.ArtifactService.ArtifactFileEntry;
import io.github.alablan.stoneplus.release.support.ReleaseSnapshots;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 无状态落位试算 (SPEC_RELEASE_ROLLBACK_V2 §4, D11 — 可重复不落库) — v2 逐文件.
 * <p>
 * <b>线程模型镜像 {@code FileDistPreflightService}</b>: 整体同步 /
 * 行级并发投 {@code sshExecutor} (秒级元数据探测本就是该池画像) /
 * 同身份 (host,account) 合并一条连接 + 锁内串行 (SftpClient 非线程安全) /
 * 单行异常行级标 unresolved 不拖整体. 探测操作只有 readDir/stat + 侦察限深 find
 * (深度 = release.probeDepth), 元数据级秒返回; 每次全量重探 (Always fresh).
 * 连接 <b>用完即关</b>: probe 结束 finally 统一 close.
 * <p>
 * D2 单值化后落位目录 = 用户指定的单个子目录; D5/D11: find 降级为统一
 * {@code probe} 端点的侦察建议 (目录清单 + 落位解析 + 侦察一次调用三件事,
 * 行内同一连接锁里做), 结果只作建议不参与落位决策.
 *
 * @author Yanglf
 */
@Slf4j
@Service
public class ReleasePreviewService {

    private final ReleaseArtifactMapper artifactMapper;
    private final ReleaseItemMapper itemMapper;
    private final ReleaseScopeResolver scopeResolver;
    private final RemoteFileTransportFactory transportFactory;
    private final StonePlusProperties properties;
    /**
     * 复用 sshExecutor (行级并发) — @RequiredArgsConstructor 不复制 @Qualifier 到构造参数
     * (FileDistPreflightService 实证坑), 手写构造器把 @Qualifier 放参数上.
     */
    private final Executor sshExecutor;

    public ReleasePreviewService(ReleaseArtifactMapper artifactMapper, ReleaseItemMapper itemMapper,
                                 ReleaseScopeResolver scopeResolver, RemoteFileTransportFactory transportFactory,
                                 StonePlusProperties properties,
                                 @Qualifier("sshExecutor") Executor sshExecutor) {
        this.artifactMapper = artifactMapper;
        this.itemMapper = itemMapper;
        this.scopeResolver = scopeResolver;
        this.transportFactory = transportFactory;
        this.properties = properties;
        this.sshExecutor = sshExecutor;
    }

    /**
     * 试算 (同步, 秒级): 范围解析 → 逐实例远端探测 → 逐文件落位解析 → 汇总.
     * DRAFT/空包制品 → 30_174 (I10); 影子 → 30_170.
     * <p>向导已改走 {@link #probe} (三合一); 本端点保留给既有调用方/IT.
     */
    public ReleasePreviewVO resolve(ReleasePreviewRequest request) {
        PlacementSpec spec = PlacementSpecValidator.validateRequired(request.placementDraft());
        ReleaseArtifact artifact = ReleaseTaskService.requireFinalizedUsable(
                artifactMapper.selectById(request.artifactId()));
        List<ScopeInstance> instances = scopeResolver.resolve(request.serviceId(), request.scope());
        List<FilePlacement> filePlacements = derivePlacements(spec, artifact);

        ReleaseProbeContext ctx = new ReleaseProbeContext(transportFactory);
        List<ReleasePreviewVO.Item> items;
        try {
            List<CompletableFuture<ReleasePreviewVO.Item>> futures = instances.stream()
                    .map(inst -> CompletableFuture.supplyAsync(
                            () -> probeRow(inst, spec, filePlacements, ctx), sshExecutor))
                    .toList();
            // 行内 catch 一切异常 → future 不 exceptional complete, join 即汇总
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
            items = futures.stream().map(CompletableFuture::join).toList();
        } finally {
            ctx.closeAll();
        }
        return new ReleasePreviewVO(items, groups(toRowRefs(items)));
    }

    /**
     * 分发前预演的「一次探测」(SPEC §7): 逐实例逐目录只读元数据快照.
     * <p>
     * 与 {@link #resolve} 同一线程模型 (行级并发 → 同身份锁内串行 → 统一关连接),
     * 但只做 stat+readDir, 不跑 pattern 匹配 / 侦察 — 前端拿到清单后本地
     * fnmatch 实时出命中, 输入停顿期间不发任何请求。单行建连失败仍返回该行
     * 全部目录 exists=false, 不拖垮其它实例。
     */
    public ReleaseListDirsVO listDirs(ReleaseListDirsRequest request) {
        // 与 resolve / 创建冻结共用同一道目录合法性门 (.. / 双斜杠 / 空表);
        // HTTP 契约 targetDirs[] 保持不变, 内部逐目录走单值 PlacementSpec (D2)
        if (request.targetDirs() == null || request.targetDirs().isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "落位目录至少填写一项");
        }
        for (String dir : request.targetDirs()) {
            PlacementSpecValidator.validateOptional(new PlacementSpec(dir, List.of()));
        }
        List<ScopeInstance> instances = scopeResolver.resolve(request.serviceId(), request.scope());
        ReleaseProbeContext ctx = new ReleaseProbeContext(transportFactory);
        List<ReleaseListDirsVO.Item> items;
        try {
            List<CompletableFuture<ReleaseListDirsVO.Item>> futures = instances.stream()
                    .map(inst -> CompletableFuture.supplyAsync(
                            () -> probeDirs(inst, request.targetDirs(), ctx), sshExecutor))
                    .toList();
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
            items = futures.stream().map(CompletableFuture::join).toList();
        } finally {
            ctx.closeAll();
        }
        return new ReleaseListDirsVO(items, java.time.Instant.now());
    }

    /** 单行逐目录探测 (sshExecutor 线程): 整行在身份锁内串行, 单目录失败降级为读不了 */
    private ReleaseListDirsVO.Item probeDirs(ScopeInstance inst, List<String> dirs, ReleaseProbeContext ctx) {
        HostIdentity identity = new HostIdentity(inst.ip(), inst.username());
        ReentrantLock lock = ctx.lockFor(identity);
        List<ReleaseListDirsVO.Dir> out = new ArrayList<>(dirs.size());
        lock.lock();
        try {
            for (String dir : dirs) {
                out.add(probeOneDir(inst, dir, ctx, identity));
            }
        } finally {
            lock.unlock();
        }
        return new ReleaseListDirsVO.Item(inst.processId(), inst.deployPath(), out);
    }

    /** 调用方已持该身份锁 — 只做 stat+readDir, 命中匹配留给前端本地 fnmatch */
    private ReleaseListDirsVO.Dir probeOneDir(ScopeInstance inst, String dir,
                                              ReleaseProbeContext ctx, HostIdentity identity) {
        String abs = PlacementResolver.joinDir(inst.deployPath(), dir);
        try {
            PlacementProbe probe = new TransportPlacementProbe(
                    ctx.transportFor(identity), properties.getFile().getProbeTimeout());
            PlacementProbe.DirSnapshot snap = probe.statDir(abs);
            List<ReleaseListDirsVO.Entry> entries = snap.readable()
                    ? snap.entries().stream()
                            .map(e -> new ReleaseListDirsVO.Entry(e.name(), e.size(), e.mtimeMillis()))
                            .toList()
                    : List.of();
            return new ReleaseListDirsVO.Dir(dir, abs, snap.exists(), snap.readable(), entries);
        } catch (Exception e) {
            // 建连/认证/未知异常: 该目录按「读不了」降级, 不拖其它实例/目录
            log.warn("[release] 目录清单探测失败: processId={}, {}@{} {}: {}",
                    inst.processId(), inst.username(), inst.ip(), abs, e.toString());
            return new ReleaseListDirsVO.Dir(dir, abs, false, false, List.of());
        }
    }

    // ============== probe (DESIGN_RELEASE_PLACEMENT_UX §3.4 三合一探测) ==============

    /**
     * 统一探测 (一次调用做三件事): 范围解析 → 一致性扫描 (D4, 不整体 400) →
     * 一轮行级并发, 每行同身份锁内串行做目录清单 / 落位解析 / 侦察.
     * 三件事各自降级互不拖垮; 不落库、不参与落位决策.
     */
    public ReleaseProbeVO probe(ReleasePreviewProbeRequest request) {
        PlacementSpec draft = PlacementSpecValidator.validateRequired(request.placementDraft());
        ReleaseArtifact artifact = ReleaseTaskService.requireFinalizedUsable(
                artifactMapper.selectById(request.artifactId()));
        List<ScopeInstance> instances = scopeResolver.resolve(request.serviceId(), request.scope());
        List<FilePlacement> defaultPlacements = derivePlacements(draft, artifact);
        // 侦察过滤式 = derivePlacements 补缺省后逐文件显式映射 (patterns 空 → [artifactFile]) 再并集,
        // 照字面"跑完 derivePlacements 就取并集"一条也匹配不到 (§3.4 契约)
        List<String> patterns = probePatterns(defaultPlacements);
        // 一致性扫描 (冲突写进该实例 Item, 不整体 400 — create 端才抛 10_001)
        Map<String, String> conflicts = new HashMap<>();
        for (Conflict c : PlacementOverrides.validateConsistency(
                toOverrides(request.confirms()), draft.targetDir())) {
            conflicts.put(c.processId(), c.reason());
        }
        boolean findOnly = request.mode() == ProbeMode.FIND_ONLY;
        // 逐实例覆盖按 pid 索引 (probeItem 行内取用)
        Map<String, InstanceOverride> overridesByPid = new HashMap<>();
        for (InstanceOverride o : toOverrides(request.confirms())) {
            overridesByPid.put(o.processId(), o);
        }

        ReleaseProbeContext ctx = new ReleaseProbeContext(transportFactory);
        List<ReleaseProbeVO.Item> items;
        try {
            List<CompletableFuture<ReleaseProbeVO.Item>> futures = instances.stream()
                    .map(inst -> CompletableFuture.supplyAsync(
                            () -> probeItem(inst, draft, defaultPlacements, patterns,
                                    conflicts, overridesByPid, findOnly, ctx), sshExecutor))
                    .toList();
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
            items = futures.stream().map(CompletableFuture::join).toList();
        } finally {
            ctx.closeAll();
        }
        return new ReleaseProbeVO(items,
                findOnly ? new ReleasePreviewVO.Groups(0, List.of(), List.of(), List.of())
                        : groups(toProbeRefs(items)),
                java.time.Instant.now());
    }

    /** probe 单行 (sshExecutor 线程): 同身份锁内串行, 行级 catch → 降级不拖整体 */
    private ReleaseProbeVO.Item probeItem(ScopeInstance inst, PlacementSpec draft,
                                          List<FilePlacement> defaultPlacements,
                                          List<String> patterns, Map<String, String> conflicts,
                                          Map<String, InstanceOverride> overridesByPid,
                                          boolean findOnly, ReleaseProbeContext ctx) {
        try {
            // 一致性冲突实例: 不发远端探测, dir 标不存在 + resolved 整行未解析
            String conflict = conflicts.get(inst.processId());
            if (conflict != null) {
                String abs = PlacementResolver.joinDir(inst.deployPath(), draft.targetDir());
                return new ReleaseProbeVO.Item(inst.processId(), inst.processName(), inst.ip(),
                        inst.deployPath(), inst.clusterNames(),
                        new PlacementResolver.DirProbe(draft.targetDir(), abs, false, false, List.of()),
                        unresolvedFiles(defaultPlacements, conflict), List.of(), false, null, null);
            }
            // 该实例冻结计划 = 包级缺省 + 逐文件覆盖 (与 create 同一 merge, §3.3 防漂移)
            List<FilePlacement> frozen = PlacementOverrides.merge(
                    defaultPlacements,
                    overridesByPid.get(inst.processId()) == null
                            ? List.of() : overridesByPid.get(inst.processId()).files(),
                    overridesByPid.get(inst.processId()) != null
                            && overridesByPid.get(inst.processId()).multiHitConfirmed());
            PlacementResolver.ResolveInput input = new PlacementResolver.ResolveInput(
                    inst.deployPath(), inst.execStart(), previousSnapshot(inst.processId()));
            PlacementSpec spec = new PlacementSpec(draft.targetDir(), frozen);
            HostIdentity identity = new HostIdentity(inst.ip(), inst.username());
            ReentrantLock lock = ctx.lockFor(identity);
            ProbeRow row;
            lock.lock();
            String ledgerDir = null;
            Boolean ledgerDirExists = null;
            try {
                PlacementProbe probe = new TransportPlacementProbe(
                        ctx.transportFor(identity), properties.getFile().getProbeTimeout());
                PlacementCache cache = PlacementResolver.newCache(probe);
                row = PlacementResolver.probeRow(spec, input, probe,
                        properties.getRelease().getProbeDepth(), patterns, cache);
                // 权威当前安装目录 (I4 账本 + 存在性校验, 锁内共享 cache — 与落位目录
                // 同目录时零额外远端调用): 无账本/多值无法唯一判定时如实给 null
                try {
                    String ledgerAbs = ledgerAbsDirOf(itemMapper.selectLatestSuccessByProcessId(inst.processId()));
                    if (ledgerAbs != null) {
                        ledgerDir = PlacementResolver.relDir(ledgerAbs, inst.deployPath());
                        ledgerDirExists = cache.statDir(ledgerAbs).exists();
                    }
                } catch (Exception ignore) {
                    // 账本目录尽力而为 — 不拖垮探测主路径
                }
            } finally {
                lock.unlock();
            }
            return new ReleaseProbeVO.Item(inst.processId(), inst.processName(), inst.ip(),
                    inst.deployPath(), inst.clusterNames(),
                    findOnly ? null : row.dir(),
                    findOnly ? null : row.resolved(),
                    row.findHits(), row.findTruncated(), ledgerDir, ledgerDirExists);
        } catch (Exception e) {
            log.warn("[release] probe 行探测异常: processId={}, {}@{}: {}",
                    inst.processId(), inst.username(), inst.ip(), e.toString());
            return new ReleaseProbeVO.Item(inst.processId(), inst.processName(), inst.ip(),
                    inst.deployPath(), inst.clusterNames(), null, null, List.of(), false, null, null);
        }
    }

    /**
     * 权威当前安装目录 (I4 账本): 该实例最新 SUCCESS 行冻结的落位目录 — 平台自己
     * 上次成功发布的位置, 比 find 候选可靠 (不猜文件名/不含历史版本)。逐文件
     * targetDir 全一致才输出单值; 多值 (历史人工改目录) / 无账本 → null, UI 显示
     * 「无平台记录」。
     */
    private static String ledgerAbsDirOf(ReleaseItem last) {
        if (last == null || last.getResolvedJson() == null || last.getResolvedJson().isBlank()) {
            return null;
        }
        try {
            DistributionRowExecutor.ResolvedPlan plan =
                    io.github.alablan.stoneplus.common.util.JsonUtils.fromJson(
                            last.getResolvedJson(), DistributionRowExecutor.ResolvedPlan.class);
            if (plan == null || plan.files() == null) {
                return null;
            }
            java.util.Set<String> dirs = new LinkedHashSet<>();
            for (DistributionRowExecutor.FileResolved f : plan.files()) {
                if (f.targetDir() != null) {
                    dirs.add(f.targetDir());
                }
            }
            return dirs.size() == 1 ? dirs.iterator().next() : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** 冲突实例的整行未解析 (逐文件一条 unresolved, UI 按实例标红) */
    private static ResolvedFiles unresolvedFiles(List<FilePlacement> placements, String reason) {
        List<ResolvedFile> files = placements.stream()
                .map(f -> new ResolvedFile(f.artifactFile(), null,
                        ResolvedFile.TargetDirSource.NONE, List.of(), false, List.of(),
                        io.github.alablan.stoneplus.release.placement.ResolvedPlacement.VersionCheck.NO_BASELINE,
                        reason))
                .toList();
        return new ResolvedFiles(files, false, false);
    }

    /** 侦察过滤式并集: patterns 空 → [artifactFile] 显式映射 (缺省精确名), 去重保序 */
    static List<String> probePatterns(List<FilePlacement> placements) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (FilePlacement f : placements) {
            out.addAll(f.patterns().isEmpty() ? List.of(f.artifactFile()) : f.patterns());
        }
        return List.copyOf(out);
    }

    /** dto.InstanceConfirm → 中立 InstanceOverride (PlacementOverrides 不依赖 dto 包) */
    static List<InstanceOverride> toOverrides(List<InstanceConfirm> confirms) {
        if (confirms == null) {
            return List.of();
        }
        List<InstanceOverride> out = new ArrayList<>(confirms.size());
        for (InstanceConfirm c : confirms) {
            if (c == null || c.processId() == null) {
                continue;
            }
            List<FileOverride> files = new ArrayList<>();
            if (c.files() != null) {
                for (FileConfirm fc : c.files()) {
                    if (fc != null && fc.fileName() != null) {
                        files.add(new FileOverride(fc.fileName(), fc.targetDir(),
                                fc.patterns(), fc.confirmedFiles()));
                    }
                }
            }
            out.add(new InstanceOverride(c.processId(), files, c.multiHitConfirmed()));
        }
        return out;
    }

    /**
     * 分发前预演的目录级 probe 单行 — 旧 probeRow 已改名 probePreviewRow.
     */
    private ReleasePreviewVO.Item probeRow(ScopeInstance inst, PlacementSpec spec,
                                           List<FilePlacement> filePlacements,
                                           ReleaseProbeContext ctx) {
        try {
            PlacementResolver.ResolveInput input = new PlacementResolver.ResolveInput(
                    inst.deployPath(), inst.execStart(), previousSnapshot(inst.processId()));
            ResolvedFiles resolved;
            HostIdentity identity = new HostIdentity(inst.ip(), inst.username());
            ReentrantLock lock = ctx.lockFor(identity);
            lock.lock();
            try {
                PlacementProbe probe = new TransportPlacementProbe(
                        ctx.transportFor(identity), properties.getFile().getProbeTimeout());
                resolved = PlacementResolver.resolveFiles(
                        new PlacementSpec(spec.targetDir(), filePlacements), input, probe);
            } finally {
                lock.unlock();
            }
            return new ReleasePreviewVO.Item(inst.processId(), inst.processName(), inst.ip(),
                    inst.deployPath(), inst.clusterNames(), resolved);
        } catch (BusinessException e) {
            // 建连/认证失败文案已带身份 (RemoteFileTransportFactory 三要素)
            return unresolvedPreviewItem(inst, e.getMessage());
        } catch (Exception e) {
            log.warn("[release] 试算行探测异常: processId={}, {}@{}: {}",
                    inst.processId(), inst.username(), inst.ip(), e.toString());
            return unresolvedPreviewItem(inst, "探测失败: " + e.getMessage());
        }
    }

    /**
     * 包级默认 + manifest → 逐文件计划 (v2 试算输入): 每包内文件一项 FilePlacement,
     * targetDir = 包级单值 (文件级覆盖由创建冻结的 confirms 带入).
     */
    static List<FilePlacement> derivePlacements(PlacementSpec spec, ReleaseArtifact artifact) {
        List<ArtifactFileEntry> manifestFiles = ArtifactService.parseManifest(artifact.getManifestJson());
        Map<String, FilePlacement> overrides = new LinkedHashMap<>();
        for (FilePlacement f : spec.files()) {
            overrides.put(f.artifactFile(), f);
        }
        List<FilePlacement> out = new ArrayList<>(manifestFiles.size());
        for (ArtifactFileEntry f : manifestFiles) {
            FilePlacement override = overrides.get(f.fileName());
            out.add(override != null ? override
                    : new FilePlacement(f.fileName(), null, List.of(), List.of()));
        }
        return out;
    }

    /** I4 验账基线: 该实例最新 SUCCESS 行的 after_snapshot (无 → null = 无基线) */
    private List<ReleaseSnapshots.FileEntry> previousSnapshot(String processId) {
        ReleaseItem last = itemMapper.selectLatestSuccessByProcessId(processId);
        return last == null ? null : ReleaseSnapshots.parse(last.getAfterSnapshotJson());
    }

    private ReleasePreviewVO.Item unresolvedPreviewItem(ScopeInstance inst, String reason) {
        ResolvedFiles unresolved = new ResolvedFiles(List.of(), false, false);
        return new ReleasePreviewVO.Item(inst.processId(), inst.processName(), inst.ip(),
                inst.deployPath(), inst.clusterNames(), unresolved);
    }

    /** 汇总: resolved=就绪台数, multiHit/unresolved/drift 为 processId 点名 */
    private ReleasePreviewVO.Groups groups(List<RowRef> rows) {
        List<String> multiHit = new ArrayList<>();
        List<String> unresolved = new ArrayList<>();
        List<String> drift = new ArrayList<>();
        long resolvedCount = 0;
        for (RowRef row : rows) {
            String pid = row.processId();
            ResolvedFiles r = row.resolved();
            if (r != null && r.allResolved()) {
                resolvedCount++;
            } else {
                unresolved.add(pid);
            }
            if (r != null && r.anyMultiHit()) {
                multiHit.add(pid);
            }
            if (r != null && r.files().stream()
                    .anyMatch(f -> f.fromVersionCheck()
                            == io.github.alablan.stoneplus.release.placement.ResolvedPlacement.VersionCheck.DRIFT)) {
                drift.add(pid);
            }
        }
        return new ReleasePreviewVO.Groups(resolvedCount, multiHit, unresolved, drift);
    }

    /** preview / probe 两套 Item 的公共投影 (分组汇总共用) */
    private record RowRef(String processId, ResolvedFiles resolved) {
    }

    private static List<RowRef> toRowRefs(List<ReleasePreviewVO.Item> items) {
        return items.stream().map(i -> new RowRef(i.processId(), i.resolved())).toList();
    }

    private static List<RowRef> toProbeRefs(List<ReleaseProbeVO.Item> items) {
        return items.stream().map(i -> new RowRef(i.processId(), i.resolved())).toList();
    }
}

package io.github.alablan.stoneplus.release.service;

import io.github.alablan.stoneplus.auth.OperatorUtils;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.release.dto.CurrentVersionVO;
import io.github.alablan.stoneplus.release.dto.ReleaseArtifactVO;
import io.github.alablan.stoneplus.release.dto.ReleaseBatchVO;
import io.github.alablan.stoneplus.release.dto.ReleaseItemDetailVO;
import io.github.alablan.stoneplus.release.dto.ReleaseItemVO;
import io.github.alablan.stoneplus.release.dto.ReleasePreviewRequest.ScopeSpec;
import io.github.alablan.stoneplus.release.dto.ReleaseRollbackVO;
import io.github.alablan.stoneplus.release.dto.ReleaseTaskCreateRequest;
import io.github.alablan.stoneplus.release.dto.ReleaseTaskCreateRequest.FileConfirm;
import io.github.alablan.stoneplus.release.dto.ReleaseTaskCreateRequest.InstanceConfirm;
import io.github.alablan.stoneplus.release.dto.ReleaseTaskDetailVO;
import io.github.alablan.stoneplus.release.dto.ReleaseTaskDetailVO.RollbackSummary;
import io.github.alablan.stoneplus.release.dto.ReleaseTaskVO;
import io.github.alablan.stoneplus.release.dto.ScopeInstance;
import io.github.alablan.stoneplus.release.entity.ReleaseArtifact;
import io.github.alablan.stoneplus.release.entity.ReleaseBatch;
import io.github.alablan.stoneplus.release.entity.ReleaseItem;
import io.github.alablan.stoneplus.release.entity.ReleaseTask;
import io.github.alablan.stoneplus.release.enums.ReleaseArtifactSource;
import io.github.alablan.stoneplus.release.enums.ReleaseBatchStatus;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStatus;
import io.github.alablan.stoneplus.release.enums.ReleasePhase;
import io.github.alablan.stoneplus.release.enums.ReleaseScopeType;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskKind;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskStatus;
import io.github.alablan.stoneplus.release.mapper.ReleaseArtifactMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseBatchMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseItemMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseTaskMapper;
import io.github.alablan.stoneplus.release.placement.FilePlacement;
import io.github.alablan.stoneplus.release.placement.PlacementOverrides;
import io.github.alablan.stoneplus.release.placement.PlacementSpec;
import io.github.alablan.stoneplus.release.placement.PlacementSpecValidator;
import io.github.alablan.stoneplus.release.placement.PlacementProbe;
import io.github.alablan.stoneplus.release.placement.PlacementResolver;
import io.github.alablan.stoneplus.release.placement.ResolvedFile;
import io.github.alablan.stoneplus.release.placement.ResolvedFiles;
import io.github.alablan.stoneplus.release.placement.TransportPlacementProbe;
import io.github.alablan.stoneplus.release.service.ArtifactService.ArtifactFileEntry;
import io.github.alablan.stoneplus.release.support.ReleaseSnapshots;
import io.github.alablan.stoneplus.release.support.RollbackCandidates;
import io.github.alablan.stoneplus.release.support.RollbackCandidates.RollbackDecision;
import io.github.alablan.stoneplus.release.support.RollbackCandidates.RollbackMethod;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.topology.entity.TopoService;
import io.github.alablan.stoneplus.topology.mapper.TopoServiceMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 发布单生命周期编排 (SPEC_RELEASE_ROLLBACK_V2 §5.1/§6/§8/§10) — v2:
 * 创建即冻结 (逐文件落位 + 发布单元自动分批) / 详情三读 / 删除 / 回滚单生成 /
 * 当前版本台账. distribute/restart/cancel 直调
 * {@link ReleaseExecuteService} (v2 已含两段门), 本类不重复实现.
 * <p>
 * 创建即冻结: 范围解析 (30_165/166) → I10 包引用门 (FINALIZED + file_count ≥ 1)
 * → I3 创建时点互斥 → 逐实例终解析 (PlacementResolver 重探, 与试算确认回传比对,
 * 不一致 30_167 逐实例点名) → from_version 解析 (仅账本) → 发布单元自动分批
 * (P10: 批 = 服务集×集群, 「未分组」收留) → 同事务建 task(DRAFT)+batches+items.
 * <p>
 * 回滚单 (§10): 前置校验 → 非终态源单先取消 → 逐行分档 → 同事务建单建行 →
 * 自动驱动 (v2: 创建即 distribute → 自动 restart, 单批 AUTO + CONTINUE, 应急速度优先).
 *
 * @author Yanglf
 */
@Slf4j
@Service
public class ReleaseTaskService {

    /** 台账反查一次请求的 processIds 上限 (对齐 max-items 常量) */
    private static final int CURRENT_VERSIONS_CAP = 200;
    /** 30_167 点名聚合上限 (超出部分以「等 N 台」收尾, 防错误消息爆 500 字段) */
    private static final int STALE_NAME_LIMIT = 5;
    /** 滚动间隔合法档位 (I13, P14 已拍板: 固定档位单选) */
    private static final Set<Integer> ROLLING_INTERVAL_CHOICES = Set.of(0, 15, 30, 60, 120, 300);

    private final ReleaseTaskMapper taskMapper;
    private final ReleaseBatchMapper batchMapper;
    private final ReleaseItemMapper itemMapper;
    private final ReleaseArtifactMapper artifactMapper;
    private final TopoServiceMapper topoServiceMapper;
    private final ProcessManagedMapper processManagedMapper;
    private final ReleaseScopeResolver scopeResolver;
    private final ReleaseExecuteService executeService;
    private final RemoteFileTransportFactory transportFactory;
    private final StonePlusProperties properties;
    /** 行级并发探测复用 sshExecutor (秒级元数据命令画像, 与试算同款) */
    private final Executor sshExecutor;

    public ReleaseTaskService(ReleaseTaskMapper taskMapper, ReleaseBatchMapper batchMapper,
                              ReleaseItemMapper itemMapper, ReleaseArtifactMapper artifactMapper,
                              TopoServiceMapper topoServiceMapper, ProcessManagedMapper processManagedMapper,
                              ReleaseScopeResolver scopeResolver, ReleaseExecuteService executeService,
                              RemoteFileTransportFactory transportFactory, StonePlusProperties properties,
                              @Qualifier("sshExecutor") Executor sshExecutor) {
        this.taskMapper = taskMapper;
        this.batchMapper = batchMapper;
        this.itemMapper = itemMapper;
        this.artifactMapper = artifactMapper;
        this.topoServiceMapper = topoServiceMapper;
        this.processManagedMapper = processManagedMapper;
        this.scopeResolver = scopeResolver;
        this.executeService = executeService;
        this.transportFactory = transportFactory;
        this.properties = properties;
        this.sshExecutor = sshExecutor;
    }

    // ============== 创建即冻结 (D14 第一段) ==============

    /**
     * 创建发布单 (DRAFT). 终解析重探失败 → 30_167 (前端引导回试算, 绝不带病冻结).
     * SSH 探测在事务内: 秒级元数据探测, 换取「解析-冻结」单事务原子性.
     */
    @Transactional(rollbackFor = Exception.class)
    public ReleaseTaskVO create(ReleaseTaskCreateRequest request) {
        ReleaseTaskKind kind = request.kind() == null ? ReleaseTaskKind.DEPLOY : request.kind();
        if (kind == ReleaseTaskKind.ROLLBACK) {
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE, "回滚单请通过发布单详情页的回滚入口生成");
        }
        if (topoServiceMapper.selectById(request.serviceId()) == null) {
            throw new BusinessException(ResultCode.TOPOLOGY_SERVICE_NOT_FOUND);
        }
        // I13: 滚动间隔档位校验 (P14)
        int rolling = request.rollingIntervalSeconds() == null
                ? 0 : request.rollingIntervalSeconds();
        if (!ROLLING_INTERVAL_CHOICES.contains(rolling)) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "滚动间隔仅支持 " + ROLLING_INTERVAL_CHOICES + " 秒档位 (0=并行)");
        }
        // 停止观察窗档位: NULL=跟随配置; 显式 0 (单轮裁决) 或 1-120 秒 (镜像 process stop 端点)
        Integer stopObserve = request.stopObserveSeconds();
        if (stopObserve != null && (stopObserve < 0 || stopObserve > 120)) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "停止观察窗仅支持 0 (单轮裁决) 或 1-120 秒, 留空跟随系统默认");
        }
        PlacementSpec base = PlacementSpecValidator.validateRequired(request.placementDefault());
        ReleaseArtifact artifact = requireFinalizedUsable(request.artifactId());

        // 1. 范围解析 (30_165/30_166 由 resolver 抛)
        List<ScopeInstance> instances = scopeResolver.resolve(request.serviceId(), request.scope());
        // 2. I3 创建时点互斥 (提示在途单号)
        String activeId = taskMapper.selectActiveTaskId(request.serviceId());
        if (activeId != null) {
            throw new BusinessException(ResultCode.RELEASE_SERVICE_BUSY,
                    "该服务集已有在途发布单 #" + activeId + ", 请等待其终态后再创建");
        }
        // 3. 同行目录一致性扫描 (D4, 纯内存前置 — resolveRow 抛的异常会被行级 catch
        //    吞成 30_167, 一致性违例必须在这里以 10_001 点名实例+冲突目录)
        List<PlacementOverrides.Conflict> conflicts = PlacementOverrides.validateConsistency(
                ReleasePreviewService.toOverrides(request.confirms()), base.targetDir());
        if (!conflicts.isEmpty()) {
            String named = conflicts.stream()
                    .map(c -> "实例 " + c.processId() + ": " + c.reason())
                    .limit(STALE_NAME_LIMIT)
                    .collect(Collectors.joining("; "));
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "落位目录不一致 (一台机器的一个版本包只能放一个位置): " + named);
        }
        // 4. 逐实例终解析 (与试算确认回传比对)
        Map<String, InstanceConfirm> confirms = new HashMap<>();
        for (InstanceConfirm c : request.confirms()) {
            if (c != null && c.processId() != null) {
                confirms.put(c.processId(), c);
            }
        }
        List<FilePlacement> defaultPlacements = ReleasePreviewService.derivePlacements(base, artifact);
        List<RowResolution> resolutions = resolveAll(instances, base, defaultPlacements, confirms);
        List<String> stale = resolutions.stream().filter(r -> r.staleReason() != null)
                .map(r -> r.inst().processName() + "(" + r.inst().ip() + "): " + r.staleReason())
                .toList();
        if (!stale.isEmpty()) {
            throw new BusinessException(ResultCode.RELEASE_RESOLVE_STALE, summarizeStale(stale));
        }
        // 4. from_version 解析 (仅账本 — SPEC v1 §5.5 影子补账不实施, 偏差已记录)
        Map<String, ReleaseItem> ledger = new HashMap<>();
        for (ScopeInstance inst : instances) {
            ledger.put(inst.processId(), itemMapper.selectLatestSuccessByProcessId(inst.processId()));
        }
        // 5. 发布单元自动分批 (P10: 批 = 服务集×集群, 「未分组」收留)
        List<BatchAssignment> batches = assignBatchesByUnit(instances);
        // 6. 同事务落 task(DRAFT) + batches + items
        String taskId = String.valueOf(IdWorker.getId());
        insertTask(taskId, request, kind, base, batches.size(), instances.size(), rolling);
        List<ReleaseBatch> batchRows = insertBatches(taskId, batches);
        insertItems(taskId, batchRows, batches, base, resolutions, artifact, confirms, ledger);

        log.info("[release] 发布单已冻结: id={}, serviceId={}, kind={}, instances={}, batches={}, rolling={}s",
                taskId, request.serviceId(), kind, instances.size(), batches.size(), rolling);
        return toTaskVO(taskMapper.selectById(taskId));
    }

    /** I10 包引用门: FINALIZED + file_count ≥ 1 (影子/空包 → 30_170/30_174) */
    static ReleaseArtifact requireFinalizedUsable(String artifactId, ReleaseArtifactMapper mapper) {
        ReleaseArtifact artifact = mapper.selectById(artifactId);
        return requireFinalizedUsable(artifact);
    }

    /** I10 核心判定 (preview/task 共用) */
    static ReleaseArtifact requireFinalizedUsable(ReleaseArtifact artifact) {
        if (artifact == null) {
            throw new BusinessException(ResultCode.RELEASE_ARTIFACT_NOT_FOUND);
        }
        if (artifact.getSource() != ReleaseArtifactSource.UPLOADED) {
            throw new BusinessException(ResultCode.RELEASE_ARTIFACT_FILE_MISSING,
                    "制品 " + artifact.getArtifactVersion() + " 为存量登记 (平台无文件), 不能作为发版目标");
        }
        if (artifact.getStatus() != io.github.alablan.stoneplus.release.enums.ReleaseArtifactStatus.FINALIZED
                || artifact.getFileCount() == null || artifact.getFileCount() < 1) {
            throw new BusinessException(ResultCode.RELEASE_ARTIFACT_NOT_FINALIZED,
                    "制品包未定稿或为空 (file_count="
                            + (artifact.getFileCount() == null ? 0 : artifact.getFileCount())
                            + "), 请先在制品库完成定稿");
        }
        return artifact;
    }

    private ReleaseArtifact requireFinalizedUsable(String artifactId) {
        return requireFinalizedUsable(artifactId, artifactMapper);
    }

    /** 单行终解析结论: staleReason 非 null = 30_167 点名; frozen = 冻结进 placement_json 的计划 */
    private record RowResolution(ScopeInstance inst, List<FilePlacement> frozen,
                                 ResolvedFiles resolved, String staleReason) {
    }

    /** 逐实例终解析 (行级并发投 sshExecutor, 同身份锁内串行; 结束统一关连接) */
    private List<RowResolution> resolveAll(List<ScopeInstance> instances,
                                           PlacementSpec base,
                                           List<FilePlacement> defaultPlacements,
                                           Map<String, InstanceConfirm> confirms) {
        ReleaseProbeContext ctx = new ReleaseProbeContext(transportFactory);
        try {
            List<CompletableFuture<RowResolution>> futures = instances.stream()
                    .map(inst -> CompletableFuture.supplyAsync(
                            () -> resolveRow(inst, base, defaultPlacements, confirms.get(inst.processId()), ctx),
                            sshExecutor))
                    .toList();
            // resolveRow 行内 catch 一切异常 → 归为 stale, future 不 exceptional complete
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
            return futures.stream().map(CompletableFuture::join).toList();
        } finally {
            ctx.closeAll();
        }
    }

    /**
     * 单实例终解析 (v2 逐文件) — D7/§4:
     * <ul>
     *     <li>confirm 带 multiHitConfirmed: 文件级 confirmedFiles 冻结重探,
     *     命中须与确认清单完全一致</li>
     *     <li>否则: 未解析 / 多命中未确认 → stale; (有回显时) 命中清单与试算
     *     不一致 → stale</li>
     * </ul>
     * 验账漂移 (DRIFT) 只告警不阻断 — 与试算语义一致.
     */
    private RowResolution resolveRow(ScopeInstance inst, PlacementSpec base,
                                     List<FilePlacement> defaultPlacements,
                                     InstanceConfirm confirm, ReleaseProbeContext ctx) {
        try {
            // 冻结计划 = 包级缺省 + 逐文件覆盖 (confirm.files) — merge 收口在
            // PlacementOverrides (与 probe/create 同规则; 一致性/语法违例已在
            // create 前置扫描以 10_001 拦掉, 走不到这里的行级 catch)
            List<PlacementOverrides.FileOverride> overrides = new ArrayList<>();
            if (confirm != null && confirm.files() != null) {
                for (FileConfirm fc : confirm.files()) {
                    if (fc != null && fc.fileName() != null) {
                        overrides.add(new PlacementOverrides.FileOverride(
                                fc.fileName(), fc.targetDir(), fc.patterns(), fc.confirmedFiles()));
                    }
                }
            }
            List<FilePlacement> frozen = PlacementOverrides.merge(
                    defaultPlacements, overrides, confirm != null && confirm.multiHitConfirmed());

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
                        new PlacementSpec(base.targetDir(), frozen), input, probe);
            } finally {
                lock.unlock();
            }

            // 比对与冻结判定 (逐文件)
            if (!resolved.allResolved()) {
                List<String> reasons = resolved.files().stream()
                        .filter(f -> !f.resolved())
                        .map(f -> f.artifactFile() + ": " + f.unresolvedReason())
                        .toList();
                return new RowResolution(inst, frozen, resolved, "未解析: " + reasons);
            }
            if (resolved.anyMultiHit()) {
                List<String> names = resolved.files().stream()
                        .filter(ResolvedFile::multiHit)
                        .map(f -> f.artifactFile() + " 命中 " + f.hitFiles().size() + " 个")
                        .toList();
                return new RowResolution(inst, frozen, resolved, "存在未确认多命中: " + names);
            }
            // 回显漂移比对 (confirm 带 files 时逐文件比命中清单)
            if (confirm != null && confirm.files() != null && !confirm.files().isEmpty()) {
                Map<String, List<String>> echoByFile = new HashMap<>();
                for (FileConfirm fc : confirm.files()) {
                    echoByFile.put(fc.fileName(), fc.confirmedFiles() == null
                            || fc.confirmedFiles().isEmpty() ? null : fc.confirmedFiles());
                }
                for (ResolvedFile f : resolved.files()) {
                    List<String> echo = echoByFile.get(f.artifactFile());
                    if (echo == null) {
                        continue;   // 单命中/新增文件无清单可比
                    }
                    List<String> hits = f.hitFiles().stream()
                            .map(io.github.alablan.stoneplus.release.placement.ResolvedPlacement.FileHit::name)
                            .toList();
                    if (!sameNameSet(hits, echo)) {
                        return new RowResolution(inst, frozen, resolved,
                                "命中清单与确认不一致: " + f.artifactFile()
                                        + " 确认 " + echo + ", 实况 " + hits);
                    }
                }
            }
            return new RowResolution(inst, frozen, resolved, null);
        } catch (Exception e) {
            log.warn("[release] 终解析行探测异常: processId={}, {}@{}: {}",
                    inst.processId(), inst.username(), inst.ip(), e.toString(), e);
            return new RowResolution(inst, List.of(), null, "探测失败: " + rootMessage(e));
        }
    }

    /** 名字集合比对 (顺序无关 — readDir 序不稳定; 重复名不可能, 目录条目唯一) */
    private static boolean sameNameSet(List<String> a, List<String> b) {
        return a.size() == b.size() && new HashSet<>(a).containsAll(b);
    }

    private static String summarizeStale(List<String> stale) {
        String head = "远端实况与试算不一致, 请重新探测后再生成发布单";
        if (stale.size() <= STALE_NAME_LIMIT) {
            return head + ": " + String.join("; ", stale);
        }
        return head + ": " + String.join("; ", stale.subList(0, STALE_NAME_LIMIT))
                + "; 等共 " + stale.size() + " 台";
    }

    /** I4 验账基线: 该实例最新 SUCCESS 行的 after_snapshot (无 → null) */
    private List<ReleaseSnapshots.FileEntry> previousSnapshot(String processId) {
        ReleaseItem last = itemMapper.selectLatestSuccessByProcessId(processId);
        return last == null ? null : ReleaseSnapshots.parse(last.getAfterSnapshotJson());
    }

    // ============== 发布单元自动分批 (P10) ==============

    /** 批次划分结果: 批名 + 该批实例 (保持范围解析顺序) */
    private record BatchAssignment(String name,
                                   List<ScopeInstance> instances) {
    }

    /**
     * 批次 = 发布单元 (服务集×集群) 自动划分: 按实例首个集群名分组 (首现顺序),
     * 未加入集群的实例归「未分组」批. 批间无闸门 (单元间并行推进, 2026-11-25 简化).
     */
    private List<BatchAssignment> assignBatchesByUnit(List<ScopeInstance> instances) {
        Map<String, ScopeInstance> byPid = instances.stream()
                .collect(Collectors.toMap(ScopeInstance::processId, Function.identity(), (a, b) -> a));
        // 集群 id → 名 (取实例并行数组首项; ids/names 同源)
        Map<String, String> clusterNames = new LinkedHashMap<>();
        Map<String, List<ScopeInstance>> byClusterId = new LinkedHashMap<>();
        List<ScopeInstance> ungrouped = new ArrayList<>();
        for (ScopeInstance inst : instances) {
            List<String> ids = clusterIdsOf(inst);
            if (ids.isEmpty()) {
                ungrouped.add(inst);
                continue;
            }
            // 多集群归属实例取首个 (v2 简化: 发布单元按首归属)
            String first = ids.get(0);
            clusterNames.computeIfAbsent(first, k -> clusterNameOf(inst, first));
            byClusterId.computeIfAbsent(first, k -> new ArrayList<>()).add(inst);
        }
        List<BatchAssignment> out = new ArrayList<>();
        for (Map.Entry<String, List<ScopeInstance>> e : byClusterId.entrySet()) {
            out.add(new BatchAssignment(clusterNames.get(e.getKey()), e.getValue()));
        }
        if (!ungrouped.isEmpty()) {
            out.add(new BatchAssignment("未分组", ungrouped));
        }
        if (out.isEmpty()) {
            throw new BusinessException(ResultCode.RELEASE_SCOPE_EMPTY);
        }
        // 防御: 实例不能丢 (byPid 全覆盖)
        Set<String> assigned = out.stream().flatMap(b -> b.instances().stream())
                .map(ScopeInstance::processId).collect(Collectors.toSet());
        if (assigned.size() != instances.size()) {
            throw new BusinessException(ResultCode.RELEASE_SCOPE_INVALID, "批次划分实例丢失");
        }
        return out;
    }

    /** ScopeInstance.clusterIds (实例并行数组) — dto 未带 id 时按名字兜底分批 */
    private List<String> clusterIdsOf(ScopeInstance inst) {
        return inst.clusterNames().isEmpty() ? List.of() : List.of(inst.clusterNames().get(0));
    }

    private String clusterNameOf(ScopeInstance inst, String clusterId) {
        return clusterId;   // v2 简化: 无独立 clusterIds 时以首集群名作 key
    }

    // ============== 冻结落库 ==============

    private void insertTask(String taskId, ReleaseTaskCreateRequest request, ReleaseTaskKind kind,
                            PlacementSpec base, int batchCount, int totalCount, int rolling) {
        ReleaseTask task = new ReleaseTask();
        task.setId(taskId);
        task.setServiceId(request.serviceId());
        task.setName(blankToNull(request.name()));
        task.setArtifactId(request.artifactId());
        task.setKind(kind);
        task.setScopeType(request.scope().type());
        task.setScopeJson(JsonUtils.toJson(request.scope()));
        task.setPlacementDefaultJson(JsonUtils.toJson(base));
        task.setBatchCount(batchCount);
        task.setVerifyProbeCount(request.verifyProbeCount() != null && request.verifyProbeCount() > 0
                ? request.verifyProbeCount() : properties.getRelease().getVerifyProbeCount());
        task.setRollingIntervalSeconds(rolling);
        // 停止策略: 显式值随单冻结; NULL 保留 (执行期回退全局默认)
        task.setStopMode(request.stopMode());
        task.setStopObserveSeconds(request.stopObserveSeconds());
        task.setStatus(ReleaseTaskStatus.DRAFT);
        task.setCurrentPhase(ReleasePhase.DISTRIBUTION);
        task.setResolveStatus("RESOLVED");
        task.setTotalCount(totalCount);
        task.setSuccessCount(0);
        task.setFailedCount(0);
        task.setSkippedCount(0);
        task.setCancelledCount(0);
        task.setOperator(OperatorUtils.currentUsername());
        taskMapper.insert(task);
    }

    private List<ReleaseBatch> insertBatches(String taskId, List<BatchAssignment> batches) {
        Instant now = Instant.now();
        List<ReleaseBatch> batchRows = new ArrayList<>(batches.size());
        for (int i = 0; i < batches.size(); i++) {
            BatchAssignment assignment = batches.get(i);
            ReleaseBatch batch = new ReleaseBatch();
            batch.setId(String.valueOf(IdWorker.getId()));
            batch.setReleaseId(taskId);
            batch.setSeq(i + 1);
            batch.setName(blankToNull(assignment.name()));
            batch.setItemCount(assignment.instances().size());
            batch.setStatus(ReleaseBatchStatus.PENDING);
            batch.setCreateTime(now);
            batchMapper.insert(batch);
            batchRows.add(batch);
        }
        return batchRows;
    }

    private void insertItems(String taskId, List<ReleaseBatch> batchRows, List<BatchAssignment> batches,
                             PlacementSpec base,
                             List<RowResolution> resolutions, ReleaseArtifact artifact,
                             Map<String, InstanceConfirm> confirms, Map<String, ReleaseItem> ledger) {
        Map<String, RowResolution> byPid = resolutions.stream()
                .collect(Collectors.toMap(r -> r.inst().processId(), Function.identity(), (a, b) -> a));
        List<ReleaseItem> rows = new ArrayList<>();
        Instant now = Instant.now();
        for (int i = 0; i < batches.size(); i++) {
            ReleaseBatch batch = batchRows.get(i);
            for (ScopeInstance inst : batches.get(i).instances()) {
                RowResolution resolution = byPid.get(inst.processId());
                ReleaseItem item = new ReleaseItem();
                item.setId(String.valueOf(IdWorker.getId()));
                item.setReleaseId(taskId);
                item.setBatchId(batch.getId());
                item.setRowNum(rows.size() + 1);
                item.setProcessId(inst.processId());
                item.setHostId(inst.hostId());
                item.setAccountId(inst.accountId());
                item.setIp(inst.ip());
                item.setUsername(inst.username());
                item.setDeployPath(inst.deployPath());
                item.setServiceId(artifact.getServiceId());
                item.setClusterNamesJson(JsonUtils.toJson(inst.clusterNames()));
                // 冻结 placement: 包级单值目录 + 逐文件计划 (P4/P7: action 恒 REPLACE_FILE)
                item.setPlacementJson(JsonUtils.toJson(
                        new PlacementSpec(base.targetDir(), resolution.frozen())));
                ReleaseItem last = ledger.get(inst.processId());
                item.setFromArtifactId(last == null ? null : last.getToArtifactId());
                item.setFromVersion(last == null ? null : last.getToVersion());
                item.setToArtifactId(artifact.getId());
                item.setToVersion(artifact.getArtifactVersion());
                item.setStatus(ReleaseItemStatus.PENDING);
                item.setBytesTransferred(0L);
                item.setCreateTime(now);   // batchInsert 不走 AuditFillHandler, 必须显式
                rows.add(item);
            }
        }
        itemMapper.batchInsert(rows);
    }

    // ============== 详情三读 / 分页 ==============

    /** 发布单详情 (task + batches + 回滚上下文按钮态) */
    public ReleaseTaskDetailVO detail(String id) {
        ReleaseTask task = requireTask(id);
        List<ReleaseBatchVO> batches = batchMapper.selectByReleaseId(id).stream()
                .map(this::toBatchVO).toList();
        return new ReleaseTaskDetailVO(toTaskVO(task), batches, rollbackSummary(task));
    }

    /** 发布单分页 (serviceId/status/kind 过滤, keyword 模糊匹配发布单名) */
    public PageResult<ReleaseTaskVO> page(PageQuery query, String serviceId, String status,
                                          String kind, String keyword) {
        // MP 条件布尔不短路取值 — keyword 先归一, 防 null 进 like 取值点
        String kw = keyword == null || keyword.isBlank() ? null : keyword.trim();
        LambdaQueryWrapper<ReleaseTask> wrapper = new LambdaQueryWrapper<ReleaseTask>()
                .eq(serviceId != null && !serviceId.isBlank(), ReleaseTask::getServiceId, serviceId)
                .eq(status != null && !status.isBlank(), ReleaseTask::getStatus, parseEnum(
                        ReleaseTaskStatus.class, status, "status"))
                .eq(kind != null && !kind.isBlank(), ReleaseTask::getKind, parseEnum(
                        ReleaseTaskKind.class, kind, "kind"))
                .like(kw != null, ReleaseTask::getName, kw)
                .orderByDesc(ReleaseTask::getCreateTime)
                .orderByDesc(ReleaseTask::getId);
        PageResult<ReleaseTask> page = PageResult.of(taskMapper.selectPage(query.toMybatisPage(), wrapper));
        return page.map(this::toTaskVO);
    }

    /** 行分页 (batchId/status 过滤, 行号升序) */
    public PageResult<ReleaseItemVO> items(String releaseId, String batchId, String status, PageQuery query) {
        requireTask(releaseId);
        LambdaQueryWrapper<ReleaseItem> wrapper = new LambdaQueryWrapper<ReleaseItem>()
                .eq(ReleaseItem::getReleaseId, releaseId)
                .eq(batchId != null && !batchId.isBlank(), ReleaseItem::getBatchId, batchId)
                .eq(status != null && !status.isBlank(), ReleaseItem::getStatus, parseEnum(
                        ReleaseItemStatus.class, status, "status"))
                .orderByAsc(ReleaseItem::getRowNum);
        PageResult<ReleaseItem> page = PageResult.of(itemMapper.selectPage(query.toMybatisPage(), wrapper));
        Map<String, String> processNames = processNames(page.records().stream()
                .map(ReleaseItem::getProcessId).toList());
        return page.map(item -> toItemVO(item, processNames));
    }

    /** 行详情全量 (含 commandLog/resolvedJson/backupManifestJson) */
    public ReleaseItemDetailVO itemDetail(String releaseId, String itemId) {
        requireTask(releaseId);
        ReleaseItem item = itemMapper.selectById(itemId);
        if (item == null || !releaseId.equals(item.getReleaseId())) {
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE, "实例行不存在或不属于该发布单");
        }
        Map<String, String> processNames = processNames(List.of(item.getProcessId()));
        return new ReleaseItemDetailVO(toItemVO(item, processNames), item.getPlacementJson(),
                item.getResolvedJson(), item.getBackupRoot(), item.getBackupManifestJson(),
                item.getAfterSnapshotJson(), item.getCommandLog());
    }

    // ============== 操作 (直调 v2 ExecuteService) ==============

    /** 分发文件 (DRAFT→DISTRIBUTING, 幂等重入; 服务不中断) */
    public void distribute(String id) {
        executeService.distribute(id);
    }

    /** 开始重启 (DISTRIBUTED→RESTARTING; I11 分布门在 executeService) */
    public void restart(String id) {
        executeService.restart(id);
    }

    /** 取消 (三层) */
    public void cancel(String id) {
        executeService.cancel(id);
    }

    /**
     * 删除发布单 (仅 DRAFT/终态, 30_164): 行/批/单事务内手工级联真删 (仓库无外键惯例).
     * v2: DISTRIBUTED 单不可删 (远端已有暂存文件, 只能 restart 或 cancel).
     */
    @Transactional(rollbackFor = Exception.class)
    public void delete(String id) {
        ReleaseTask task = requireTask(id);
        if (task.getStatus() != ReleaseTaskStatus.DRAFT && !task.getStatus().isTerminal()) {
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE,
                    "仅草稿或终态发布单可以删除 (当前 " + task.getStatus()
                            + "; DISTRIBUTED 单远端已有暂存文件, 请先取消)");
        }
        itemMapper.delete(new LambdaQueryWrapper<ReleaseItem>().eq(ReleaseItem::getReleaseId, id));
        batchMapper.delete(new LambdaQueryWrapper<ReleaseBatch>().eq(ReleaseBatch::getReleaseId, id));
        taskMapper.deleteById(id);
        log.info("[release] 发布单已删除: id={}, status={}", id, task.getStatus());
    }

    // ============== 回滚 (§10) ==============

    /**
     * 生成回滚单 (单批, 应急速度优先). 同事务:
     * 前置校验 (仅终态可回滚) → 候选判定 → 建单建行 → 自动驱动
     * (v2: distribute + restart 两段自动接续).
     * <p>
     * 机械回放语义 (2026-11-27): 全部行按源行 backup_manifest + after_snapshot
     * 两份账本逆放, 不重传制品包 — 回滚目标包 pickRollbackArtifactId 仅作
     * 展示参考, 不参与可回滚性判定。
     */
    @Transactional(rollbackFor = Exception.class)
    public ReleaseRollbackVO rollback(String sourceId) {
        ReleaseTask source = requireTask(sourceId);
        if (source.getKind() == ReleaseTaskKind.ROLLBACK) {
            // 机械回放红线: 回滚行的 backup_manifest 记的是「回滚前」的账
            // (bakPath 里存的是旧版内容, 目标路径上是回滚后恢复的旧文件),
            // 再对回滚单回滚 = 方向反了 — 需要"回滚回滚"请经发布向导重发新版制品包
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE,
                    "回滚单不能再回滚 (如需恢复到新版本, 请经发布向导重新发版)");
        }
        if (!source.getStatus().isTerminal()) {
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE,
                    "仅终态发布单可以回滚 (当前 " + source.getStatus() + "), 在途单请先取消");
        }
        if (source.getRolledBackBy() != null) {
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE,
                    "该发布单已被回滚 (#" + source.getRolledBackBy() + "), 不可重复回滚");
        }
        List<ReleaseItem> rows = itemMapper.selectByReleaseId(sourceId);
        List<RollbackDecision> decisions = new ArrayList<>(rows.size());
        for (ReleaseItem row : rows) {
            decisions.add(decideRow(row));
        }
        if (!RollbackCandidates.anyRollbackable(decisions)) {
            throw new BusinessException(ResultCode.RELEASE_NOT_ROLLBACKABLE,
                    "没有可回滚的实例行 (全部行无备份与落位账本记录)");
        }
        // I3: 回滚单分发时点互斥 (源单已取消/终态, 这里拦的是同服务集的其他在途单)
        String activeId = taskMapper.selectActiveTaskId(source.getServiceId());
        if (activeId != null) {
            throw new BusinessException(ResultCode.RELEASE_SERVICE_BUSY,
                    "该服务集已有在途发布单 #" + activeId + ", 请等待其终态后再回滚");
        }

        String rollbackId = String.valueOf(IdWorker.getId());
        insertRollbackTask(rollbackId, source, rows.size());
        String batchId = insertRollbackBatch(rollbackId, rows.size());
        insertRollbackItems(rollbackId, batchId, rows, decisions);
        log.info("[release] 回滚单已生成 (待驱动): rollbackId={}, sourceId={}, candidates={}, excluded={}",
                rollbackId, sourceId,
                decisions.stream().filter(RollbackDecision::rollbackable).count(),
                decisions.stream().filter(d -> !d.rollbackable()).count());

        Map<String, String> processNames = processNames(rows.stream()
                .map(ReleaseItem::getProcessId).distinct().toList());
        List<ReleaseRollbackVO.RowRollback> candidates = new ArrayList<>();
        List<ReleaseRollbackVO.RowRollback> excluded = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            ReleaseRollbackVO.RowRollback vo = toRowRollback(rows.get(i), decisions.get(i), processNames);
            if (vo.method() == RollbackMethod.NONE) {
                excluded.add(vo);
            } else {
                candidates.add(vo);
            }
        }
        return new ReleaseRollbackVO(rollbackId, sourceId, List.copyOf(candidates), List.copyOf(excluded));
    }

    /**
     * 单行回滚判定 (机械回放): 有账本 (备份 manifest 或落位 after_snapshot
     * 至少一者非空) → 候选; 无账本 → NONE。
     * from 制品是否有文件不再参与判定 — 回滚不重传制品包。
     */
    private RollbackDecision decideRow(ReleaseItem row) {
        boolean hasLedger = (row.getBackupManifestJson() != null && !row.getBackupManifestJson().isBlank())
                || (row.getAfterSnapshotJson() != null && !row.getAfterSnapshotJson().isBlank());
        return RollbackCandidates.decide(row.getStatus(), row.getFailStage(), hasLedger);
    }

    private void insertRollbackTask(String rollbackId, ReleaseTask source, int totalCount) {
        ReleaseTask task = new ReleaseTask();
        task.setId(rollbackId);
        task.setServiceId(source.getServiceId());
        task.setName(source.getName() != null && !source.getName().isBlank() ? source.getName() + " 回滚" : null);
        // 回退目标制品仅作展示参考 — 机械回放不重传制品包, 可回滚性与它无关
        task.setArtifactId(pickRollbackArtifactId(source.getServiceId(), source.getId()));
        task.setKind(ReleaseTaskKind.ROLLBACK);
        task.setSourceReleaseId(source.getId());
        task.setScopeType(source.getScopeType());
        task.setScopeJson(source.getScopeJson());
        task.setPlacementDefaultJson(source.getPlacementDefaultJson());
        task.setBatchCount(1);
        // 回滚是应急动作, 速度优先 — 单批 + 失败不暂停 (直接落终态)
        task.setVerifyProbeCount(source.getVerifyProbeCount());
        task.setRollingIntervalSeconds(0);   // 回滚单不滚动 (速度优先)
        // 停止策略继承源单 (回滚是应急动作, 行为应与源单一致)
        task.setStopMode(source.getStopMode());
        task.setStopObserveSeconds(source.getStopObserveSeconds());
        task.setStatus(ReleaseTaskStatus.DRAFT);
        task.setCurrentPhase(ReleasePhase.DISTRIBUTION);
        task.setResolveStatus("RESOLVED");
        task.setTotalCount(totalCount);
        task.setSuccessCount(0);
        task.setFailedCount(0);
        task.setSkippedCount(0);
        task.setCancelledCount(0);
        task.setOperator(OperatorUtils.currentUsername());
        taskMapper.insert(task);
    }

    /** 回退目标制品: 行级 from 归属本服务集且存在的第一个 (排除已删除/跨服务脏引用) */
    private String pickRollbackArtifactId(String serviceId, String sourceId) {
        for (ReleaseItem row : itemMapper.selectByReleaseId(sourceId)) {
            if (row.getFromArtifactId() == null) {
                continue;
            }
            ReleaseArtifact from = artifactMapper.selectById(row.getFromArtifactId());
            if (from != null && serviceId.equals(from.getServiceId())) {
                return from.getId();
            }
        }
        return null;   // 全部行 RESTORE_MANIFEST 且 from 未登记 — 分发门允许 artifactId 为空
    }

    private String insertRollbackBatch(String rollbackId, int itemCount) {
        ReleaseBatch batch = new ReleaseBatch();
        batch.setId(String.valueOf(IdWorker.getId()));
        batch.setReleaseId(rollbackId);
        batch.setSeq(1);
        batch.setName("回滚");
        batch.setItemCount(itemCount);
        batch.setStatus(ReleaseBatchStatus.PENDING);
        batch.setCreateTime(Instant.now());
        batchMapper.insert(batch);
        return batch.getId();
    }

    /**
     * 回滚行构造 (机械回放, 2026-11-27):
     * <ul>
     *     <li>候选行: 统一账本行 — 源行 backup_manifest_json / backup_root /
     *     after_snapshot_json 三列原样抄入 (执行器逆放的唯一依据),
     *     placementJson = restore 标记 (分发段短路识别), to=源.from、from=源.to
     *     (版本链记账展示用, 不驱动执行)</li>
     *     <li>NONE: 建为 SKIPPED 行, error_message 记点名原因</li>
     * </ul>
     */
    private void insertRollbackItems(String rollbackId, String batchId, List<ReleaseItem> rows,
                                     List<RollbackDecision> decisions) {
        Instant now = Instant.now();
        List<ReleaseItem> inserts = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            ReleaseItem src = rows.get(i);
            RollbackDecision decision = decisions.get(i);
            ReleaseItem item = new ReleaseItem();
            item.setId(String.valueOf(IdWorker.getId()));
            item.setReleaseId(rollbackId);
            item.setBatchId(batchId);
            item.setRowNum(i + 1);
            item.setProcessId(src.getProcessId());
            item.setHostId(src.getHostId());
            item.setAccountId(src.getAccountId());
            item.setIp(src.getIp());
            item.setUsername(src.getUsername());
            item.setDeployPath(src.getDeployPath());
            item.setServiceId(src.getServiceId());
            item.setClusterNamesJson(src.getClusterNamesJson());
            item.setFromArtifactId(src.getToArtifactId());
            item.setFromVersion(src.getToVersion());
            item.setToArtifactId(src.getFromArtifactId());
            item.setToVersion(src.getFromVersion());
            item.setBytesTransferred(0L);
            item.setCreateTime(now);
            if (decision.rollbackable()) {
                // 账本行: 备份 + 落位两份账原样抄入 — 执行器按它们逆放,
                // 与制品包内文件名无关 (多文件/任意命名天然支持)
                item.setPlacementJson(JsonUtils.toJson(new PlacementSpec(
                        null, List.of(new FilePlacement("restore", null, List.of(), List.of())))));
                item.setBackupRoot(src.getBackupRoot());
                item.setBackupManifestJson(src.getBackupManifestJson());
                item.setAfterSnapshotJson(src.getAfterSnapshotJson());
                item.setStatus(ReleaseItemStatus.PENDING);
            } else {
                item.setPlacementJson(JsonUtils.toJson(new PlacementSpec(null, List.of())));
                item.setStatus(ReleaseItemStatus.SKIPPED);
                item.setErrorMessage(decision.reason());
            }
            inserts.add(item);
        }
        itemMapper.batchInsert(inserts);
    }

    private static ReleaseRollbackVO.RowRollback toRowRollback(ReleaseItem row, RollbackDecision decision,
                                                               Map<String, String> processNames) {
        return new ReleaseRollbackVO.RowRollback(row.getId(), row.getProcessId(),
                processNames.get(row.getProcessId()), row.getIp(),
                row.getToVersion(), row.getFromVersion(), decision.method(), decision.reason());
    }

    // ============== 按失败行重建新单 (终态处置自动化) ==============

    /**
     * 按失败行一键重建新发布单 (仅 DEPLOY 源单, PARTIAL/FAILED 终态).
     * <p>
     * 冻结数据<b>搬运</b>而非重放: 逐失败行从 {@code placement_json} 还原
     * {@link InstanceConfirm} ({@code FilePlacement ↔ FileConfirm} 字段一一对应:
     * artifactFile↔fileName / targetDir / patterns / confirmedFiles;
     * {@code multiHitConfirmed} = 冻结清单存在非空 confirmedFiles — 与创建期
     * 「multiHitConfirmed=true 才冻结」互为逆运算), scope 收敛为失败行 CUSTOM 子集,
     * 制品/包级落位/滚动间隔/verifyProbeCount 沿用源单.
     * <p>
     * 仍走 {@link #create(ReleaseTaskCreateRequest)} 完整创建链路 — 实况终解析
     * (30_167 逐实例点名) 与在途互斥 (30_163) 全部生效: 实例漂移/删除/制品降级
     * 在创建时即被拦, 绝不带病冻结.
     */
    @Transactional(rollbackFor = Exception.class)
    public ReleaseTaskVO recreateFromFailed(String sourceId) {
        ReleaseTask source = requireTask(sourceId);
        if (source.getKind() == ReleaseTaskKind.ROLLBACK) {
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE,
                    "回滚单不支持按失败行重建 (回滚失败请经发布单向导手工重建)");
        }
        if (!source.getStatus().isTerminal()) {
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE,
                    "仅终态发布单可按失败行重建 (当前 " + source.getStatus() + ")");
        }
        List<ReleaseItem> rows = itemMapper.selectByReleaseId(sourceId);
        List<ReleaseItem> failed = rows.stream()
                .filter(r -> r.getStatus() == ReleaseItemStatus.FAILED)
                .toList();
        if (failed.isEmpty()) {
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE,
                    "该发布单没有失败行, 无需重建");
        }
        ReleaseArtifact artifact = requireFinalizedUsable(source.getArtifactId(), artifactMapper);

        List<InstanceConfirm> confirms = new ArrayList<>(failed.size());
        for (ReleaseItem row : failed) {
            PlacementSpec frozen = JsonUtils.fromJson(row.getPlacementJson(), PlacementSpec.class);
            List<FileConfirm> files = frozen == null || frozen.files() == null ? List.of()
                    : frozen.files().stream()
                            .map(fp -> new FileConfirm(fp.artifactFile(), fp.targetDir(),
                                    fp.patterns(), fp.confirmedFiles()))
                            .toList();
            boolean multiHit = files.stream().anyMatch(fc -> !fc.confirmedFiles().isEmpty());
            confirms.add(new InstanceConfirm(row.getProcessId(), files, multiHit));
        }
        List<String> processIds = failed.stream()
                .map(ReleaseItem::getProcessId).distinct().toList();
        ReleaseTaskCreateRequest request = new ReleaseTaskCreateRequest(
                source.getServiceId(), source.getArtifactId(), ReleaseTaskKind.DEPLOY,
                deriveRebuildName(source, artifact),
                new ScopeSpec(ReleaseScopeType.CUSTOM, List.of(), processIds),
                JsonUtils.fromJson(source.getPlacementDefaultJson(), PlacementSpec.class),
                confirms, source.getVerifyProbeCount(), source.getRollingIntervalSeconds(),
                source.getStopMode(), source.getStopObserveSeconds());
        log.info("[release] 按失败行重建: source={}, failedRows={}/{}, artifact={}",
                sourceId, failed.size(), rows.size(), artifact.getId());
        return create(request);
    }

    /** 新单默认名: 源单有名 → 「源单名 · 失败重建」; 无名 → 「服务集名 · 版本号」 (向导默认规则) */
    private String deriveRebuildName(ReleaseTask source, ReleaseArtifact artifact) {
        if (source.getName() != null) {
            return source.getName() + " · 失败重建";
        }
        TopoService svc = topoServiceMapper.selectById(source.getServiceId());
        String svcName = svc == null ? null : svc.getName();
        return svcName == null ? null : svcName + " · " + artifact.getArtifactVersion();
    }

    // ============== 当前版本台账 (I4 派生) ==============

    /** 批量反查当前版本: {processId: {version, source, artifactId}}; 无账本/未登记 → 不出现在 map */
    public Map<String, CurrentVersionVO> currentVersions(List<String> processIds) {
        List<String> distinct = processIds.stream().filter(s -> s != null && !s.isBlank())
                .map(String::trim).distinct().toList();
        if (distinct.size() > CURRENT_VERSIONS_CAP) {
            throw new BusinessException(ResultCode.RELEASE_SCOPE_INVALID,
                    "processIds " + distinct.size() + " 个超过单次反查上限 " + CURRENT_VERSIONS_CAP);
        }
        Map<String, CurrentVersionVO> out = new LinkedHashMap<>();
        for (String pid : distinct) {
            ReleaseItem last = itemMapper.selectLatestSuccessByProcessId(pid);
            if (last == null || last.getToVersion() == null || last.getToVersion().isBlank()) {
                continue;   // 无账本 / 回退至未登记 → 前端显示「未登记」
            }
            ReleaseArtifact artifact = last.getToArtifactId() == null
                    ? null : artifactMapper.selectById(last.getToArtifactId());
            out.put(pid, new CurrentVersionVO(last.getToVersion(),
                    artifact == null ? null : artifact.getSource(),
                    artifact == null ? null : artifact.getId()));
        }
        return out;
    }

    // ============== VO 组装 ==============

    /** 详情页回滚上下文 (按钮态 + 三档计数, 机械回放判定的只读投影) */
    private RollbackSummary rollbackSummary(ReleaseTask task) {
        boolean stateOk = task.getStatus().isTerminal();
        boolean notRolledBack = task.getRolledBackBy() == null;
        List<ReleaseItem> rows = itemMapper.selectByReleaseId(task.getId());
        int rollbackCount = 0;
        int excludedCount = 0;
        for (ReleaseItem row : rows) {
            RollbackDecision d = decideRow(row);
            if (!d.rollbackable()) {
                excludedCount++;
            } else {
                rollbackCount++;
            }
        }
        String blocked = null;
        if (!notRolledBack) {
            blocked = "该发布单已被回滚 (#" + task.getRolledBackBy() + ")";
        } else if (!stateOk) {
            blocked = "当前状态不可回滚 (仅终态可回滚)";
        } else if (rollbackCount == 0) {
            blocked = "没有可回滚的实例行 (无备份与落位账本记录)";
        }
        return new RollbackSummary(stateOk && notRolledBack && rollbackCount > 0,
                rollbackCount, excludedCount, blocked);
    }

    private Map<String, ReleaseArtifact> artifactsByIds(List<String> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return artifactMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(ReleaseArtifact::getId, Function.identity(), (a, b) -> a));
    }

    private Map<String, String> processNames(List<String> processIds) {
        if (processIds.isEmpty()) {
            return Map.of();
        }
        return processManagedMapper.selectBatchIds(processIds).stream()
                .collect(Collectors.toMap(ProcessManaged::getId, ProcessManaged::getName, (a, b) -> a));
    }

    private ReleaseTask requireTask(String id) {
        ReleaseTask task = taskMapper.selectById(id);
        if (task == null) {
            throw new BusinessException(ResultCode.RELEASE_INVALID_STATE, "发布单不存在");
        }
        return task;
    }

    private ReleaseTaskVO toTaskVO(ReleaseTask task) {
        TopoService service = topoServiceMapper.selectById(task.getServiceId());
        ReleaseArtifact artifact = task.getArtifactId() == null
                ? null : artifactMapper.selectById(task.getArtifactId());
        // 总进度带分段计数: 聚合查询失败不拖垮 task 端点 (前端有 items 派生兜底)
        Map<String, Object> phaseCounts;
        try {
            phaseCounts = itemMapper.selectPhaseCounts(task.getId());
        } catch (Exception e) {
            log.debug("[release] 分段进度计数查询失败 (前端按 items 派生兜底): taskId={}, {}",
                    task.getId(), e.toString());
            phaseCounts = Map.of();
        }
        return new ReleaseTaskVO(task.getId(), task.getServiceId(), service == null ? null : service.getName(),
                task.getName(), task.getArtifactId(), artifact == null ? null : artifact.getArtifactVersion(),
                task.getKind(), task.getSourceReleaseId(), task.getRolledBackBy(),
                task.getScopeType(), task.getScopeJson(), task.getPlacementDefaultJson(),
                task.getBatchCount(), task.getVerifyProbeCount(),
                task.getRollingIntervalSeconds(), task.getStopMode(), task.getStopObserveSeconds(),
                task.getCurrentPhase(), task.getStatus(), task.getResolveStatus(),
                task.getTotalCount(), task.getSuccessCount(), task.getFailedCount(),
                task.getSkippedCount(), task.getCancelledCount(),
                phaseCount(phaseCounts, "distribution_done"), phaseCount(phaseCounts, "restart_done"),
                task.getErrorMessage(), task.getStartedAt(), task.getFinishedAt(), task.getDurationMs(),
                task.getOperator(), task.getCreateTime());
    }

    private static int phaseCount(Map<String, Object> counts, String key) {
        Object value = counts == null ? null : counts.get(key);
        return value instanceof Number n ? n.intValue() : 0;
    }

    private ReleaseBatchVO toBatchVO(ReleaseBatch batch) {
        return new ReleaseBatchVO(batch.getId(), batch.getReleaseId(), batch.getSeq(), batch.getName(),
                batch.getItemCount(), batch.getStatus(),
                batch.getStartedAt(), batch.getFinishedAt(), batch.getCreateTime());
    }

    private ReleaseItemVO toItemVO(ReleaseItem item, Map<String, String> processNames) {
        List<String> clusters = item.getClusterNamesJson() == null || item.getClusterNamesJson().isBlank()
                ? List.of()
                : JsonUtils.fromJson(item.getClusterNamesJson(),
                        new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
                        });
        return new ReleaseItemVO(item.getId(), item.getReleaseId(), item.getBatchId(), item.getRowNum(),
                item.getProcessId(), processNames.get(item.getProcessId()),
                item.getIp(), item.getUsername(), item.getDeployPath(), clusters,
                item.getStatus(), item.getStage(), item.getFailStage(),
                item.getErrorCategory(), item.getErrorMessage(), item.getStageStatesJson(),
                item.getFromArtifactId(), item.getFromVersion(), item.getToArtifactId(), item.getToVersion(),
                item.getBytesTransferred(), item.getDurationMs(),
                item.getStartedAt(), item.getFinishedAt(), item.getCreateTime());
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String raw, String param) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, raw.trim());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "非法的 " + param + " 参数: " + raw);
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        return cur.getMessage() == null ? cur.toString() : cur.getMessage();
    }
}

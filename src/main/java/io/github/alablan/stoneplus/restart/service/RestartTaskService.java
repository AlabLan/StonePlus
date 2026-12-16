package io.github.alablan.stoneplus.restart.service;

import io.github.alablan.stoneplus.auth.OperatorUtils;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.release.dto.ReleasePreviewRequest.ScopeSpec;
import io.github.alablan.stoneplus.release.dto.ScopeInstance;
import io.github.alablan.stoneplus.release.enums.ReleaseScopeType;
import io.github.alablan.stoneplus.release.mapper.ReleaseTaskMapper;
import io.github.alablan.stoneplus.release.service.ReleaseScopeResolver;
import io.github.alablan.stoneplus.restart.dto.RestartBatchVO;
import io.github.alablan.stoneplus.restart.dto.RestartItemDetailVO;
import io.github.alablan.stoneplus.restart.dto.RestartItemVO;
import io.github.alablan.stoneplus.restart.dto.RestartTaskCreateRequest;
import io.github.alablan.stoneplus.restart.dto.RestartTaskDetailVO;
import io.github.alablan.stoneplus.restart.dto.RestartTaskVO;
import io.github.alablan.stoneplus.restart.entity.RestartBatch;
import io.github.alablan.stoneplus.restart.entity.RestartItem;
import io.github.alablan.stoneplus.restart.entity.RestartTask;
import io.github.alablan.stoneplus.restart.enums.RestartBatchStatus;
import io.github.alablan.stoneplus.restart.enums.RestartItemStatus;
import io.github.alablan.stoneplus.restart.enums.RestartTaskStatus;
import io.github.alablan.stoneplus.restart.mapper.RestartBatchMapper;
import io.github.alablan.stoneplus.restart.mapper.RestartItemMapper;
import io.github.alablan.stoneplus.restart.mapper.RestartTaskMapper;
import io.github.alablan.stoneplus.topology.entity.TopoService;
import io.github.alablan.stoneplus.topology.mapper.TopoServiceMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 重启单生命周期编排 (SPEC_RESTART §5) — 创建即冻结 (范围解析 + 重启单元自动分批)
 * / 详情 / 分页 / 删除; start/cancel 直调 {@link RestartExecuteService}.
 * <p>
 * 与 {@code ReleaseTaskService} 的差: 无 I10 包门 / 终解析 (30_167) / 版本链 /
 * 回滚 / 按失败行重建 — 重启不动文件, 冻结只需实例快照列.
 * <p>
 * I3-R 双向互斥 (与发版): 创建/启动双时点同时查 restart_task 与 release_task 的
 * 在途记录 — 同服务集「发版重启中」再叠重启单, STOP/START 会互相污染
 * (hostConcurrency 放宽后同机时序风险).
 *
 * @author Yanglf
 */
@Slf4j
@Service
public class RestartTaskService {

    /** 滚动间隔合法档位 (I13 同款: 固定档位单选) */
    private static final Set<Integer> ROLLING_INTERVAL_CHOICES = Set.of(0, 15, 30, 60, 120, 300);

    private final RestartTaskMapper taskMapper;
    private final RestartBatchMapper batchMapper;
    private final RestartItemMapper itemMapper;
    private final ReleaseTaskMapper releaseTaskMapper;
    private final TopoServiceMapper topoServiceMapper;
    private final ProcessManagedMapper processManagedMapper;
    private final ReleaseScopeResolver scopeResolver;
    private final RestartExecuteService executeService;
    private final StonePlusProperties properties;

    public RestartTaskService(RestartTaskMapper taskMapper, RestartBatchMapper batchMapper,
                              RestartItemMapper itemMapper, ReleaseTaskMapper releaseTaskMapper,
                              TopoServiceMapper topoServiceMapper, ProcessManagedMapper processManagedMapper,
                              ReleaseScopeResolver scopeResolver, RestartExecuteService executeService,
                              StonePlusProperties properties) {
        this.taskMapper = taskMapper;
        this.batchMapper = batchMapper;
        this.itemMapper = itemMapper;
        this.releaseTaskMapper = releaseTaskMapper;
        this.topoServiceMapper = topoServiceMapper;
        this.processManagedMapper = processManagedMapper;
        this.scopeResolver = scopeResolver;
        this.executeService = executeService;
        this.properties = properties;
    }

    // ============== 创建即冻结 ==============

    /**
     * 创建重启单 (DRAFT). 范围解析 (30_182/183) → I3-R 创建时点互斥 (双向) →
     * 重启单元自动分批 (批 = 服务集×集群) → 同事务建 task(DRAFT)+batches+items.
     */
    @Transactional(rollbackFor = Exception.class)
    public RestartTaskVO create(RestartTaskCreateRequest request) {
        if (topoServiceMapper.selectById(request.serviceId()) == null) {
            throw new BusinessException(ResultCode.TOPOLOGY_SERVICE_NOT_FOUND);
        }
        // 滚动间隔档位校验 (I13 同款)
        int rolling = request.rollingIntervalSeconds() == null
                ? 0 : request.rollingIntervalSeconds();
        if (!ROLLING_INTERVAL_CHOICES.contains(rolling)) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "滚动间隔仅支持 " + ROLLING_INTERVAL_CHOICES + " 秒档位 (0=并行)");
        }
        // 停止观察窗档位: NULL=跟随配置; 显式 0 (单轮裁决) 或 1-120 秒
        Integer stopObserve = request.stopObserveSeconds();
        if (stopObserve != null && (stopObserve < 0 || stopObserve > 120)) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "停止观察窗仅支持 0 (单轮裁决) 或 1-120 秒, 留空跟随系统默认");
        }
        // 1. 范围解析 (30_182/30_183 由 resolver 语义映射抛)
        List<ScopeInstance> instances = resolveScope(request.serviceId(), request.scope());
        // 2. I3-R 创建时点互斥 (双向: 重启单 + 发布单, 提示在途单号)
        String activeRestartId = taskMapper.selectActiveTaskId(request.serviceId());
        if (activeRestartId != null) {
            throw new BusinessException(ResultCode.RESTART_SERVICE_BUSY,
                    "该服务集已有在途重启单 #" + activeRestartId + ", 请等待其终态后再创建");
        }
        String activeReleaseId = releaseTaskMapper.selectActiveTaskId(request.serviceId());
        if (activeReleaseId != null) {
            throw new BusinessException(ResultCode.RESTART_SERVICE_BUSY,
                    "该服务集已有在途发布单 #" + activeReleaseId + ", 请等待其终态后再创建重启单");
        }
        // 3. 重启单元自动分批 (批 = 服务集×集群, 「未分组」收留)
        List<BatchAssignment> batches = assignBatchesByUnit(instances);
        // 4. 同事务落 task(DRAFT) + batches + items
        String taskId = String.valueOf(IdWorker.getId());
        insertTask(taskId, request, batches.size(), instances.size(), rolling);
        List<RestartBatch> batchRows = insertBatches(taskId, batches);
        insertItems(taskId, batchRows, batches, instances);

        log.info("[restart] 重启单已冻结: id={}, serviceId={}, instances={}, batches={}, rolling={}s",
                taskId, request.serviceId(), instances.size(), batches.size(), rolling);
        return toTaskVO(taskMapper.selectById(taskId));
    }

    /**
     * 范围解析 — 委托发版 {@code ReleaseScopeResolver} (同源同语义), 把发版
     * 30_165/30_166 异常码映射为 restart 30_182/30_183 (域内错误码独立演进).
     */
    private List<ScopeInstance> resolveScope(String serviceId, ScopeSpec scope) {
        try {
            return scopeResolver.resolve(serviceId, scope);
        } catch (BusinessException e) {
            if (e.getResultCode() == ResultCode.RELEASE_SCOPE_EMPTY) {
                throw new BusinessException(ResultCode.RESTART_SCOPE_EMPTY);
            }
            if (e.getResultCode() == ResultCode.RELEASE_SCOPE_INVALID) {
                throw new BusinessException(ResultCode.RESTART_SCOPE_INVALID, e.getMessage());
            }
            throw e;
        }
    }

    // ============== 重启单元自动分批 (镜像发版 P10) ==============

    /** 批次划分结果: 批名 + 该批实例 (保持范围解析顺序) */
    private record BatchAssignment(String name,
                                   List<ScopeInstance> instances) {
    }

    /**
     * 批次 = 重启单元 (服务集×集群) 自动划分: 按实例首个集群名分组 (首现顺序),
     * 未加入集群的实例归「未分组」批. 批间无闸门 (单元间并行推进).
     */
    private List<BatchAssignment> assignBatchesByUnit(List<ScopeInstance> instances) {
        Map<String, List<ScopeInstance>> byClusterName = new LinkedHashMap<>();
        List<ScopeInstance> ungrouped = new ArrayList<>();
        for (ScopeInstance inst : instances) {
            // 多集群归属实例取首个 (发版同款简化: 单元按首归属)
            List<String> names = inst.clusterNames();
            if (names.isEmpty()) {
                ungrouped.add(inst);
                continue;
            }
            byClusterName.computeIfAbsent(names.get(0), k -> new ArrayList<>()).add(inst);
        }
        List<BatchAssignment> out = new ArrayList<>();
        for (Map.Entry<String, List<ScopeInstance>> e : byClusterName.entrySet()) {
            out.add(new BatchAssignment(e.getKey(), e.getValue()));
        }
        if (!ungrouped.isEmpty()) {
            out.add(new BatchAssignment("未分组", ungrouped));
        }
        if (out.isEmpty()) {
            throw new BusinessException(ResultCode.RESTART_SCOPE_EMPTY);
        }
        // 防御: 实例不能丢
        Set<String> assigned = out.stream().flatMap(b -> b.instances().stream())
                .map(ScopeInstance::processId).collect(Collectors.toSet());
        if (assigned.size() != instances.size()) {
            throw new BusinessException(ResultCode.RESTART_SCOPE_INVALID, "批次划分实例丢失");
        }
        return out;
    }

    // ============== 冻结落库 ==============

    private void insertTask(String taskId, RestartTaskCreateRequest request,
                            int batchCount, int totalCount, int rolling) {
        RestartTask task = new RestartTask();
        task.setId(taskId);
        task.setServiceId(request.serviceId());
        task.setName(blankToNull(request.name()));
        task.setScopeType(request.scope().type());
        task.setScopeJson(JsonUtils.toJson(request.scope()));
        task.setBatchCount(batchCount);
        task.setVerifyProbeCount(request.verifyProbeCount() != null && request.verifyProbeCount() > 0
                ? request.verifyProbeCount() : properties.getRelease().getVerifyProbeCount());
        task.setRollingIntervalSeconds(rolling);
        // 停止策略: 显式值随单冻结; NULL 保留 (执行期回退全局默认)
        task.setStopMode(request.stopMode());
        task.setStopObserveSeconds(request.stopObserveSeconds());
        task.setStatus(RestartTaskStatus.DRAFT);
        task.setTotalCount(totalCount);
        task.setSuccessCount(0);
        task.setFailedCount(0);
        task.setSkippedCount(0);
        task.setCancelledCount(0);
        task.setOperator(OperatorUtils.currentUsername());
        taskMapper.insert(task);
    }

    private List<RestartBatch> insertBatches(String taskId, List<BatchAssignment> batches) {
        Instant now = Instant.now();
        List<RestartBatch> batchRows = new ArrayList<>(batches.size());
        for (int i = 0; i < batches.size(); i++) {
            BatchAssignment assignment = batches.get(i);
            RestartBatch batch = new RestartBatch();
            batch.setId(String.valueOf(IdWorker.getId()));
            batch.setRestartId(taskId);
            batch.setSeq(i + 1);
            batch.setName(blankToNull(assignment.name()));
            batch.setItemCount(assignment.instances().size());
            batch.setStatus(RestartBatchStatus.PENDING);
            batch.setCreateTime(now);
            batchMapper.insert(batch);
            batchRows.add(batch);
        }
        return batchRows;
    }

    private void insertItems(String taskId, List<RestartBatch> batchRows, List<BatchAssignment> batches,
                             List<ScopeInstance> instances) {
        List<RestartItem> rows = new ArrayList<>();
        Instant now = Instant.now();
        for (int i = 0; i < batches.size(); i++) {
            RestartBatch batch = batchRows.get(i);
            for (ScopeInstance inst : batches.get(i).instances()) {
                RestartItem item = new RestartItem();
                item.setId(String.valueOf(IdWorker.getId()));
                item.setRestartId(taskId);
                item.setBatchId(batch.getId());
                item.setRowNum(rows.size() + 1);
                item.setProcessId(inst.processId());
                item.setHostId(inst.hostId());
                item.setAccountId(inst.accountId());
                item.setIp(inst.ip());
                item.setUsername(inst.username());
                item.setDeployPath(inst.deployPath());
                item.setServiceId(taskId);
                item.setClusterNamesJson(JsonUtils.toJson(inst.clusterNames()));
                item.setStatus(RestartItemStatus.PENDING);
                item.setCreateTime(now);   // batchInsert 不走 AuditFillHandler, 必须显式
                rows.add(item);
            }
        }
        itemMapper.batchInsert(rows);
    }

    // ============== 详情 / 分页 ==============

    /** 重启单详情 (task + 批次列表) */
    public RestartTaskDetailVO detail(String id) {
        RestartTask task = requireTask(id);
        List<RestartBatchVO> batches = batchMapper.selectByRestartId(id).stream()
                .map(this::toBatchVO).toList();
        return new RestartTaskDetailVO(toTaskVO(task), batches);
    }

    /** 重启单分页 (serviceId/status 过滤, keyword 模糊匹配重启单名) */
    public PageResult<RestartTaskVO> page(PageQuery query, String serviceId, String status,
                                          String keyword) {
        String kw = keyword == null || keyword.isBlank() ? null : keyword.trim();
        LambdaQueryWrapper<RestartTask> wrapper = new LambdaQueryWrapper<RestartTask>()
                .eq(serviceId != null && !serviceId.isBlank(), RestartTask::getServiceId, serviceId)
                .eq(status != null && !status.isBlank(), RestartTask::getStatus, parseEnum(
                        RestartTaskStatus.class, status, "status"))
                .like(kw != null, RestartTask::getName, kw)
                .orderByDesc(RestartTask::getCreateTime)
                .orderByDesc(RestartTask::getId);
        PageResult<RestartTask> page = PageResult.of(taskMapper.selectPage(query.toMybatisPage(), wrapper));
        return page.map(this::toTaskVO);
    }

    /** 行分页 (batchId/status 过滤, 行号升序) */
    public PageResult<RestartItemVO> items(String restartId, String batchId, String status, PageQuery query) {
        requireTask(restartId);
        LambdaQueryWrapper<RestartItem> wrapper = new LambdaQueryWrapper<RestartItem>()
                .eq(RestartItem::getRestartId, restartId)
                .eq(batchId != null && !batchId.isBlank(), RestartItem::getBatchId, batchId)
                .eq(status != null && !status.isBlank(), RestartItem::getStatus, parseEnum(
                        RestartItemStatus.class, status, "status"))
                .orderByAsc(RestartItem::getRowNum);
        PageResult<RestartItem> page = PageResult.of(itemMapper.selectPage(query.toMybatisPage(), wrapper));
        Map<String, String> processNames = processNames(page.records().stream()
                .map(RestartItem::getProcessId).toList());
        return page.map(item -> toItemVO(item, processNames));
    }

    /** 行详情全量 (含 commandLog) */
    public RestartItemDetailVO itemDetail(String restartId, String itemId) {
        requireTask(restartId);
        RestartItem item = itemMapper.selectById(itemId);
        if (item == null || !restartId.equals(item.getRestartId())) {
            throw new BusinessException(ResultCode.RESTART_INVALID_STATE, "实例行不存在或不属于该重启单");
        }
        Map<String, String> processNames = processNames(List.of(item.getProcessId()));
        return new RestartItemDetailVO(toItemVO(item, processNames), item.getCommandLog());
    }

    // ============== 操作 (直调 ExecuteService) ==============

    /** 开始重启 (DRAFT→RUNNING; I3-R 启动时点互斥在 executeService.start 前由本类校验) */
    public void start(String id) {
        RestartTask task = requireTask(id);
        // I3-R 启动时点互斥 (双向): 创建时点已查过一次, 这里重查 (创建后其他单可能已进入在途)
        String activeRestartId = taskMapper.selectActiveTaskId(task.getServiceId());
        if (activeRestartId != null && !activeRestartId.equals(id)) {
            throw new BusinessException(ResultCode.RESTART_SERVICE_BUSY,
                    "该服务集已有在途重启单 #" + activeRestartId + ", 请等待其终态后再重启");
        }
        String activeReleaseId = releaseTaskMapper.selectActiveTaskId(task.getServiceId());
        if (activeReleaseId != null) {
            throw new BusinessException(ResultCode.RESTART_SERVICE_BUSY,
                    "该服务集已有在途发布单 #" + activeReleaseId + ", 请等待其终态后再重启");
        }
        executeService.start(id);
    }

    /** 取消 (三层) */
    public void cancel(String id) {
        executeService.cancel(id);
    }

    /**
     * 删除重启单 (仅 DRAFT/终态, 30_180): 行/批/单事务内手工级联真删 (仓库无外键惯例).
     */
    @Transactional(rollbackFor = Exception.class)
    public void delete(String id) {
        RestartTask task = requireTask(id);
        if (task.getStatus() != RestartTaskStatus.DRAFT && !task.getStatus().isTerminal()) {
            throw new BusinessException(ResultCode.RESTART_INVALID_STATE,
                    "仅草稿或终态重启单可以删除 (当前 " + task.getStatus() + "; 在途单请先取消)");
        }
        itemMapper.delete(new LambdaQueryWrapper<RestartItem>().eq(RestartItem::getRestartId, id));
        batchMapper.delete(new LambdaQueryWrapper<RestartBatch>().eq(RestartBatch::getRestartId, id));
        taskMapper.deleteById(id);
        log.info("[restart] 重启单已删除: id={}, status={}", id, task.getStatus());
    }

    // ============== VO 组装 ==============

    private RestartTask requireTask(String id) {
        RestartTask task = taskMapper.selectById(id);
        if (task == null) {
            throw new BusinessException(ResultCode.RESTART_INVALID_STATE, "重启单不存在");
        }
        return task;
    }

    private RestartTaskVO toTaskVO(RestartTask task) {
        TopoService service = topoServiceMapper.selectById(task.getServiceId());
        return new RestartTaskVO(task.getId(), task.getServiceId(),
                service == null ? null : service.getName(),
                task.getName(), task.getScopeType(), task.getScopeJson(),
                task.getBatchCount(), task.getVerifyProbeCount(),
                task.getRollingIntervalSeconds(), task.getStopMode(), task.getStopObserveSeconds(),
                task.getStatus(),
                task.getTotalCount(), task.getSuccessCount(), task.getFailedCount(),
                task.getSkippedCount(), task.getCancelledCount(),
                task.getErrorMessage(), task.getStartedAt(), task.getFinishedAt(),
                task.getDurationMs(), task.getOperator(), task.getCreateTime());
    }

    private RestartBatchVO toBatchVO(RestartBatch batch) {
        return new RestartBatchVO(batch.getId(), batch.getRestartId(), batch.getSeq(), batch.getName(),
                batch.getItemCount(), batch.getStatus().name(),
                batch.getStartedAt(), batch.getFinishedAt(), batch.getCreateTime());
    }

    private RestartItemVO toItemVO(RestartItem item, Map<String, String> processNames) {
        List<String> clusters = item.getClusterNamesJson() == null || item.getClusterNamesJson().isBlank()
                ? List.of()
                : JsonUtils.fromJson(item.getClusterNamesJson(),
                        new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
                        });
        return new RestartItemVO(item.getId(), item.getRestartId(), item.getBatchId(), item.getRowNum(),
                item.getProcessId(), processNames.get(item.getProcessId()),
                item.getIp(), item.getUsername(), item.getDeployPath(), clusters,
                item.getStatus(), item.getStage(), item.getFailStage(),
                item.getErrorCategory(), item.getErrorMessage(), item.getStageStatesJson(),
                item.getDurationMs(), item.getStartedAt(), item.getFinishedAt(), item.getCreateTime());
    }

    private Map<String, String> processNames(List<String> processIds) {
        if (processIds.isEmpty()) {
            return Map.of();
        }
        return processManagedMapper.selectBatchIds(processIds).stream()
                .collect(Collectors.toMap(ProcessManaged::getId, ProcessManaged::getName, (a, b) -> a));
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
}

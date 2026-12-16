package io.github.alablan.stoneplus.release.service;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.release.dto.ReleasePreviewRequest.ScopeSpec;
import io.github.alablan.stoneplus.release.dto.ScopeInstance;
import io.github.alablan.stoneplus.release.enums.ReleaseScopeType;
import io.github.alablan.stoneplus.topology.entity.TopoInstanceStatus;
import io.github.alablan.stoneplus.topology.service.ITopologyService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 发版范围解析 (SPEC_RELEASE_ROLLBACK §5.1) — 三档 ALL / CLUSTER / CUSTOM.
 * <p>
 * 数据源 = {@link ITopologyService#pageInstances} (bound=true 强制已绑;
 * status=ENABLED 强制 — DISABLED 排除是 V32 既定消费点). CUSTOM 越界校验:
 * processIds 必须全部落在该服务集 ENABLED 集内, 否则 30_166 (不回退静默裁剪 —
 * 用户勾选的机器被解绑/DISABLED 是需要人知道的实况变化).
 * <p>上限: 解析结果 > release.max-items → 30_166 (200 上限对齐拓扑 bind 常量);
 * 结果为空 → 30_165. 输出快照列表供 preview 与创建冻结共用 (同一次解析同一份数据).
 *
 * @author Yanglf
 */
@Service
@RequiredArgsConstructor
public class ReleaseScopeResolver {

    private final ITopologyService topologyService;
    private final ProcessManagedMapper processManagedMapper;
    private final StonePlusProperties properties;

    /** 按三档解析范围 → 实例快照列表 (顺序 = pageInstances 默认序, 进程名+id 稳定排序) */
    public List<ScopeInstance> resolve(String serviceId, ScopeSpec scope) {
        if (scope == null || scope.type() == null) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "发版范围 (scope) 必填");
        }
        int max = properties.getRelease().getMaxItems();
        List<ScopeInstance> instances = switch (scope.type()) {
            case ALL -> pageEnabled(serviceId, null, null, max);
            case CLUSTER -> {
                if (scope.clusterIds().isEmpty()) {
                    throw new BusinessException(ResultCode.VALIDATION_ERROR, "CLUSTER 范围须携带 clusterIds");
                }
                yield pageEnabled(serviceId, scope.clusterIds(), null, max);
            }
            case CUSTOM -> resolveCustom(serviceId, scope.processIds(), max);
        };
        if (instances.isEmpty()) {
            throw new BusinessException(ResultCode.RELEASE_SCOPE_EMPTY);
        }
        return instances;
    }

    /** 单类型便捷重载 (BA4 冻结时 scope 从任务实体解出) */
    public List<ScopeInstance> resolve(String serviceId, ReleaseScopeType type,
                                       List<String> clusterIds, List<String> processIds) {
        return resolve(serviceId, new ScopeSpec(type, clusterIds, processIds));
    }

    /** CUSTOM: 传入 ids 与服务集 ENABLED 集求交, 差集非空 → 30_166 (点名缺失 id) */
    private List<ScopeInstance> resolveCustom(String serviceId, List<String> processIds, int max) {
        if (processIds == null || processIds.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "CUSTOM 范围须携带 processIds");
        }
        if (processIds.size() > max) {
            throw new BusinessException(ResultCode.RELEASE_SCOPE_INVALID,
                    "自定义范围 " + processIds.size() + " 台超过单张发布单上限 " + max);
        }
        List<ScopeInstance> candidates = pageEnabled(serviceId, null, processIds, max);
        Set<String> found = candidates.stream().map(ScopeInstance::processId).collect(Collectors.toSet());
        List<String> missing = processIds.stream().filter(id -> !found.contains(id)).toList();
        if (!missing.isEmpty()) {
            throw new BusinessException(ResultCode.RELEASE_SCOPE_INVALID,
                    "以下实例不属于该服务集或已被禁用: " + missing);
        }
        // pageInstances 按 processIds 反查会保序返回, 但稳妥起见按入参顺序重排 (冻结 row_num 语义一致)
        Map<String, ScopeInstance> byId = candidates.stream()
                .collect(Collectors.toMap(ScopeInstance::processId, Function.identity(), (a, b) -> a));
        return processIds.stream().map(byId::get).toList();
    }

    /**
     * 拉取服务集 (或 ×集群) 的 ENABLED 已绑实例 — maxItems+1 防超限翻页
     * (上限外直接 30_166, 不做静默截断).
     */
    private List<ScopeInstance> pageEnabled(String serviceId, List<String> clusterIds,
                                            List<String> processIds, int max) {
        Set<String> seen = new HashSet<>();
        List<ScopeInstance> merged = new ArrayList<>();
        // null clusterId = 不过滤集群 (ALL 档); List.of 不收 null, 用 singletonList
        List<String> clusters = clusterIds == null || clusterIds.isEmpty()
                ? java.util.Collections.singletonList(null) : clusterIds;
        for (String clusterId : clusters) {
            var page = topologyService.pageInstances(
                    PageQuery.of(1, max + 1L), null, serviceId, clusterId,
                    TopoInstanceStatus.ENABLED, processIds, true, null,
                    null, null, null);
            for (var vo : page.records()) {
                if (seen.add(vo.processId())) {
                    merged.add(toInstance(vo));
                }
            }
            if (merged.size() > max) {
                throw new BusinessException(ResultCode.RELEASE_SCOPE_INVALID,
                        "发版范围 " + merged.size() + " 台超过单张发布单上限 " + max
                                + ", 请用 CLUSTER/CUSTOM 缩小范围");
            }
        }
        return enrich(merged);
    }

    private ScopeInstance toInstance(io.github.alablan.stoneplus.topology.dto.TopoInstanceVO vo) {
        return new ScopeInstance(vo.processId(), null, null, vo.processName(),
                vo.ip(), vo.username(), vo.deployPath(), vo.execStart(), vo.clusterNames());
    }

    /** 补 hostId/accountId (pageInstances 投影不含; 冻结列需要, 按 processIds 一次批量查) */
    private List<ScopeInstance> enrich(List<ScopeInstance> instances) {
        if (instances.isEmpty()) {
            return instances;
        }
        List<String> pids = instances.stream().map(ScopeInstance::processId).toList();
        Map<String, ProcessManaged> processes = processManagedMapper.selectBatchIds(pids).stream()
                .collect(Collectors.toMap(ProcessManaged::getId, Function.identity(), (a, b) -> a,
                        LinkedHashMap::new));
        return instances.stream()
                .map(i -> {
                    ProcessManaged p = processes.get(i.processId());
                    return p == null ? i : new ScopeInstance(i.processId(), p.getHostId(), p.getAccountId(),
                            i.processName(), i.ip(), i.username(), i.deployPath(), i.execStart(), i.clusterNames());
                })
                .toList();
    }
}

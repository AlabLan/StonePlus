package io.github.alablan.stoneplus.topology.service.impl;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.process.dto.PortBinding;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessLabelRelationMapper;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.topology.dto.TopoBatchClusterRequest;
import io.github.alablan.stoneplus.topology.dto.TopoBindRequest;
import io.github.alablan.stoneplus.topology.dto.TopoBindSkipVO;
import io.github.alablan.stoneplus.topology.dto.TopoBindSubmitVO;
import io.github.alablan.stoneplus.topology.dto.TopoClusterCreateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoClusterUpdateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoClusterVO;
import io.github.alablan.stoneplus.topology.dto.TopoDomainAssignRequest;
import io.github.alablan.stoneplus.topology.dto.TopoDomainCreateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoDomainUpdateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoDomainVO;
import io.github.alablan.stoneplus.topology.dto.TopoInstanceUpdateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoInstanceVO;
import io.github.alablan.stoneplus.topology.dto.TopoMembershipBatchVO;
import io.github.alablan.stoneplus.topology.dto.TopoMembershipSkipVO;
import io.github.alablan.stoneplus.topology.dto.TopoOverviewVO;
import io.github.alablan.stoneplus.topology.dto.TopoServiceCreateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoServiceUpdateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoServiceVO;
import io.github.alablan.stoneplus.topology.dto.TopoUnbindRequest;
import io.github.alablan.stoneplus.topology.entity.TopoCluster;
import io.github.alablan.stoneplus.topology.entity.TopoDomain;
import io.github.alablan.stoneplus.topology.entity.TopoInstance;
import io.github.alablan.stoneplus.topology.entity.TopoInstanceCluster;
import io.github.alablan.stoneplus.topology.entity.TopoInstanceStatus;
import io.github.alablan.stoneplus.topology.entity.TopoService;
import io.github.alablan.stoneplus.topology.entity.TopoServiceCategory;
import io.github.alablan.stoneplus.topology.mapper.TopoClusterMapper;
import io.github.alablan.stoneplus.topology.mapper.TopoDomainMapper;
import io.github.alablan.stoneplus.topology.mapper.TopoInstanceClusterMapper;
import io.github.alablan.stoneplus.topology.mapper.TopoInstanceClusterMapper.ClusterMemberCount;
import io.github.alablan.stoneplus.topology.mapper.TopoInstanceClusterMapper.ClusterServiceCount;
import io.github.alablan.stoneplus.topology.mapper.TopoInstanceMapper;
import io.github.alablan.stoneplus.topology.mapper.TopoInstanceMapper.CellStateCount;
import io.github.alablan.stoneplus.topology.mapper.TopoInstanceMapper.InstanceRow;
import io.github.alablan.stoneplus.topology.mapper.TopoInstanceMapper.ServiceClusterCount;
import io.github.alablan.stoneplus.topology.mapper.TopoInstanceMapper.ServiceStateCount;
import io.github.alablan.stoneplus.topology.mapper.TopoServiceMapper;
import io.github.alablan.stoneplus.topology.service.ITopologyService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 服务拓扑门面实现 — 见 {@link ITopologyService} 契约说明.
 * <p>
 * 无 MP ServiceImpl 基类 (域跨 4 表, 直接以 Mapper 编排); uk 冲突兜底对齐
 * ProcessLabelServiceImpl.findOrCreateByName 的 DuplicateKeyException 捕获先例.
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TopologyServiceImpl implements ITopologyService {

    /** 单批绑定/解绑上限 (防误操作护栏, 同 process batch-max-items 的定位; 实例量级下 200 足够) */
    private static final int MAX_BATCH_ITEMS = 200;
    /** 全跳过异常摘要最多点名条数 (对齐 ProcessManagedController.validateAndSubmit 先例) */
    private static final int SKIP_SUMMARY_LIMIT = 5;
    /** listeningPortsJson 反序列化的 {@link TypeReference} (口径同 ProcessManagedController) */
    private static final TypeReference<List<PortBinding>> PORT_BINDING_LIST_TYPE = new TypeReference<>() {};

    /** overview domainId="unassigned" (未归属虚拟桶) 的哨兵值. */
    public static final String DOMAIN_UNASSIGNED = "unassigned";

    private final TopoClusterMapper clusterMapper;
    private final TopoServiceMapper serviceMapper;
    private final TopoDomainMapper domainMapper;
    private final TopoInstanceMapper instanceMapper;
    private final TopoInstanceClusterMapper instanceClusterMapper;
    private final ProcessManagedMapper processManagedMapper;
    private final ProcessLabelRelationMapper labelRelationMapper;

    // ============ 业务域 ============

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TopoDomainVO createDomain(TopoDomainCreateRequest req) {
        String name = req.name().strip();
        assertDomainNameFree(name, null);
        TopoDomain domain = new TopoDomain();
        domain.setName(name);
        domain.setDescription(req.description());
        try {
            domainMapper.insert(domain);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ResultCode.TOPOLOGY_DOMAIN_NAME_DUPLICATE);
        }
        return getDomainVO(domain.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TopoDomainVO updateDomain(String id, TopoDomainUpdateRequest req) {
        TopoDomain existing = mustGetDomain(id);
        String name = req.name().strip();
        if (!name.equals(existing.getName())) {
            assertDomainNameFree(name, id);
        }
        existing.setName(name);
        existing.setDescription(req.description());
        try {
            domainMapper.updateById(existing);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ResultCode.TOPOLOGY_DOMAIN_NAME_DUPLICATE);
        }
        return getDomainVO(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteDomain(String id) {
        TopoDomain existing = mustGetDomain(id);
        long clusters = clusterMapper.selectCount(new LambdaQueryWrapper<TopoCluster>()
                .eq(TopoCluster::getDomainId, id));
        long services = serviceMapper.selectCount(new LambdaQueryWrapper<TopoService>()
                .eq(TopoService::getDomainId, id));
        if (clusters > 0 || services > 0) {
            throw new BusinessException(ResultCode.TOPOLOGY_DOMAIN_NOT_EMPTY,
                    "业务域「" + existing.getName() + "」下仍有 " + clusters + " 个集群、" + services
                            + " 个服务集，请先改归属后再删除");
        }
        domainMapper.deleteById(id);
    }

    @Override
    public List<TopoDomainVO> listDomains() {
        List<TopoDomain> domains = domainMapper.selectList(
                new LambdaQueryWrapper<TopoDomain>().orderByAsc(TopoDomain::getName));
        return toDomainVOs(domains);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void assignClusters(TopoDomainAssignRequest req) {
        List<String> ids = dedupe(req.ids());
        if (ids.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "请至少选择一个集群");
        }
        String domainId = assertAssignDomain(req.domainId());
        Long found = clusterMapper.selectCount(new LambdaQueryWrapper<TopoCluster>()
                .in(TopoCluster::getId, ids));
        if (found == null || found == 0) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "没有可更新的集群（全部不存在）");
        }
        // 显式 set(null): MP 默认 NOT_NULL 会静默跳过 null 值, 清空归属必须走 set
        clusterMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<TopoCluster>()
                .in(TopoCluster::getId, ids)
                .set(TopoCluster::getDomainId, domainId));
        log.info("批量改集群归属: count={}, domainId={}", found, domainId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void assignServices(TopoDomainAssignRequest req) {
        List<String> ids = dedupe(req.ids());
        if (ids.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "请至少选择一个服务集");
        }
        String domainId = assertAssignDomain(req.domainId());
        Long found = serviceMapper.selectCount(new LambdaQueryWrapper<TopoService>()
                .in(TopoService::getId, ids));
        if (found == null || found == 0) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "没有可更新的服务集（全部不存在）");
        }
        serviceMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<TopoService>()
                .in(TopoService::getId, ids)
                .set(TopoService::getDomainId, domainId));
        log.info("批量改服务集归属: count={}, domainId={}", found, domainId);
    }

    /** 批量改归属的 domainId 校验: blank/null = 清空 (返回 null); 非 null 须是存在的域. */
    private String assertAssignDomain(String domainId) {
        if (domainId == null || domainId.isBlank()) {
            return null;
        }
        if (domainMapper.selectById(domainId) == null) {
            throw new BusinessException(ResultCode.TOPOLOGY_DOMAIN_NOT_FOUND);
        }
        return domainId;
    }

    // ============ 集群 ============

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TopoClusterVO createCluster(TopoClusterCreateRequest req) {
        String name = req.name().strip();
        assertClusterNameFree(name, null);
        TopoCluster cluster = new TopoCluster();
        cluster.setName(name);
        cluster.setEnv(req.env());
        cluster.setDescription(req.description());
        cluster.setDomainId(assertDomainExists(req.domainId()));
        try {
            clusterMapper.insert(cluster);
        } catch (DuplicateKeyException e) {
            // 并发撞 uk_cluster_name: DB 兜底, 与前置查重同语义
            throw new BusinessException(ResultCode.TOPOLOGY_CLUSTER_NAME_DUPLICATE);
        }
        return getClusterVO(cluster.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TopoClusterVO updateCluster(String id, TopoClusterUpdateRequest req) {
        TopoCluster existing = mustGetCluster(id);
        String name = req.name().strip();
        if (!name.equals(existing.getName())) {
            assertClusterNameFree(name, id);
        }
        // Pattern A: mutate DB 加载对象, version 自动是 DB 当前值 (乐观锁生效)
        existing.setName(name);
        existing.setEnv(req.env());
        existing.setDescription(req.description());
        existing.setDomainId(assertDomainExists(req.domainId()));
        try {
            clusterMapper.updateById(existing);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ResultCode.TOPOLOGY_CLUSTER_NAME_DUPLICATE);
        }
        return getClusterVO(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteCluster(String id) {
        TopoCluster existing = mustGetCluster(id);
        long members = instanceClusterMapper.countByClusterId(id);
        if (members > 0) {
            throw new BusinessException(ResultCode.TOPOLOGY_CLUSTER_NOT_EMPTY,
                    "集群「" + existing.getName() + "」上仍有 " + members + " 个实例，请先移出后再删除");
        }
        clusterMapper.deleteById(id);
    }

    @Override
    public PageResult<TopoClusterVO> pageClusters(PageQuery query, String keyword) {
        LambdaQueryWrapper<TopoCluster> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like(TopoCluster::getName, keyword).or().like(TopoCluster::getDescription, keyword);
        }
        wrapper.orderByDesc(TopoCluster::getUpdateTime);
        Page<TopoCluster> page = clusterMapper.selectPage(query.toMybatisPage(), wrapper);
        Map<String, Long> memberCounts = instanceClusterMapper.countGroupByCluster().stream()
                .collect(Collectors.toMap(ClusterMemberCount::clusterId, ClusterMemberCount::cnt));
        Map<String, Long> serviceCounts = instanceClusterMapper.countDistinctServiceGroupByCluster().stream()
                .collect(Collectors.toMap(ClusterServiceCount::clusterId, ClusterServiceCount::cnt));
        Map<String, String> domainNames = domainNameMap();
        return PageResult.of(page, c -> toClusterVO(c,
                memberCounts.getOrDefault(c.getId(), 0L), serviceCounts.getOrDefault(c.getId(), 0L), domainNames));
    }

    // ============ 逻辑服务 ============

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TopoServiceVO createService(TopoServiceCreateRequest req) {
        String name = req.name().strip();
        assertServiceNameFree(name, null);
        TopoService service = new TopoService();
        service.setName(name);
        service.setCategory(req.category());
        service.setDescription(req.description());
        service.setDomainId(assertDomainExists(req.domainId()));
        try {
            serviceMapper.insert(service);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ResultCode.TOPOLOGY_SERVICE_NAME_DUPLICATE);
        }
        return getServiceVO(service.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TopoServiceVO updateService(String id, TopoServiceUpdateRequest req) {
        TopoService existing = mustGetService(id);
        String name = req.name().strip();
        if (!name.equals(existing.getName())) {
            assertServiceNameFree(name, id);
        }
        existing.setName(name);
        existing.setCategory(req.category());
        existing.setDescription(req.description());
        existing.setDomainId(assertDomainExists(req.domainId()));
        try {
            serviceMapper.updateById(existing);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ResultCode.TOPOLOGY_SERVICE_NAME_DUPLICATE);
        }
        return getServiceVO(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteService(String id) {
        TopoService existing = mustGetService(id);
        long bound = instanceMapper.countByServiceId(id);
        if (bound > 0) {
            throw new BusinessException(ResultCode.TOPOLOGY_SERVICE_NOT_EMPTY,
                    "服务集「" + existing.getName() + "」下仍有 " + bound + " 个实例，请先移出后再删除");
        }
        serviceMapper.deleteById(id);
    }

    @Override
    public PageResult<TopoServiceVO> pageServices(PageQuery query, String keyword, TopoServiceCategory category) {
        LambdaQueryWrapper<TopoService> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like(TopoService::getName, keyword).or().like(TopoService::getDescription, keyword);
        }
        wrapper.eq(category != null, TopoService::getCategory, category);
        wrapper.orderByDesc(TopoService::getUpdateTime);
        Page<TopoService> page = serviceMapper.selectPage(query.toMybatisPage(), wrapper);
        Map<String, Long> instanceCounts = new HashMap<>();
        for (ServiceStateCount sc : instanceMapper.countGroupByServiceState()) {
            instanceCounts.merge(sc.serviceId(), sc.cnt(), Long::sum);
        }
        Map<String, Long> clusterCounts = instanceMapper.countDistinctClusterGroupByService().stream()
                .collect(Collectors.toMap(ServiceClusterCount::serviceId, ServiceClusterCount::cnt));
        Map<String, Long> unclusteredCounts = instanceMapper.countUnclusteredGroupByService().stream()
                .collect(Collectors.toMap(ServiceClusterCount::serviceId, ServiceClusterCount::cnt));
        Map<String, String> domainNames = domainNameMap();
        return PageResult.of(page, s -> toServiceVO(s,
                instanceCounts.getOrDefault(s.getId(), 0L),
                clusterCounts.getOrDefault(s.getId(), 0L),
                unclusteredCounts.getOrDefault(s.getId(), 0L), domainNames));
    }

    // ============ 实例归属绑定 ============

    @Override
    public PageResult<TopoInstanceVO> pageCandidates(PageQuery query, String keyword, Boolean bound) {
        Page<InstanceRow> page = instanceMapper.selectRowPage(query.toMybatisPage(),
                blankToNull(keyword), bound, null, null, null, null, null, null, null, null);
        return toInstancePage(page);
    }

    @Override
    public PageResult<TopoInstanceVO> pageInstances(PageQuery query, String keyword, String serviceId,
            String clusterId, TopoInstanceStatus status, List<String> processIds,
            Boolean bound, Boolean unclustered, String uptimeOrder,
            List<String> labelIds, String labelMatch) {
        List<String> pids = processIds == null ? null
                : processIds.stream().filter(Objects::nonNull).filter(s -> !s.isBlank()).distinct().toList();
        if (pids != null && pids.size() > MAX_BATCH_ITEMS) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "processIds 单次最多 " + MAX_BATCH_ITEMS + " 个, 当前 " + pids.size() + " 个");
        }
        List<String> lids = labelIds == null ? null
                : labelIds.stream().filter(Objects::nonNull).filter(s -> !s.isBlank()).distinct().toList();
        Page<InstanceRow> page = instanceMapper.selectRowPage(query.toMybatisPage(),
                blankToNull(keyword), bound, unclustered, blankToNull(serviceId), blankToNull(clusterId), status,
                pids == null || pids.isEmpty() ? null : pids,
                normalizeUptimeOrder(uptimeOrder),
                lids == null || lids.isEmpty() ? null : lids,
                lids == null || lids.isEmpty() ? null : normalizeLabelMatch(labelMatch));
        return toInstancePage(page);
    }

    /**
     * labelMatch 白名单归一 (fail-closed): null/空白=默认 ALL; 只认 ALL/ANY (忽略大小写), 其余 400.
     * String 手动解析不走枚举直收 — GlobalExceptionHandler 无 MethodArgumentTypeMismatch 兜底,
     * 未知枚举值会 500 (AccountExportScope 先例).
     */
    private String normalizeLabelMatch(String labelMatch) {
        if (labelMatch == null || labelMatch.isBlank()) {
            return "ALL";
        }
        return switch (labelMatch.trim().toUpperCase()) {
            case "ALL" -> "ALL";
            case "ANY" -> "ANY";
            default -> throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "labelMatch 仅支持 ALL / ANY, 当前: " + labelMatch);
        };
    }

    /**
     * uptimeOrder 白名单归一: 只认 "asc"/"desc" (忽略大小写), 其余/null 一律回退默认排序.
     * SQL 侧走 &lt;choose&gt; 常量分支, 这里归一保证 mapper 参数只能是三值之一.
     */
    private String normalizeUptimeOrder(String uptimeOrder) {
        if (uptimeOrder == null) {
            return null;
        }
        return switch (uptimeOrder.toLowerCase()) {
            case "asc" -> "asc";
            case "desc" -> "desc";
            default -> null;
        };
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateInstance(String id, TopoInstanceUpdateRequest req) {
        TopoInstance existing = mustGetInstance(id);
        // 改绑: serviceId 值不同才校验换归属 (V31 "值不同才拒" 同款判等哲学); 集群成员关系跟随实例不动
        if (req.serviceId() != null && !req.serviceId().isBlank() && !req.serviceId().equals(existing.getServiceId())) {
            if (serviceMapper.selectById(req.serviceId()) == null) {
                throw new BusinessException(ResultCode.TOPOLOGY_SERVICE_NOT_FOUND);
            }
            existing.setServiceId(req.serviceId());
        }
        if (req.status() != null) {
            existing.setStatus(req.status());
        }
        if (req.remark() != null) {
            existing.setRemark(req.remark());
        }
        instanceMapper.updateById(existing);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TopoBindSubmitVO bind(TopoBindRequest req) {
        List<String> processIds = dedupe(req.processIds());
        if (processIds.size() > MAX_BATCH_ITEMS) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "单次最多加入 " + MAX_BATCH_ITEMS + " 个实例，当前 " + processIds.size() + " 个");
        }
        TopoService service = serviceMapper.selectById(req.serviceId());
        if (service == null) {
            throw new BusinessException(ResultCode.TOPOLOGY_SERVICE_NOT_FOUND);
        }
        List<String> clusterIds = req.clusterIds() == null ? List.of() : dedupe(req.clusterIds());
        if (!clusterIds.isEmpty()) {
            List<String> missing = clusterIds.stream().filter(cid -> clusterMapper.selectById(cid) == null).toList();
            if (!missing.isEmpty()) {
                throw new BusinessException(ResultCode.VALIDATION_ERROR, "集群不存在：" + String.join("、", missing));
            }
        }
        // 提交侧管线 (对齐 ProcessBatchSupport: 保序去重 → 逐行 gate → accepted/skipped → 全跳过快速失败)
        Map<String, ProcessManaged> processes = processIds.isEmpty() ? Map.of()
                : processManagedMapper.selectBatchIds(processIds).stream()
                        .collect(Collectors.toMap(ProcessManaged::getId, Function.identity()));
        Map<String, TopoInstance> boundByProcess = processIds.isEmpty() ? Map.of()
                : instanceMapper.selectList(new LambdaQueryWrapper<TopoInstance>()
                        .in(TopoInstance::getProcessId, processIds)).stream()
                        .collect(Collectors.toMap(TopoInstance::getProcessId, Function.identity()));
        Set<String> boundServiceIds = boundByProcess.values().stream()
                .map(TopoInstance::getServiceId).collect(Collectors.toSet());
        Map<String, String> boundServiceNames = boundServiceIds.isEmpty() ? Map.of()
                : serviceMapper.selectBatchIds(boundServiceIds).stream()
                        .collect(Collectors.toMap(TopoService::getId, TopoService::getName));

        List<String> accepted = new ArrayList<>();
        List<TopoBindSkipVO> skipped = new ArrayList<>();
        for (String pid : processIds) {
            ProcessManaged process = processes.get(pid);
            if (process == null) {
                skipped.add(new TopoBindSkipVO(pid, null, "该实例不存在（可能已被删除）"));
                continue;
            }
            TopoInstance bound = boundByProcess.get(pid);
            if (bound != null) {
                // uk_process_id 前置查重: 一个部署路径只归属一个服务集
                String boundName = boundServiceNames.getOrDefault(bound.getServiceId(), bound.getServiceId());
                skipped.add(new TopoBindSkipVO(pid, process.getName(), "已加入服务集「" + boundName + "」"));
                continue;
            }
            accepted.add(pid);
        }
        if (accepted.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "没有可加入的实例（" + skipped.size() + " 条全部被跳过）：" + summarizeSkips(skipped));
        }
        // 建绑定: uk_process_id DB 兜底; 并发双绑属管理端低频竞态, 撞 uk 以异常显式失败 (不吞成 skip)
        List<TopoInstanceCluster> memberships = new ArrayList<>();
        Instant now = Instant.now();
        for (String pid : accepted) {
            TopoInstance instance = new TopoInstance();
            instance.setServiceId(service.getId());
            instance.setProcessId(pid);
            instance.setStatus(TopoInstanceStatus.ENABLED);
            instanceMapper.insert(instance);
            for (String cid : clusterIds) {
                TopoInstanceCluster m = new TopoInstanceCluster();
                m.setInstanceId(instance.getId());
                m.setClusterId(cid);
                // 自定义 batchInsert 不走 AuditFillHandler, 显式填 create_time (ProcessLabelRelation 先例)
                m.setCreateTime(now);
                memberships.add(m);
            }
        }
        if (!memberships.isEmpty()) {
            instanceClusterMapper.batchInsert(memberships);
        }
        log.info("拓扑绑定: service={}, clusterCount={}, accepted={}, skipped={}",
                service.getName(), clusterIds.size(), accepted.size(), skipped.size());
        return new TopoBindSubmitVO(accepted, skipped);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void unbind(TopoUnbindRequest req) {
        List<String> ids = dedupe(req.instanceIds());
        if (ids.size() > MAX_BATCH_ITEMS) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "单次最多移出 " + MAX_BATCH_ITEMS + " 个实例，当前 " + ids.size() + " 个");
        }
        List<TopoInstance> found = ids.isEmpty() ? List.of() : instanceMapper.selectBatchIds(ids);
        if (found.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "没有可移出的实例（" + ids.size() + " 条全部不存在）：可能已被移出");
        }
        List<String> foundIds = found.stream().map(TopoInstance::getId).toList();
        // 同事务级联: 先清成员关系再删绑定 (镜像 label 级联顺序)
        instanceClusterMapper.deleteByInstanceIds(foundIds);
        instanceMapper.deleteByIds(foundIds);
        log.info("拓扑解绑: removed={}, requested={}", foundIds.size(), ids.size());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addMemberships(String instanceId, List<String> clusterIds) {
        TopoInstance instance = mustGetInstance(instanceId);
        List<String> ids = dedupe(clusterIds);
        List<String> missing = ids.stream().filter(cid -> clusterMapper.selectById(cid) == null).toList();
        if (!missing.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "集群不存在：" + String.join("、", missing));
        }
        Set<String> existing = new HashSet<>(instanceClusterMapper.selectClusterIdsByInstanceId(instanceId));
        Instant now = Instant.now();
        List<TopoInstanceCluster> toAdd = ids.stream()
                .filter(cid -> !existing.contains(cid))
                .map(cid -> {
                    TopoInstanceCluster m = new TopoInstanceCluster();
                    m.setInstanceId(instanceId);
                    m.setClusterId(cid);
                    m.setCreateTime(now);
                    return m;
                })
                .toList();
        // 幂等: 已存在的 (instance, cluster) 对静默跳过, uk 兜底
        if (!toAdd.isEmpty()) {
            instanceClusterMapper.batchInsert(toAdd);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void removeMembership(String instanceId, String clusterId) {
        mustGetInstance(instanceId);
        Set<String> existing = new HashSet<>(instanceClusterMapper.selectClusterIdsByInstanceId(instanceId));
        if (!existing.contains(clusterId)) {
            throw new BusinessException(ResultCode.TOPOLOGY_MEMBER_NOT_FOUND);
        }
        instanceClusterMapper.delete(new LambdaQueryWrapper<TopoInstanceCluster>()
                .eq(TopoInstanceCluster::getInstanceId, instanceId)
                .eq(TopoInstanceCluster::getClusterId, clusterId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TopoMembershipBatchVO batchAddMemberships(TopoBatchClusterRequest req) {
        List<String> processIds = dedupe(req.processIds());
        if (processIds.size() > MAX_BATCH_ITEMS) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "单次最多加入 " + MAX_BATCH_ITEMS + " 个实例，当前 " + processIds.size() + " 个");
        }
        List<String> clusterIds = dedupe(req.clusterIds());
        if (clusterIds.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "请至少选择一个集群");
        }
        List<String> missingClusters = clusterIds.stream().filter(cid -> clusterMapper.selectById(cid) == null).toList();
        if (!missingClusters.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "集群不存在：" + String.join("、", missingClusters));
        }
        // 提交侧管线 (镜像 bind: 保序去重 → 逐行 gate → accepted/skipped → 全跳过快速失败)
        // 入参是纳管 id: 经 uk_process_id 解析拓扑实例, 未加入服务集的纳管 id → 行级 skip
        Map<String, TopoInstance> boundByProcess = processIds.isEmpty() ? Map.of()
                : instanceMapper.selectList(new LambdaQueryWrapper<TopoInstance>()
                        .in(TopoInstance::getProcessId, processIds)).stream()
                        .collect(Collectors.toMap(TopoInstance::getProcessId, Function.identity()));
        Map<String, String> processNames = processIds.isEmpty() ? Map.of()
                : processManagedMapper.selectBatchIds(processIds).stream()
                        .collect(Collectors.toMap(ProcessManaged::getId, ProcessManaged::getName));
        List<TopoInstanceCluster> toAdd = new ArrayList<>();
        List<String> accepted = new ArrayList<>();
        List<TopoMembershipSkipVO> skipped = new ArrayList<>();
        Instant now = Instant.now();
        for (String pid : processIds) {
            TopoInstance instance = boundByProcess.get(pid);
            if (instance == null) {
                skipped.add(new TopoMembershipSkipVO(pid, processNames.get(pid), "实例不存在或未加入服务集"));
                continue;
            }
            Set<String> existing = new HashSet<>(instanceClusterMapper.selectClusterIdsByInstanceId(instance.getId()));
            List<String> added = clusterIds.stream().filter(cid -> !existing.contains(cid)).toList();
            if (added.isEmpty()) {
                skipped.add(new TopoMembershipSkipVO(pid, processNames.get(pid), "目标集群均已存在"));
                continue;
            }
            for (String cid : added) {
                TopoInstanceCluster m = new TopoInstanceCluster();
                m.setInstanceId(instance.getId());
                m.setClusterId(cid);
                m.setCreateTime(now);
                toAdd.add(m);
            }
            accepted.add(pid);
        }
        if (accepted.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "没有可加入的实例（" + skipped.size() + " 条全部被跳过）："
                            + skipped.stream().limit(SKIP_SUMMARY_LIMIT)
                                    .map(s -> (s.processName() == null ? s.instanceId() : s.processName()) + ": " + s.reason())
                                    .collect(Collectors.joining("; "))
                            + (skipped.size() > SKIP_SUMMARY_LIMIT ? " 等" + skipped.size() + " 条" : ""));
        }
        // uk_instance_cluster 兜底; 并发竞态属管理端低频, 撞 uk 以异常显式失败 (不吞成 skip)
        if (!toAdd.isEmpty()) {
            instanceClusterMapper.batchInsert(toAdd);
        }
        log.info("拓扑批量加入集群: clusters={}, accepted={}, skipped={}",
                clusterIds.size(), accepted.size(), skipped.size());
        return new TopoMembershipBatchVO(List.copyOf(accepted), skipped);
    }

    // ============ 总览 ============

    @Override
    public TopoOverviewVO overview(String domainId) {
        // 域切片: null/空白/unknown = 全部域 (存量行为); 具体 id / "unassigned" = 双向切片
        String domainFilter = blankToNull(domainId);
        boolean byDomain = domainFilter != null;
        boolean unassigned = byDomain && DOMAIN_UNASSIGNED.equals(domainFilter);
        if (byDomain && !unassigned && domainMapper.selectById(domainFilter) == null) {
            // 非法 id 回退全部域 (fail-open 到存量视图, 不让坏 query 把台账打空)
            domainFilter = null;
            byDomain = false;
        }
        LambdaQueryWrapper<TopoCluster> clusterQ = new LambdaQueryWrapper<TopoCluster>()
                .orderByAsc(TopoCluster::getName);
        LambdaQueryWrapper<TopoService> serviceQ = new LambdaQueryWrapper<TopoService>()
                .orderByAsc(TopoService::getCategory)
                .orderByAsc(TopoService::getName);
        if (byDomain) {
            if (unassigned) {
                clusterQ.isNull(TopoCluster::getDomainId);
                serviceQ.isNull(TopoService::getDomainId);
            } else {
                clusterQ.eq(TopoCluster::getDomainId, domainFilter);
                serviceQ.eq(TopoService::getDomainId, domainFilter);
            }
        }
        List<TopoCluster> clusters = clusterMapper.selectList(clusterQ);
        List<TopoService> services = serviceMapper.selectList(serviceQ);
        Set<String> includedClusterIds = clusters.stream().map(TopoCluster::getId).collect(Collectors.toSet());
        Set<String> includedServiceIds = services.stream().map(TopoService::getId).collect(Collectors.toSet());
        Map<String, String> domainNames = domainNameMap();

        // 选择器恒为全量真实域 (不受切片影响)
        List<TopoOverviewVO.DomainCol> domainCols = domainMapper.selectList(
                new LambdaQueryWrapper<TopoDomain>().orderByAsc(TopoDomain::getName)).stream()
                .map(d -> new TopoOverviewVO.DomainCol(d.getId(), d.getName())).toList();

        long boundCount = instanceMapper.selectCount(null);
        long unboundCount = instanceMapper.countUnboundProcesses();

        Map<String, EnumMap<ProcessBusinessState, Long>> byService = new HashMap<>();
        for (ServiceStateCount sc : instanceMapper.countGroupByServiceState()) {
            byService.computeIfAbsent(sc.serviceId(), k -> new EnumMap<>(ProcessBusinessState.class))
                    .merge(sc.state(), sc.cnt(), Long::sum);
        }
        Map<String, Long> unclusteredByService = instanceMapper.countUnclusteredGroupByService().stream()
                .collect(Collectors.toMap(ServiceClusterCount::serviceId, ServiceClusterCount::cnt));
        List<TopoOverviewVO.ServiceRow> serviceRows = services.stream().map(s -> {
            // 单域视图: 行 original 计数含跨域实例 (本域服务集部署在域外集群), 保持"加入比例"口径不丢数据
            EnumMap<ProcessBusinessState, Long> counts =
                    byService.getOrDefault(s.getId(), new EnumMap<>(ProcessBusinessState.class));
            Map<String, Long> zeroFilled = new LinkedHashMap<>();
            long total = 0;
            for (ProcessBusinessState st : ProcessBusinessState.values()) {
                long v = counts.getOrDefault(st, 0L);
                zeroFilled.put(st.getCode(), v);
                total += v;
            }
            return new TopoOverviewVO.ServiceRow(s.getId(), s.getName(), s.getCategory(),
                    s.getDomainId(), s.getDomainId() == null ? null : domainNames.get(s.getDomainId()),
                    total, unclusteredByService.getOrDefault(s.getId(), 0L), zeroFilled);
        }).toList();


        Map<String, Map<String, EnumMap<ProcessBusinessState, Long>>> byCell = new HashMap<>();
        for (CellStateCount cc : instanceMapper.countGroupByServiceClusterState()) {
            byCell.computeIfAbsent(cc.serviceId(), k -> new HashMap<>())
                    .computeIfAbsent(cc.clusterId(), k -> new EnumMap<>(ProcessBusinessState.class))
                    .merge(cc.state(), cc.cnt(), Long::sum);
        }
        List<TopoOverviewVO.Cell> cells = new ArrayList<>();
        long outOfDomain = 0;
        for (Map.Entry<String, Map<String, EnumMap<ProcessBusinessState, Long>>> e : byCell.entrySet()) {
            for (Map.Entry<String, EnumMap<ProcessBusinessState, Long>> ce : e.getValue().entrySet()) {
                Map<String, Long> stateCounts = new LinkedHashMap<>();
                long total = 0;
                for (Map.Entry<ProcessBusinessState, Long> se : ce.getValue().entrySet()) {
                    stateCounts.put(se.getKey().getCode(), se.getValue());
                    total += se.getValue();
                }
                if (byDomain) {
                    // 跨域格子 → 计入"跨域部署"提示, 不进矩阵格子。双向计数 (恰一侧在切片内):
                    // 本域服务集×域外集群 + 域外服务集×本域集群 — 隐藏了多少数据必须双向诚实,
                    // 否则详情页 (缺口限同域但跨域实卡保留) 与矩阵对不上; 双侧都在域外的格子与本域无关, 不计不显
                    boolean inService = includedServiceIds.contains(e.getKey());
                    boolean inCluster = includedClusterIds.contains(ce.getKey());
                    if (inService != inCluster) {
                        outOfDomain += total;
                    }
                    if (!inService || !inCluster) {
                        continue;
                    }
                }
                cells.add(new TopoOverviewVO.Cell(e.getKey(), ce.getKey(), total, stateCounts));
            }
        }
        cells.sort(Comparator.comparing(TopoOverviewVO.Cell::serviceId)
                .thenComparing(TopoOverviewVO.Cell::clusterId));
        return new TopoOverviewVO(boundCount, unboundCount,
                domainCols,
                clusters.stream().map(c -> new TopoOverviewVO.ClusterCol(c.getId(), c.getName(), c.getEnv(),
                        c.getDomainId(), c.getDomainId() == null ? null : domainNames.get(c.getDomainId()))).toList(),
                serviceRows, cells, outOfDomain);
    }

    // ============ 进程域级联入口 ============

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteByProcessIds(List<String> processIds) {
        if (processIds == null || processIds.isEmpty()) {
            return;
        }
        List<String> ids = processIds.stream()
                .filter(Objects::nonNull).filter(s -> !s.isBlank()).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        List<TopoInstance> instances = instanceMapper.selectList(
                new LambdaQueryWrapper<TopoInstance>().in(TopoInstance::getProcessId, ids));
        if (instances.isEmpty()) {
            return;
        }
        List<String> instanceIds = instances.stream().map(TopoInstance::getId).toList();
        instanceClusterMapper.deleteByInstanceIds(instanceIds);
        instanceMapper.deleteByIds(instanceIds);
        log.info("拓扑级联清理: 清理实例绑定 {} 条 (来源: 主机/账号删除级联)", instanceIds.size());
    }

    @Override
    public String describeBindingByProcessId(String processId) {
        if (processId == null || processId.isBlank()) {
            return null;
        }
        TopoInstance instance = instanceMapper.selectByProcessId(processId);
        if (instance == null) {
            return null;
        }
        TopoService service = serviceMapper.selectById(instance.getServiceId());
        String serviceName = service == null ? instance.getServiceId() : service.getName();
        List<String> clusterIds = instanceClusterMapper.selectClusterIdsByInstanceId(instance.getId());
        if (clusterIds.isEmpty()) {
            return "服务集「" + serviceName + "」";
        }
        String clusterNames = clusterMapper.selectBatchIds(clusterIds).stream()
                .map(TopoCluster::getName).collect(Collectors.joining("、"));
        if (clusterNames.isEmpty()) {
            clusterNames = String.join("、", clusterIds);
        }
        return "服务集「" + serviceName + "」，所在集群 " + clusterNames;
    }

    // ============ 私有工具 ============

    private TopoCluster mustGetCluster(String id) {
        TopoCluster cluster = clusterMapper.selectById(id);
        if (cluster == null) {
            throw new BusinessException(ResultCode.TOPOLOGY_CLUSTER_NOT_FOUND);
        }
        return cluster;
    }

    private TopoService mustGetService(String id) {
        TopoService service = serviceMapper.selectById(id);
        if (service == null) {
            throw new BusinessException(ResultCode.TOPOLOGY_SERVICE_NOT_FOUND);
        }
        return service;
    }

    private TopoInstance mustGetInstance(String id) {
        TopoInstance instance = instanceMapper.selectById(id);
        if (instance == null) {
            throw new BusinessException(ResultCode.TOPOLOGY_INSTANCE_NOT_FOUND);
        }
        return instance;
    }

    private void assertClusterNameFree(String name, String excludeId) {
        Long cnt = clusterMapper.selectCount(new LambdaQueryWrapper<TopoCluster>()
                .eq(TopoCluster::getName, name)
                .ne(excludeId != null, TopoCluster::getId, excludeId));
        if (cnt != null && cnt > 0) {
            throw new BusinessException(ResultCode.TOPOLOGY_CLUSTER_NAME_DUPLICATE);
        }
    }

    private void assertServiceNameFree(String name, String excludeId) {
        Long cnt = serviceMapper.selectCount(new LambdaQueryWrapper<TopoService>()
                .eq(TopoService::getName, name)
                .ne(excludeId != null, TopoService::getId, excludeId));
        if (cnt != null && cnt > 0) {
            throw new BusinessException(ResultCode.TOPOLOGY_SERVICE_NAME_DUPLICATE);
        }
    }

    private TopoClusterVO getClusterVO(String id) {
        TopoCluster cluster = mustGetCluster(id);
        long members = instanceClusterMapper.countByClusterId(id);
        long svcCount = instanceClusterMapper.countDistinctServiceGroupByCluster().stream()
                .filter(x -> id.equals(x.clusterId()))
                .findFirst().map(ClusterServiceCount::cnt).orElse(0L);
        return toClusterVO(cluster, members, svcCount, domainNameMap());
    }

    private TopoServiceVO getServiceVO(String id) {
        TopoService service = mustGetService(id);
        long instances = instanceMapper.countByServiceId(id);
        long clusterCount = instanceMapper.countDistinctClusterGroupByService().stream()
                .filter(x -> id.equals(x.serviceId()))
                .findFirst().map(ServiceClusterCount::cnt).orElse(0L);
        long unclustered = instanceMapper.countUnclusteredGroupByService().stream()
                .filter(x -> id.equals(x.serviceId()))
                .findFirst().map(ServiceClusterCount::cnt).orElse(0L);
        return toServiceVO(service, instances, clusterCount, unclustered, domainNameMap());
    }

    private TopoClusterVO toClusterVO(TopoCluster c, long memberCount, long serviceCount,
            Map<String, String> domainNames) {
        return new TopoClusterVO(c.getId(), c.getName(), c.getEnv(), c.getDescription(),
                c.getDomainId(), c.getDomainId() == null ? null : domainNames.get(c.getDomainId()),
                memberCount, serviceCount, c.getCreateTime(), c.getUpdateTime());
    }

    private TopoServiceVO toServiceVO(TopoService s, long instanceCount, long clusterCount,
            long unclusteredCount, Map<String, String> domainNames) {
        return new TopoServiceVO(s.getId(), s.getName(), s.getCategory(), s.getDescription(),
                s.getDomainId(), s.getDomainId() == null ? null : domainNames.get(s.getDomainId()),
                instanceCount, clusterCount, unclusteredCount, s.getCreateTime(), s.getUpdateTime());
    }

    // ============ 业务域私有工具 ============

    /** 域 id → 名映射 (一次 IN, 防 N+1); 全量域数量小, 全查即可. */
    private Map<String, String> domainNameMap() {
        return domainMapper.selectList(null).stream()
                .collect(Collectors.toMap(TopoDomain::getId, TopoDomain::getName, (a, b) -> a));
    }

    /** 非空 domainId 须存在, 否则 TOPOLOGY_DOMAIN_NOT_FOUND; null/blank 归一为 null (= 清空归属). */
    private String assertDomainExists(String domainId) {
        if (domainId == null || domainId.isBlank()) {
            return null;
        }
        if (domainMapper.selectById(domainId) == null) {
            throw new BusinessException(ResultCode.TOPOLOGY_DOMAIN_NOT_FOUND);
        }
        return domainId;
    }

    private TopoDomain mustGetDomain(String id) {
        TopoDomain domain = domainMapper.selectById(id);
        if (domain == null) {
            throw new BusinessException(ResultCode.TOPOLOGY_DOMAIN_NOT_FOUND);
        }
        return domain;
    }

    private void assertDomainNameFree(String name, String excludeId) {
        Long cnt = domainMapper.selectCount(new LambdaQueryWrapper<TopoDomain>()
                .eq(TopoDomain::getName, name)
                .ne(excludeId != null, TopoDomain::getId, excludeId));
        if (cnt != null && cnt > 0) {
            throw new BusinessException(ResultCode.TOPOLOGY_DOMAIN_NAME_DUPLICATE);
        }
    }

    private TopoDomainVO getDomainVO(String id) {
        return toDomainVOs(List.of(mustGetDomain(id))).get(0);
    }

    /** 批量补 clusterCount / serviceCount (防 N+1). */
    private List<TopoDomainVO> toDomainVOs(List<TopoDomain> domains) {
        Map<String, Long> clusterCounts = clusterMapper.selectList(null).stream()
                .filter(c -> c.getDomainId() != null)
                .collect(Collectors.groupingBy(TopoCluster::getDomainId, Collectors.counting()));
        Map<String, Long> serviceCounts = serviceMapper.selectList(null).stream()
                .filter(s -> s.getDomainId() != null)
                .collect(Collectors.groupingBy(TopoService::getDomainId, Collectors.counting()));
        return domains.stream()
                .map(d -> new TopoDomainVO(d.getId(), d.getName(), d.getDescription(),
                        clusterCounts.getOrDefault(d.getId(), 0L),
                        serviceCounts.getOrDefault(d.getId(), 0L),
                        d.getCreateTime(), d.getUpdateTime()))
                .toList();
    }

    private PageResult<TopoInstanceVO> toInstancePage(Page<InstanceRow> page) {
        List<TopoInstanceVO> vos = toInstanceVOs(page.getRecords());
        return new PageResult<>(page.getTotal(), page.getCurrent(), page.getSize(), page.getPages(), vos);
    }

    /** 批量补 serviceName / clusterIds / clusterNames / labelIds (防 N+1, 对齐 ProcessManagedController labelMap 先例). */
    private List<TopoInstanceVO> toInstanceVOs(List<InstanceRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Set<String> serviceIds = rows.stream().map(InstanceRow::serviceId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<String, String> serviceNames = serviceIds.isEmpty() ? Map.of()
                : serviceMapper.selectBatchIds(serviceIds).stream()
                        .collect(Collectors.toMap(TopoService::getId, TopoService::getName));
        List<String> instanceIds = rows.stream().map(InstanceRow::instanceId)
                .filter(Objects::nonNull).distinct().toList();
        Map<String, List<String>> clustersByInstance = instanceIds.isEmpty() ? Map.of()
                : instanceClusterMapper.selectByInstanceIds(instanceIds).stream()
                        .collect(Collectors.groupingBy(TopoInstanceCluster::getInstanceId,
                                Collectors.mapping(TopoInstanceCluster::getClusterId, Collectors.toList())));
        Set<String> allClusterIds = clustersByInstance.values().stream()
                .flatMap(List::stream).collect(Collectors.toSet());
        Map<String, String> clusterNames = allClusterIds.isEmpty() ? Map.of()
                : clusterMapper.selectBatchIds(allClusterIds).stream()
                        .collect(Collectors.toMap(TopoCluster::getId, TopoCluster::getName));
        // 标签挂在进程锚点上 (与绑定无关, 未绑行照常携带); 一次 IN + 内存分组, 同 mapLabelIds 先例
        List<String> processIds = rows.stream().map(InstanceRow::processId)
                .filter(Objects::nonNull).distinct().toList();
        Map<String, List<String>> labelsByProcess = processIds.isEmpty() ? Map.of()
                : labelRelationMapper.selectByProcessIds(processIds).stream()
                        .collect(Collectors.groupingBy(r -> r.getProcessId(),
                                Collectors.mapping(r -> r.getLabelId(), Collectors.toList())));
        return rows.stream().map(r -> {
            List<String> cIds = r.instanceId() == null
                    ? List.of() : clustersByInstance.getOrDefault(r.instanceId(), List.of());
            List<String> cNames = cIds.stream().map(cid -> clusterNames.getOrDefault(cid, cid)).toList();
            List<String> labelIds = r.processId() == null
                    ? List.of() : labelsByProcess.getOrDefault(r.processId(), List.of());
            // listeningPorts 三态: null(未采集/未知) → VO 也 null; 旧格式解析失败兜底 null (同 ProcessManagedController)
            List<PortBinding> ports = r.listeningPortsJson() == null
                    ? null
                    : JsonUtils.fromJson(r.listeningPortsJson(), PORT_BINDING_LIST_TYPE);
            return new TopoInstanceVO(r.instanceId(), r.serviceId(),
                    r.serviceId() == null ? null : serviceNames.get(r.serviceId()),
                    r.processId(), r.processName(), r.ip(), r.username(), r.deployPath(),
                    r.businessState(), r.status(), r.remark(), cIds, cNames, labelIds,
                    r.createTime(), r.updateTime(), r.processStartTime(), ports,
                    r.mainPid(), r.execStart(), r.execStop(),
                    r.debugRunning(), r.lastMatchCount(), r.lastHealthCheckAt());
        }).toList();
    }

    /** 保序去重 (对齐 ProcessManagedController.validateAndSubmit 先例). */
    private List<String> dedupe(List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return new ArrayList<>(new LinkedHashSet<>(ids));
    }

    private String summarizeSkips(List<TopoBindSkipVO> skipped) {
        return skipped.stream()
                .limit(SKIP_SUMMARY_LIMIT)
                .map(s -> (s.name() == null ? s.processId() : s.name()) + ": " + s.reason())
                .collect(Collectors.joining("; "))
                + (skipped.size() > SKIP_SUMMARY_LIMIT ? " 等" + skipped.size() + " 条" : "");
    }

    private String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}

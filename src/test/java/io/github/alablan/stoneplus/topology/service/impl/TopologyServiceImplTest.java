package io.github.alablan.stoneplus.topology.service.impl;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessLabelRelationMapper;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.topology.dto.TopoBatchClusterRequest;
import io.github.alablan.stoneplus.topology.dto.TopoBindRequest;
import io.github.alablan.stoneplus.topology.dto.TopoBindSubmitVO;
import io.github.alablan.stoneplus.topology.dto.TopoClusterCreateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoInstanceUpdateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoMembershipBatchVO;
import io.github.alablan.stoneplus.topology.dto.TopoMembershipSkipVO;
import io.github.alablan.stoneplus.topology.entity.TopoServiceCategory;
import io.github.alablan.stoneplus.topology.entity.TopoCluster;
import io.github.alablan.stoneplus.topology.entity.TopoDomain;
import io.github.alablan.stoneplus.topology.entity.TopoInstance;
import io.github.alablan.stoneplus.topology.entity.TopoInstanceCluster;
import io.github.alablan.stoneplus.topology.entity.TopoInstanceStatus;
import io.github.alablan.stoneplus.topology.entity.TopoService;
import io.github.alablan.stoneplus.topology.mapper.TopoClusterMapper;
import io.github.alablan.stoneplus.topology.mapper.TopoDomainMapper;
import io.github.alablan.stoneplus.topology.mapper.TopoInstanceClusterMapper;
import io.github.alablan.stoneplus.topology.mapper.TopoInstanceMapper;
import io.github.alablan.stoneplus.topology.mapper.TopoServiceMapper;
import io.github.alablan.stoneplus.topology.service.ITopologyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DuplicateKeyException;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 拓扑门面单测 (纯 Mockito 无 Spring): 查重 / 两级删除拦截 / bind 行级管线 /
 * 改绑判等 / 幂等补挂 / 级联清理 / overview 零填充.
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TopologyServiceImplTest {

    @Mock private TopoClusterMapper clusterMapper;
    @Mock private TopoServiceMapper serviceMapper;
    @Mock private TopoDomainMapper domainMapper;
    @Mock private TopoInstanceMapper instanceMapper;
    @Mock private TopoInstanceClusterMapper instanceClusterMapper;
    @Mock private ProcessManagedMapper processManagedMapper;
    @Mock private ProcessLabelRelationMapper labelRelationMapper;

    private ITopologyService service;

    @BeforeEach
    void setUp() {
        service = new TopologyServiceImpl(clusterMapper, serviceMapper, domainMapper, instanceMapper,
                instanceClusterMapper, processManagedMapper, labelRelationMapper);
        // overview 恒查全量域供选择器; 默认空列表, 域相关用例再覆写
        lenient().when(domainMapper.selectList(any())).thenReturn(List.of());
    }

    // ---- 造数工具 ----

    private TopoCluster cluster(String id, String name) {
        TopoCluster c = new TopoCluster();
        c.setId(id);
        c.setName(name);
        return c;
    }

    private TopoService topoService(String id, String name) {
        TopoService s = new TopoService();
        s.setId(id);
        s.setName(name);
        return s;
    }

    private TopoInstance instance(String id, String serviceId, String processId) {
        TopoInstance t = new TopoInstance();
        t.setId(id);
        t.setServiceId(serviceId);
        t.setProcessId(processId);
        t.setStatus(TopoInstanceStatus.ENABLED);
        return t;
    }

    private ProcessManaged process(String id, String name) {
        ProcessManaged p = new ProcessManaged();
        p.setId(id);
        p.setName(name);
        return p;
    }

    @Nested
    class ClusterCrud {

        @Test
        void create_rejectsDuplicateName() {
            when(clusterMapper.selectCount(any())).thenReturn(1L);
            assertThatThrownBy(() -> service.createCluster(new TopoClusterCreateRequest("集群A", null, null, null)))
                    .isInstanceOfSatisfying(BusinessException.class, e ->
                            assertThat(e.getResultCode()).isEqualTo(ResultCode.TOPOLOGY_CLUSTER_NAME_DUPLICATE));
            verify(clusterMapper, never()).insert(any(TopoCluster.class));
        }

        @Test
        void create_duplicateKeyRace_mapsToNameDuplicate() {
            when(clusterMapper.selectCount(any())).thenReturn(0L);
            when(clusterMapper.insert(any(TopoCluster.class))).thenThrow(new DuplicateKeyException("uk"));
            assertThatThrownBy(() -> service.createCluster(new TopoClusterCreateRequest("集群A", null, null, null)))
                    .isInstanceOfSatisfying(BusinessException.class, e ->
                            assertThat(e.getResultCode()).isEqualTo(ResultCode.TOPOLOGY_CLUSTER_NAME_DUPLICATE));
        }

        @Test
        void delete_intercepts_whenMembersExist() {
            when(clusterMapper.selectById("c1")).thenReturn(cluster("c1", "集群A"));
            when(instanceClusterMapper.countByClusterId("c1")).thenReturn(3L);
            assertThatThrownBy(() -> service.deleteCluster("c1"))
                    .isInstanceOfSatisfying(BusinessException.class, e -> {
                        assertThat(e.getResultCode()).isEqualTo(ResultCode.TOPOLOGY_CLUSTER_NOT_EMPTY);
                        assertThat(e.getMessage()).contains("集群A").contains("3");
                    });
            verify(clusterMapper, never()).deleteById(anyString());
        }

        @Test
        void delete_ok_whenEmpty() {
            when(clusterMapper.selectById("c1")).thenReturn(cluster("c1", "集群A"));
            when(instanceClusterMapper.countByClusterId("c1")).thenReturn(0L);
            service.deleteCluster("c1");
            verify(clusterMapper).deleteById("c1");
        }
    }

    @Nested
    class ServiceCrud {

        @Test
        void delete_intercepts_whenInstancesBound() {
            when(serviceMapper.selectById("s1")).thenReturn(topoService("s1", "order-service"));
            when(instanceMapper.countByServiceId("s1")).thenReturn(2L);
            assertThatThrownBy(() -> service.deleteService("s1"))
                    .isInstanceOfSatisfying(BusinessException.class, e -> {
                        assertThat(e.getResultCode()).isEqualTo(ResultCode.TOPOLOGY_SERVICE_NOT_EMPTY);
                        assertThat(e.getMessage()).contains("order-service").contains("2");
                    });
            verify(serviceMapper, never()).deleteById(anyString());
        }
    }

    @Nested
    class Bind {

        @Test
        void rejects_unknownService() {
            when(serviceMapper.selectById("sX")).thenReturn(null);
            assertThatThrownBy(() -> service.bind(new TopoBindRequest(List.of("p1"), "sX", null)))
                    .isInstanceOfSatisfying(BusinessException.class, e ->
                            assertThat(e.getResultCode()).isEqualTo(ResultCode.TOPOLOGY_SERVICE_NOT_FOUND));
        }

        @Test
        void rejects_unknownCluster_wholeRequest() {
            when(serviceMapper.selectById("s1")).thenReturn(topoService("s1", "order-service"));
            when(clusterMapper.selectById("cX")).thenReturn(null);
            assertThatThrownBy(() -> service.bind(new TopoBindRequest(List.of("p1"), "s1", List.of("cX"))))
                    .isInstanceOfSatisfying(BusinessException.class, e -> {
                        assertThat(e.getResultCode()).isEqualTo(ResultCode.VALIDATION_ERROR);
                        assertThat(e.getMessage()).contains("集群不存在").contains("cX");
                    });
            verify(instanceMapper, never()).insert(any(TopoInstance.class));
        }

        @Test
        void rejects_overBatchCap() {
            List<String> tooMany = IntStream.rangeClosed(1, 201).mapToObj(i -> "p" + i).toList();
            when(serviceMapper.selectById("s1")).thenReturn(topoService("s1", "order-service"));
            assertThatThrownBy(() -> service.bind(new TopoBindRequest(tooMany, "s1", null)))
                    .isInstanceOfSatisfying(BusinessException.class, e ->
                            assertThat(e.getMessage()).contains("最多加入 200").contains("201"));
        }

        @Test
        void allSkipped_failsFast_withSummary() {
            when(serviceMapper.selectById("s1")).thenReturn(topoService("s1", "order-service"));
            // p1 不存在, p2 已归属 s2
            when(processManagedMapper.selectBatchIds(any())).thenReturn(List.of(process("p2", "订单")));
            when(instanceMapper.selectList(any())).thenReturn(List.of(instance("t9", "s2", "p2")));
            when(serviceMapper.selectBatchIds(any())).thenReturn(List.of(topoService("s2", "user-service")));
            assertThatThrownBy(() -> service.bind(new TopoBindRequest(List.of("p1", "p2"), "s1", null)))
                    .isInstanceOfSatisfying(BusinessException.class, e -> {
                        assertThat(e.getResultCode()).isEqualTo(ResultCode.VALIDATION_ERROR);
                        assertThat(e.getMessage()).contains("全部被跳过").contains("user-service");
                    });
            verify(instanceMapper, never()).insert(any(TopoInstance.class));
        }

        @Test
        void ok_createsInstance_andMemberships_withCreateTime() {
            when(serviceMapper.selectById("s1")).thenReturn(topoService("s1", "order-service"));
            when(clusterMapper.selectById("c1")).thenReturn(cluster("c1", "集群A"));
            when(processManagedMapper.selectBatchIds(any())).thenReturn(List.of(process("p1", "订单")));
            when(instanceMapper.selectList(any())).thenReturn(List.of());
            when(instanceMapper.insert(any(TopoInstance.class))).thenAnswer(inv -> {
                TopoInstance t = inv.getArgument(0);
                t.setId("ti1");
                return 1;
            });
            TopoBindSubmitVO vo = service.bind(new TopoBindRequest(List.of("p1", "p1"), "s1", List.of("c1")));
            // 入参重复 p1 去重, 只建一条
            assertThat(vo.accepted()).containsExactly("p1");
            ArgumentCaptor<TopoInstance> instCaptor = ArgumentCaptor.forClass(TopoInstance.class);
            verify(instanceMapper).insert(instCaptor.capture());
            assertThat(instCaptor.getValue().getServiceId()).isEqualTo("s1");
            assertThat(instCaptor.getValue().getProcessId()).isEqualTo("p1");
            assertThat(instCaptor.getValue().getStatus()).isEqualTo(TopoInstanceStatus.ENABLED);
            ArgumentCaptor<List<TopoInstanceCluster>> memberCaptor = ArgumentCaptor.captor();
            verify(instanceClusterMapper).batchInsert(memberCaptor.capture());
            assertThat(memberCaptor.getValue()).hasSize(1);
            TopoInstanceCluster m = memberCaptor.getValue().get(0);
            assertThat(m.getInstanceId()).isEqualTo("ti1");
            assertThat(m.getClusterId()).isEqualTo("c1");
            assertThat(m.getCreateTime()).isNotNull(); // 自定义 batchInsert 不走 AuditFillHandler, 必须显式填
        }

        @Test
        void skipReason_carriesBoundServiceName_mixedBatch() {
            when(serviceMapper.selectById("s1")).thenReturn(topoService("s1", "order-service"));
            // p1 已归属 s2 (跳过), p2 未绑 (收下) — 单进程全跳过会 400, 混合批次才能断言 skipped VO
            when(processManagedMapper.selectBatchIds(any()))
                    .thenReturn(List.of(process("p1", "订单"), process("p2", "用户")));
            when(instanceMapper.selectList(any())).thenReturn(List.of(instance("t9", "s2", "p1")));
            when(serviceMapper.selectBatchIds(any())).thenReturn(List.of(topoService("s2", "user-service")));
            TopoBindSubmitVO vo = service.bind(new TopoBindRequest(List.of("p1", "p2"), "s1", null));
            assertThat(vo.accepted()).containsExactly("p2");
            assertThat(vo.skipped()).hasSize(1);
            assertThat(vo.skipped().get(0).processId()).isEqualTo("p1");
            assertThat(vo.skipped().get(0).reason()).contains("user-service");
        }
    }

    @Nested
    class UpdateInstance {

        @Test
        void rebind_rejects_unknownTargetService() {
            when(instanceMapper.selectById("t1")).thenReturn(instance("t1", "s1", "p1"));
            when(serviceMapper.selectById("sX")).thenReturn(null);
            assertThatThrownBy(() -> service.updateInstance("t1",
                    new TopoInstanceUpdateRequest("sX", null, null)))
                    .isInstanceOfSatisfying(BusinessException.class, e ->
                            assertThat(e.getResultCode()).isEqualTo(ResultCode.TOPOLOGY_SERVICE_NOT_FOUND));
        }

        @Test
        void rebind_sameValue_skipsValidation() {
            when(instanceMapper.selectById("t1")).thenReturn(instance("t1", "s1", "p1"));
            service.updateInstance("t1",
                    new TopoInstanceUpdateRequest("s1", null, null));
            verify(serviceMapper, never()).selectById(anyString()); // 值相同不查 (V31 判等哲学)
            verify(instanceMapper).updateById(any(TopoInstance.class));
        }

        @Test
        void rebind_updatesServiceId_keepsStatus() {
            TopoInstance existing = instance("t1", "s1", "p1");
            when(instanceMapper.selectById("t1")).thenReturn(existing);
            when(serviceMapper.selectById("s2")).thenReturn(topoService("s2", "user-service"));
            service.updateInstance("t1",
                    new TopoInstanceUpdateRequest("s2",
                            TopoInstanceStatus.DISABLED, "维护中"));
            ArgumentCaptor<TopoInstance> captor = ArgumentCaptor.forClass(TopoInstance.class);
            verify(instanceMapper).updateById(captor.capture());
            assertThat(captor.getValue().getServiceId()).isEqualTo("s2");
            assertThat(captor.getValue().getStatus()).isEqualTo(TopoInstanceStatus.DISABLED);
        }
    }

    @Nested
    class Membership {

        @Test
        void add_idempotent_skipsExistingPair() {
            when(instanceMapper.selectById("t1")).thenReturn(instance("t1", "s1", "p1"));
            when(clusterMapper.selectById("c1")).thenReturn(cluster("c1", "集群A"));
            when(clusterMapper.selectById("c2")).thenReturn(cluster("c2", "集群B"));
            when(instanceClusterMapper.selectClusterIdsByInstanceId("t1")).thenReturn(List.of("c1"));
            service.addMemberships("t1", List.of("c1", "c2"));
            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<TopoInstanceCluster>> captor = ArgumentCaptor.captor();
            verify(instanceClusterMapper).batchInsert(captor.capture());
            assertThat(captor.getValue()).extracting(TopoInstanceCluster::getClusterId).containsExactly("c2");
        }

        @Test
        void remove_rejects_missingPair() {
            when(instanceMapper.selectById("t1")).thenReturn(instance("t1", "s1", "p1"));
            when(instanceClusterMapper.selectClusterIdsByInstanceId("t1")).thenReturn(List.of("c1"));
            assertThatThrownBy(() -> service.removeMembership("t1", "c2"))
                    .isInstanceOfSatisfying(BusinessException.class, e ->
                            assertThat(e.getResultCode()).isEqualTo(ResultCode.TOPOLOGY_MEMBER_NOT_FOUND));
        }

        // ---- 批量加入集群 (batchAddMemberships, 入参 = 纳管 id) ----

        @Test
        void batchAdd_rejects_unknownCluster_wholeRequest() {
            when(clusterMapper.selectById("cX")).thenReturn(null);
            assertThatThrownBy(() -> service.batchAddMemberships(
                            new TopoBatchClusterRequest(List.of("p1"), List.of("cX"))))
                    .isInstanceOfSatisfying(BusinessException.class, e ->
                            assertThat(e.getResultCode()).isEqualTo(ResultCode.VALIDATION_ERROR));
            verify(instanceClusterMapper, never()).batchInsert(anyList());
        }

        @Test
        void batchAdd_rejects_overBatchCap() {
            List<String> ids = new ArrayList<>();
            for (int i = 0; i < 201; i++) {
                ids.add("p" + i);
            }
            assertThatThrownBy(() -> service.batchAddMemberships(
                            new TopoBatchClusterRequest(ids, List.of("c1"))))
                    .isInstanceOfSatisfying(BusinessException.class, e ->
                            assertThat(e.getMessage()).contains("单次最多加入 200 个实例"));
        }

        @Test
        void batchAdd_mixedBatch_skipsExistingAndUnbound() {
            when(clusterMapper.selectById("c2")).thenReturn(cluster("c2", "集群B"));
            when(instanceMapper.selectList(any())).thenReturn(
                    List.of(instance("t1", "s1", "p1"), instance("t2", "s1", "p2")));
            when(processManagedMapper.selectBatchIds(anyList())).thenReturn(
                    List.of(process("p1", "order-service"), process("p2", "order-worker")));
            when(instanceClusterMapper.selectClusterIdsByInstanceId("t1")).thenReturn(List.of("c2"));
            when(instanceClusterMapper.selectClusterIdsByInstanceId("t2")).thenReturn(List.of());
            TopoMembershipBatchVO vo = service.batchAddMemberships(
                    new TopoBatchClusterRequest(List.of("p1", "p2", "pGhost"), List.of("c2")));
            // p1: 目标集群均已存在 → skip; p2: 新增; pGhost: 未加入服务集 → skip
            assertThat(vo.accepted()).containsExactly("p2");
            assertThat(vo.skipped()).extracting(TopoMembershipSkipVO::instanceId, TopoMembershipSkipVO::reason)
                    .containsExactly(
                            tuple("p1", "目标集群均已存在"),
                            tuple("pGhost", "实例不存在或未加入服务集"));
            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<TopoInstanceCluster>> captor = ArgumentCaptor.captor();
            verify(instanceClusterMapper).batchInsert(captor.capture());
            assertThat(captor.getValue()).extracting(TopoInstanceCluster::getInstanceId, TopoInstanceCluster::getClusterId)
                    .containsExactly(tuple("t2", "c2"));
        }

        @Test
        void batchAdd_allSkipped_failsFast() {
            when(clusterMapper.selectById("c2")).thenReturn(cluster("c2", "集群B"));
            when(instanceMapper.selectList(any())).thenReturn(List.of(instance("t1", "s1", "p1")));
            when(processManagedMapper.selectBatchIds(anyList())).thenReturn(List.of(process("p1", "order-service")));
            when(instanceClusterMapper.selectClusterIdsByInstanceId("t1")).thenReturn(List.of("c2"));
            assertThatThrownBy(() -> service.batchAddMemberships(
                            new TopoBatchClusterRequest(List.of("p1"), List.of("c2"))))
                    .isInstanceOfSatisfying(BusinessException.class, e -> {
                        assertThat(e.getResultCode()).isEqualTo(ResultCode.VALIDATION_ERROR);
                        assertThat(e.getMessage()).contains("没有可加入的实例").contains("目标集群均已存在");
                    });
        }
    }

    @Nested
    class ProcessCascade {

        @Test
        void deleteByProcessIds_cleansInstances_thenMemberships() {
            when(instanceMapper.selectList(any())).thenReturn(
                    List.of(instance("t1", "s1", "p1"), instance("t2", "s1", "p2")));
            service.deleteByProcessIds(List.of("p1", "p2"));
            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<String>> idsCaptor = ArgumentCaptor.captor();
            verify(instanceClusterMapper).deleteByInstanceIds(idsCaptor.capture());
            assertThat(idsCaptor.getValue()).containsExactlyInAnyOrder("t1", "t2");
            verify(instanceMapper).deleteByIds(List.of("t1", "t2"));
        }

        @Test
        void deleteByProcessIds_noop_whenNothingBound() {
            when(instanceMapper.selectList(any())).thenReturn(List.of());
            service.deleteByProcessIds(List.of("p1"));
            verify(instanceClusterMapper, never()).deleteByInstanceIds(any());
            verify(instanceMapper, never()).deleteByIds(any());
        }

        @Test
        void describeBinding_null_whenUnbound() {
            when(instanceMapper.selectByProcessId("p1")).thenReturn(null);
            assertThat(service.describeBindingByProcessId("p1")).isNull();
        }

        @Test
        void describeBinding_formatsServiceAndClusters() {
            when(instanceMapper.selectByProcessId("p1")).thenReturn(instance("t1", "s1", "p1"));
            when(serviceMapper.selectById("s1")).thenReturn(topoService("s1", "order-service"));
            when(instanceClusterMapper.selectClusterIdsByInstanceId("t1")).thenReturn(List.of("c1", "c2"));
            when(clusterMapper.selectBatchIds(any())).thenReturn(
                    List.of(cluster("c1", "集群A"), cluster("c2", "集群B")));
            assertThat(service.describeBindingByProcessId("p1"))
                    .isEqualTo("服务集「order-service」，所在集群 集群A、集群B");
        }
    }

    @Nested
    class Overview {

        @Test
        void zeroFillsServiceRows_andAggregatesCells() {
            when(clusterMapper.selectList(any())).thenReturn(List.of(cluster("c1", "集群A")));
            when(serviceMapper.selectList(any())).thenReturn(List.of(
                    topoServiceWithCategory("s1", "order-service")));
            when(instanceMapper.selectCount(any())).thenReturn(1L);
            when(instanceMapper.countUnboundProcesses()).thenReturn(2L);
            when(instanceMapper.countGroupByServiceState()).thenReturn(
                    List.of(new TopoInstanceMapper.ServiceStateCount("s1", ProcessBusinessState.ACTIVE, 1L)));
            when(instanceMapper.countGroupByServiceClusterState()).thenReturn(
                    List.of(new TopoInstanceMapper.CellStateCount("s1", "c1", ProcessBusinessState.FAILED, 2L)));

            var vo = service.overview(null);
            assertThat(vo.boundCount()).isEqualTo(1);
            assertThat(vo.unboundCount()).isEqualTo(2);
            assertThat(vo.clusters()).hasSize(1);
            // 服务行: 全 6 态零填充, total = 各态之和
            assertThat(vo.services()).hasSize(1);
            var row = vo.services().get(0);
            assertThat(row.total()).isEqualTo(1);
            assertThat(row.unclusteredCount()).isZero();
            assertThat(row.stateCounts()).containsEntry("ACTIVE", 1L)
                    .containsKeys(ProcessBusinessState.DRAFT.getCode(), ProcessBusinessState.FAILED.getCode());
            assertThat(row.stateCounts()).hasSize(ProcessBusinessState.values().length);
            // 格子: 只含非零态
            assertThat(vo.cells()).hasSize(1);
            assertThat(vo.cells().get(0).total()).isEqualTo(2);
            assertThat(vo.cells().get(0).stateCounts()).containsOnlyKeys("FAILED");
        }

        private TopoService topoServiceWithCategory(String id, String name) {
            TopoService s = topoService(id, name);
            s.setCategory(TopoServiceCategory.APP);
            return s;
        }
    }

    @Nested
    class Domain {

        private TopoDomain domain(String id, String name) {
            TopoDomain d = new TopoDomain();
            d.setId(id);
            d.setName(name);
            return d;
        }

        @Test
        void deleteDomain_intercepts_whenClusterOrServiceBound() {
            when(domainMapper.selectById("d1")).thenReturn(domain("d1", "老域"));
            when(clusterMapper.selectCount(any())).thenReturn(2L);
            assertThatThrownBy(() -> service.deleteDomain("d1"))
                    .isInstanceOfSatisfying(BusinessException.class, e ->
                            assertThat(e.getResultCode()).isEqualTo(ResultCode.TOPOLOGY_DOMAIN_NOT_EMPTY));
            verify(domainMapper, never()).deleteById("d1");
        }

        @Test
        void deleteDomain_succeeds_whenEmpty() {
            when(domainMapper.selectById("d1")).thenReturn(domain("d1", "空域"));
            when(clusterMapper.selectCount(any())).thenReturn(0L);
            when(serviceMapper.selectCount(any())).thenReturn(0L);
            service.deleteDomain("d1");
            verify(domainMapper).deleteById("d1");
        }

        @Test
        void overview_byDomain_slicesRowsAndColumns_andCountsOutOfDomain() {
            // 老域 d1: 集群 c1; 服务集 s1 归 d1
            when(domainMapper.selectById("d1")).thenReturn(domain("d1", "老域"));
            when(domainMapper.selectList(any())).thenReturn(List.of(domain("d1", "老域")));
            TopoCluster c1 = cluster("c1", "集群A");
            c1.setDomainId("d1");
            TopoCluster c2 = cluster("c2", "集群B");
            c2.setDomainId("d2");
            when(clusterMapper.selectList(any())).thenReturn(List.of(c1)); // 切片后只有 c1
            TopoService s1 = topoService("s1", "order-service");
            s1.setDomainId("d1");
            when(serviceMapper.selectList(any())).thenReturn(List.of(s1));
            // cell: s1×c1 (域内 2) + s1×c2 (域外 3)
            when(instanceMapper.countGroupByServiceClusterState()).thenReturn(List.of(
                    new TopoInstanceMapper.CellStateCount("s1", "c1", ProcessBusinessState.ACTIVE, 2L),
                    new TopoInstanceMapper.CellStateCount("s1", "c2", ProcessBusinessState.ACTIVE, 3L)));

            var vo = service.overview("d1");
            assertThat(vo.clusters()).extracting("id").containsExactly("c1");
            assertThat(vo.cells()).hasSize(1);
            assertThat(vo.cells().get(0).clusterId()).isEqualTo("c1");
            assertThat(vo.outOfDomainCount()).isEqualTo(3L);
            assertThat(vo.domains()).extracting("name").containsExactly("老域");
        }

        @Test
        void overview_byDomain_countsReverseOutOfDomain_andIgnoresBothOut() {
            // d1 视图: 集群 c1∈d1, 服务集 s1∈d1; s2∈d2 / c2∈d2 都在域外
            when(domainMapper.selectById("d1")).thenReturn(domain("d1", "老域"));
            when(domainMapper.selectList(any())).thenReturn(List.of(domain("d1", "老域")));
            TopoCluster c1 = cluster("c1", "集群A");
            c1.setDomainId("d1");
            when(clusterMapper.selectList(any())).thenReturn(List.of(c1)); // 切片后只有 c1
            TopoService s1 = topoService("s1", "order-service");
            s1.setDomainId("d1");
            when(serviceMapper.selectList(any())).thenReturn(List.of(s1));
            // 四类格子: s1×c1 域内 + s2×c1 反向跨域(域外服务集×本域集群) + s1×c2 正向跨域 + s2×c2 双侧域外
            when(instanceMapper.countGroupByServiceClusterState()).thenReturn(List.of(
                    new TopoInstanceMapper.CellStateCount("s1", "c1", ProcessBusinessState.ACTIVE, 2L),
                    new TopoInstanceMapper.CellStateCount("s2", "c1", ProcessBusinessState.ACTIVE, 4L),
                    new TopoInstanceMapper.CellStateCount("s1", "c2", ProcessBusinessState.ACTIVE, 3L),
                    new TopoInstanceMapper.CellStateCount("s2", "c2", ProcessBusinessState.ACTIVE, 5L)));

            var vo = service.overview("d1");
            // 恰一侧在域内 = 跨域部署, 双向计数 (4+3); 双侧域外与本域无关, 不计不显
            assertThat(vo.outOfDomainCount()).isEqualTo(7L);
            assertThat(vo.cells()).hasSize(1);
            assertThat(vo.cells().get(0).serviceId()).isEqualTo("s1");
            assertThat(vo.cells().get(0).clusterId()).isEqualTo("c1");
        }

        @Test
        void overview_invalidDomain_fallsBackToAll() {
            when(domainMapper.selectById("bad")).thenReturn(null);
            when(domainMapper.selectList(any())).thenReturn(List.of());
            when(clusterMapper.selectList(any())).thenReturn(List.of(cluster("c1", "集群A")));
            when(serviceMapper.selectList(any())).thenReturn(List.of());

            var vo = service.overview("bad");
            assertThat(vo.clusters()).hasSize(1); // 非法 id 回退全部域
            assertThat(vo.outOfDomainCount()).isZero();
        }
    }
}

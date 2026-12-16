package io.github.alablan.stoneplus.topology.dto;

import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.topology.entity.TopoClusterEnv;
import io.github.alablan.stoneplus.topology.entity.TopoServiceCategory;

import java.util.List;
import java.util.Map;

/**
 * 拓扑总览 (矩阵 + 覆盖率, 纯读聚合, WorkbenchServiceImpl 同款 "一次请求多次轻聚合").
 * <p>
 * clusters / services 返回当前域切片的全量 (含零实例) — 矩阵空洞即覆盖缺口, 前端不自行补维度;
 * domainId 省略 = 全部域 (存量行为), 具体 id / "unassigned" = 单域双向切片 (SPEC_SERVICE_DOMAIN §5).
 * domains 恒为全量真实域 (供选择器), 不受切片影响; outOfDomainCount = 跨域部署实例总数 (双向:
 * 本域服务集×域外集群 + 域外服务集×本域集群; 双侧都在域外的格子与本域无关不计入).
 * stateCounts 键为业务态 code 字符串 (对齐 /process/state-counts 前端口径):
 * serviceRows 全 6 态零填充, cells 只含非零态.
 */
public record TopoOverviewVO(long boundCount, long unboundCount,
        List<DomainCol> domains, List<ClusterCol> clusters, List<ServiceRow> services, List<Cell> cells,
        long outOfDomainCount) {

    public TopoOverviewVO {
        domains = domains == null ? List.of() : List.copyOf(domains);
        clusters = clusters == null ? List.of() : List.copyOf(clusters);
        services = services == null ? List.of() : List.copyOf(services);
        cells = cells == null ? List.of() : List.copyOf(cells);
    }

    /** 业务域选择器项 (全量真实域; "未归属"不建实体, 由前端合成). */
    public record DomainCol(String id, String name) {
    }

    /** 矩阵列 (集群), 受 domainId 切片; domainId/domainName = 归属域 (未归属时两者皆 null). */
    public record ClusterCol(String id, String name, TopoClusterEnv env, String domainId, String domainName) {
    }

    /** 矩阵行 (服务集), 受 domainId 切片; domainId/domainName = 归属域 (未归属时两者皆 null); total = 实例数, unclusteredCount = 其中未指定集群的实例数; stateCounts 含全部 6 态键 (零填充). */
    public record ServiceRow(String id, String name, TopoServiceCategory category,
            String domainId, String domainName, long total,
            long unclusteredCount, Map<String, Long> stateCounts) {
    }

    /** 矩阵格子 = 发布单元 (服务 × 集群); stateCounts 只含非零态. */
    public record Cell(String serviceId, String clusterId, long total,
            Map<String, Long> stateCounts) {
    }
}

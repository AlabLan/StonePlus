package io.github.alablan.stoneplus.topology.controller;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.topology.dto.TopoBatchClusterRequest;
import io.github.alablan.stoneplus.topology.dto.TopoBindRequest;
import io.github.alablan.stoneplus.topology.dto.TopoBindSubmitVO;
import io.github.alablan.stoneplus.topology.dto.TopoInstanceUpdateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoInstanceVO;
import io.github.alablan.stoneplus.topology.dto.TopoMembershipAddRequest;
import io.github.alablan.stoneplus.topology.dto.TopoMembershipBatchVO;
import io.github.alablan.stoneplus.topology.dto.TopoUnbindRequest;
import io.github.alablan.stoneplus.topology.entity.TopoInstanceStatus;
import io.github.alablan.stoneplus.topology.service.ITopologyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 服务拓扑 - 实例归属绑定 (/topo/instances).
 * <p>
 * candidates / page 共用同一联表投影 (bound 三态过滤);
 * batch-clusters 服务批量加入页 clu 模式 (多实例 × 多集群增量加入).
 *
 * @author Yanglf
 */
@Tag(name = "服务拓扑 - 实例归属")
@RestController
@RequestMapping("/topo/instances")
@RequiredArgsConstructor
@RequiresPermission("topology:view")
public class TopoInstanceController {

    private final ITopologyService topologyService;

    @Operation(summary = "归组候选列表 (全部纳管, bound: 不传=全部 / true=仅已绑 / false=仅未绑)")
    @GetMapping("/candidates")
    public Result<PageResult<TopoInstanceVO>> candidates(PageQuery query,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean bound) {
        return Result.ok(topologyService.pageCandidates(query, keyword, bound));
    }

    @Operation(summary = "拓扑实例分页 (bound 三态: 不传=全部 / true=仅已绑 / false=仅未绑; unclustered=仅已绑且无集群; processIds 批量反查供通用服务清单列回填; labelIds 服务标签筛选 + labelMatch=ALL|ANY (keyword 覆盖 进程名/IP/账号/部署路径); uptimeOrder=asc|desc 按「已运行」排序, 口径同清单 orderBy=uptime)")
    @GetMapping("/page")
    public Result<PageResult<TopoInstanceVO>> page(PageQuery query,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String serviceId,
            @RequestParam(required = false) String clusterId,
            @RequestParam(required = false) TopoInstanceStatus status,
            @RequestParam(required = false) List<String> processIds,
            @RequestParam(required = false) Boolean bound,
            @RequestParam(required = false) Boolean unclustered,
            @RequestParam(required = false) String uptimeOrder,
            @RequestParam(required = false) List<String> labelIds,
            @RequestParam(required = false) String labelMatch) {
        // bound 三态透传: null=全部 (批量加入页「全部」视图, 不可加入行前端锁定) /
        // true=仅已绑 (通用服务清单反查必须显式传, 否则未绑行会混入回填) / false=仅未绑;
        // labelMatch 走 String 由 Service 层 fail-closed 归一 (非法值 400, 不枚举直收)
        return Result.ok(topologyService.pageInstances(query, keyword, serviceId, clusterId, status, processIds,
                bound, unclustered, uptimeOrder, labelIds, labelMatch));
    }

    @Operation(summary = "批量绑定 (纳管 → 服务 × 集群[]; 行级 skipped, 全部被跳过时 400)")
    @PostMapping("/bind")
    @RequiresPermission("topology:operate")
    public Result<TopoBindSubmitVO> bind(@RequestBody @Valid TopoBindRequest req) {
        return Result.ok(topologyService.bind(req));
    }

    @Operation(summary = "批量解绑 (删实例绑定 + 级联清集群成员关系)")
    @PostMapping("/unbind")
    @RequiresPermission("topology:operate")
    public Result<Void> unbind(@RequestBody @Valid TopoUnbindRequest req) {
        topologyService.unbind(req);
        return Result.ok();
    }

    @Operation(summary = "更新实例绑定 (serviceId 值不同 = 改绑; status / remark 可选)")
    @PutMapping("/{id}")
    @RequiresPermission("topology:operate")
    public Result<Void> update(@PathVariable String id, @RequestBody @Valid TopoInstanceUpdateRequest req) {
        topologyService.updateInstance(id, req);
        return Result.ok();
    }

    @Operation(summary = "补挂集群 (共享中间件; 幂等, 已存在的成员关系静默跳过)")
    @PostMapping("/{id}/clusters")
    @RequiresPermission("topology:operate")
    public Result<Void> addMemberships(@PathVariable String id,
            @RequestBody @Valid TopoMembershipAddRequest req) {
        topologyService.addMemberships(id, req.clusterIds());
        return Result.ok();
    }

    @Operation(summary = "批量加入集群 (多实例 × 多集群增量加入; 行级 skipped, 全部被跳过时 400)")
    @PostMapping("/batch-clusters")
    @RequiresPermission("topology:operate")
    public Result<TopoMembershipBatchVO> batchClusters(@RequestBody @Valid TopoBatchClusterRequest req) {
        return Result.ok(topologyService.batchAddMemberships(req));
    }

    @Operation(summary = "移除集群成员 (配对不存在时 30_159)")
    @DeleteMapping("/{id}/clusters/{clusterId}")
    @RequiresPermission("topology:operate")
    public Result<Void> removeMembership(@PathVariable String id, @PathVariable String clusterId) {
        topologyService.removeMembership(id, clusterId);
        return Result.ok();
    }
}

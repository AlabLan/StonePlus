package io.github.alablan.stoneplus.topology.controller;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.topology.dto.TopoClusterCreateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoClusterUpdateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoClusterVO;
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

/**
 * 服务拓扑 - 集群管理 (/topo/clusters).
 *
 * @author Yanglf
 */
@Tag(name = "服务拓扑 - 集群")
@RestController
@RequestMapping("/topo/clusters")
@RequiredArgsConstructor
@RequiresPermission("topology:view")
public class TopoClusterController {

    private final ITopologyService topologyService;

    @Operation(summary = "分页查询集群 (keyword 模糊匹配 name / description)")
    @GetMapping("/page")
    public Result<PageResult<TopoClusterVO>> page(PageQuery query,
            @RequestParam(required = false) String keyword) {
        return Result.ok(topologyService.pageClusters(query, keyword));
    }

    @Operation(summary = "创建集群")
    @PostMapping
    @RequiresPermission("topology:operate")
    public Result<TopoClusterVO> create(@RequestBody @Valid TopoClusterCreateRequest req) {
        return Result.ok(topologyService.createCluster(req));
    }

    @Operation(summary = "更新集群 (改名查重排除自身)")
    @PutMapping("/{id}")
    @RequiresPermission("topology:operate")
    public Result<TopoClusterVO> update(@PathVariable String id,
            @RequestBody @Valid TopoClusterUpdateRequest req) {
        return Result.ok(topologyService.updateCluster(id, req));
    }

    @Operation(summary = "删除集群 (仍有实例成员时拒绝, 先移出再删)")
    @DeleteMapping("/{id}")
    @RequiresPermission("topology:operate")
    public Result<Void> delete(@PathVariable String id) {
        topologyService.deleteCluster(id);
        return Result.ok();
    }
}

package io.github.alablan.stoneplus.topology.controller;

import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.topology.dto.TopoDomainAssignRequest;
import io.github.alablan.stoneplus.topology.dto.TopoDomainCreateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoDomainUpdateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoDomainVO;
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
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 服务拓扑 - 业务域管理 (/topo/domains).
 *
 * @author Yanglf
 */
@Tag(name = "服务拓扑 - 业务域")
@RestController
@RequestMapping("/topo/domains")
@RequiredArgsConstructor
@RequiresPermission("topology:view")
public class TopoDomainController {

    private final ITopologyService topologyService;

    @Operation(summary = "业务域列表 (全量真实域; 未归属是虚拟桶不在此列)")
    @GetMapping
    public Result<List<TopoDomainVO>> list() {
        return Result.ok(topologyService.listDomains());
    }

    @Operation(summary = "创建业务域")
    @PostMapping
    @RequiresPermission("topology:operate")
    public Result<TopoDomainVO> create(@RequestBody @Valid TopoDomainCreateRequest req) {
        return Result.ok(topologyService.createDomain(req));
    }

    @Operation(summary = "更新业务域 (改名查重排除自身)")
    @PutMapping("/{id}")
    @RequiresPermission("topology:operate")
    public Result<TopoDomainVO> update(@PathVariable String id,
            @RequestBody @Valid TopoDomainUpdateRequest req) {
        return Result.ok(topologyService.updateDomain(id, req));
    }

    @Operation(summary = "删除业务域 (仍有集群/服务集时拒绝, 先改归属再删)")
    @DeleteMapping("/{id}")
    @RequiresPermission("topology:operate")
    public Result<Void> delete(@PathVariable String id) {
        topologyService.deleteDomain(id);
        return Result.ok();
    }

    @Operation(summary = "批量改集群归属 (domainId null = 改为未归属)")
    @PutMapping("/clusters/assign")
    @RequiresPermission("topology:operate")
    public Result<Void> assignClusters(@RequestBody @Valid TopoDomainAssignRequest req) {
        topologyService.assignClusters(req);
        return Result.ok();
    }

    @Operation(summary = "批量改服务集归属 (domainId null = 改为未归属)")
    @PutMapping("/services/assign")
    @RequiresPermission("topology:operate")
    public Result<Void> assignServices(@RequestBody @Valid TopoDomainAssignRequest req) {
        topologyService.assignServices(req);
        return Result.ok();
    }
}

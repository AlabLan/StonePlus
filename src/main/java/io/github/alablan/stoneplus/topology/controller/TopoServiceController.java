package io.github.alablan.stoneplus.topology.controller;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.topology.dto.TopoServiceCreateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoServiceUpdateRequest;
import io.github.alablan.stoneplus.topology.dto.TopoServiceVO;
import io.github.alablan.stoneplus.topology.entity.TopoServiceCategory;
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
 * 服务拓扑 - 逻辑服务管理 (/topo/services).
 *
 * @author Yanglf
 */
@Tag(name = "服务拓扑 - 逻辑服务")
@RestController
@RequestMapping("/topo/services")
@RequiredArgsConstructor
@RequiresPermission("topology:view")
public class TopoServiceController {

    private final ITopologyService topologyService;

    @Operation(summary = "分页查询逻辑服务 (keyword 模糊匹配 name / description, category 可选过滤)")
    @GetMapping("/page")
    public Result<PageResult<TopoServiceVO>> page(PageQuery query,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) TopoServiceCategory category) {
        return Result.ok(topologyService.pageServices(query, keyword, category));
    }

    @Operation(summary = "创建逻辑服务")
    @PostMapping
    @RequiresPermission("topology:operate")
    public Result<TopoServiceVO> create(@RequestBody @Valid TopoServiceCreateRequest req) {
        return Result.ok(topologyService.createService(req));
    }

    @Operation(summary = "更新逻辑服务 (改名查重排除自身)")
    @PutMapping("/{id}")
    @RequiresPermission("topology:operate")
    public Result<TopoServiceVO> update(@PathVariable String id,
            @RequestBody @Valid TopoServiceUpdateRequest req) {
        return Result.ok(topologyService.updateService(id, req));
    }

    @Operation(summary = "删除逻辑服务 (仍有实例绑定时拒绝, 先解绑再删)")
    @DeleteMapping("/{id}")
    @RequiresPermission("topology:operate")
    public Result<Void> delete(@PathVariable String id) {
        topologyService.deleteService(id);
        return Result.ok();
    }
}

package io.github.alablan.stoneplus.topology.controller;

import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.topology.dto.TopoOverviewVO;
import io.github.alablan.stoneplus.topology.service.ITopologyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 服务拓扑 - 总览 (/topo/overview): 服务 × 集群矩阵 + 覆盖率 + 状态分布,
 * 纯读聚合 (WorkbenchOverviewVO 同款形态), 矩阵格子 = 未来发版的发布单元.
 *
 * @author Yanglf
 */
@Tag(name = "服务拓扑 - 总览")
@RestController
@RequestMapping("/topo")
@RequiredArgsConstructor
@RequiresPermission("topology:view")
public class TopoOverviewController {

    private final ITopologyService topologyService;

    @Operation(summary = "拓扑总览 (集群×服务矩阵 + 覆盖率 + 每格业务态分布; domainId 省略=全部域, 具体域id=双向切片, unassigned=未归属)")
    @GetMapping("/overview")
    public Result<TopoOverviewVO> overview(
            @org.springframework.web.bind.annotation.RequestParam(required = false) String domainId) {
        return Result.ok(topologyService.overview(domainId));
    }
}

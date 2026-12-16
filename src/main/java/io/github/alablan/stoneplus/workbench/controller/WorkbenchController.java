package io.github.alablan.stoneplus.workbench.controller;

import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.workbench.dto.WorkbenchOverviewVO;
import io.github.alablan.stoneplus.workbench.service.IWorkbenchService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 工作台聚合统计 Controller.
 * <p>
 * 单一入口返回首页四块面板 (主机 / SSH账号 / 服务 / 任务) 全部总体统计,
 * 前端一次拉取整页渲染.
 *
 * @author Yanglf
 */
@Tag(name = "工作台")
@RestController
@RequestMapping("/workbench")
@RequiredArgsConstructor
@RequiresPermission("workbench:view")
public class WorkbenchController {

    private final IWorkbenchService workbenchService;

    @Operation(summary = "工作台聚合统计 (主机/SSH账号/服务/任务 四域总体)")
    @GetMapping("/overview")
    public Result<WorkbenchOverviewVO> overview() {
        return Result.ok(workbenchService.getOverview());
    }
}

package io.github.alablan.stoneplus.task.controller;

import io.github.alablan.stoneplus.auth.OperatorUtils;
import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.task.dto.TaskDetailVO;
import io.github.alablan.stoneplus.task.dto.TaskVO;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import io.github.alablan.stoneplus.task.service.TaskService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 通用任务 Controller — 仅管理 task 表生命周期.
 * <p>
 * 职责边界:
 * <ul>
 *     <li>任务列表 / 详情 / 取消 / 重试 (task 表 CRUD)</li>
 *     <li>子项 (item) 查询已下沉到各业务 Controller:
 *         {@code AccountOperationController} (check-items) /
 *         {@code HostOperationController} (collect-items)</li>
 * </ul>
 * 任务提交由各业务 Controller 自行调用 {@code TaskService.submitManual/submitEvent},
 * 不暴露通用 HTTP 提交入口.
 *
 * @author Yanglf
 */
@Tag(name = "通用任务")
@RestController
@RequestMapping("/tasks")
@RequiredArgsConstructor
@RequiresPermission("task:view")
public class TaskController {

    private final TaskService taskService;

    @Operation(summary = "任务详情")
    @GetMapping("/{id}")
    public Result<TaskDetailVO> get(@PathVariable String id) {
        return Result.ok(taskService.getDetail(id));
    }

    @Operation(summary = "取消任务 (PENDING/RUNNING 状态)")
    @PostMapping("/{id}/cancel")
    @RequiresPermission("task:operate")
    public Result<Void> cancel(@PathVariable String id) {
        taskService.cancel(id);
        return Result.ok();
    }

    @Operation(summary = "重试 FAILED 任务 (新建一条, retry_count+1, operator=当前登录用户)")
    @PostMapping("/{id}/retry")
    @RequiresPermission("task:operate")
    public Result<TaskVO> retry(@PathVariable String id) {
        return Result.ok(TaskVO.from(taskService.retry(id, OperatorUtils.currentUsername())));
    }

    @Operation(summary = "任务列表 (按 opName / status 过滤)")
    @GetMapping
    public Result<PageResult<TaskVO>> list(
            @RequestParam(required = false) String opName,
            @RequestParam(required = false) TaskStatus status,
            PageQuery query) {
        return Result.ok(taskService.list(query, opName, status).map(TaskVO::from));
    }
}
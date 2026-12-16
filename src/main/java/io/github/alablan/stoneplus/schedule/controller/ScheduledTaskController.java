package io.github.alablan.stoneplus.schedule.controller;

import io.github.alablan.stoneplus.auth.OperatorUtils;
import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.constants.DemoConstants;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.schedule.dto.ScheduledTaskCreateRequest;
import io.github.alablan.stoneplus.schedule.dto.ScheduledTaskUpdateRequest;
import io.github.alablan.stoneplus.schedule.dto.ScheduledTaskVO;
import io.github.alablan.stoneplus.schedule.service.ScheduledTaskService;
import io.github.alablan.stoneplus.task.dto.TaskVO;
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
 * 定时调度 Controller (用户自定义 cron 定时执行已有 SSH ops).
 * <p>
 * 类级 {@code @RequiresPermission} 与现有 ops Controller 一致 (种子矩阵下 GUEST 被拒);
 * 触发执行永远走现有 task 链路 (trigger_type=SCHEDULED), 这里只管调度配置本身.
 *
 * @author Yanglf
 */
@Tag(name = "定时调度")
@RestController
@RequestMapping("/scheduled-tasks")
@RequiredArgsConstructor
@RequiresPermission("schedule:view")
public class ScheduledTaskController {

    private final ScheduledTaskService scheduleService;

    @Operation(summary = "创建定时调度 (立即注册 Quartz, enabled=true)")
    @PostMapping
    @RequiresPermission("schedule:operate")
    public Result<ScheduledTaskVO> create(@RequestBody @Valid ScheduledTaskCreateRequest req) {
        return Result.ok(scheduleService.create(req, currentUsername()));
    }

    @Operation(summary = "分页查询定时调度 (name / opName / enabled 过滤, 含 next/last fire)")
    @GetMapping
    public Result<PageResult<ScheduledTaskVO>> page(PageQuery query,
                                                    @RequestParam(required = false) String name,
                                                    @RequestParam(required = false) String opName,
                                                    @RequestParam(required = false) Boolean enabled) {
        return Result.ok(scheduleService.list(query, name, opName, enabled));
    }

    @Operation(summary = "定时调度详情 (含 Quartz 实时 next/last fire)")
    @GetMapping("/{id}")
    public Result<ScheduledTaskVO> detail(@PathVariable String id) {
        return Result.ok(scheduleService.detail(id));
    }

    @Operation(summary = "更新定时调度 (cron/timezone 变更自动 reschedule)")
    @PutMapping("/{id}")
    @RequiresPermission("schedule:operate")
    public Result<ScheduledTaskVO> update(@PathVariable String id,
                                          @RequestBody @Valid ScheduledTaskUpdateRequest req) {
        return Result.ok(scheduleService.update(id, req));
    }

    @Operation(summary = "删除定时调度 (Quartz job 一并移除; 历史 task 保留)")
    @DeleteMapping("/{id}")
    @RequiresPermission("schedule:operate")
    public Result<Void> delete(@PathVariable String id) {
        scheduleService.delete(id);
        return Result.ok();
    }

    @Operation(summary = "启用定时调度 (注册 Quartz)")
    @PostMapping("/{id}/enable")
    @RequiresPermission("schedule:operate")
    public Result<ScheduledTaskVO> enable(@PathVariable String id) {
        return Result.ok(scheduleService.enable(id));
    }

    @Operation(summary = "停用定时调度 (移除 Quartz job, 残留绝不触发)")
    @PostMapping("/{id}/disable")
    @RequiresPermission("schedule:operate")
    public Result<ScheduledTaskVO> disable(@PathVariable String id) {
        return Result.ok(scheduleService.disable(id));
    }

    @Operation(summary = "立即触发一次 (测试 / 手工验证; 触发语义由 ScheduleTriggerService 守卫)")
    @PostMapping("/{id}/trigger")
    @RequiresPermission("schedule:operate")
    public Result<Void> triggerNow(@PathVariable String id) {
        scheduleService.triggerNow(id);
        return Result.ok();
    }

    @Operation(summary = "执行历史 (task 表按 scheduled_task_id 反查, 含空集 SKIPPED 行)")
    @GetMapping("/{id}/tasks")
    public Result<PageResult<TaskVO>> tasks(@PathVariable String id, PageQuery query) {
        return Result.ok(scheduleService.listTasks(id, query));
    }

    @Operation(summary = "可选操作列表 (registry.names())")
    @GetMapping("/operations")
    public Result<List<String>> operations() {
        return Result.ok(scheduleService.operationNames());
    }

    /**
     * 当前登录用户 (SecurityContext), 无上下文兜底 system — 统一走 {@link OperatorUtils}.
     * <p>
     * 写入独立 {@code creator} 列 (调度创建者, 决策 #16 保留冗余: create_by 审计列
     * 与 creator 业务列现在都是真实用户名, 前者防改, 后者直接可读).
     */
    private static String currentUsername() {
        return OperatorUtils.currentUsername();
    }
}

package io.github.alablan.stoneplus.restart.controller;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.restart.dto.RestartItemDetailVO;
import io.github.alablan.stoneplus.restart.dto.RestartItemVO;
import io.github.alablan.stoneplus.restart.dto.RestartTaskCreateRequest;
import io.github.alablan.stoneplus.restart.dto.RestartTaskDetailVO;
import io.github.alablan.stoneplus.restart.dto.RestartTaskVO;
import io.github.alablan.stoneplus.restart.service.RestartTaskService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 服务重启 (/restart/*, SPEC_RESTART §5 全清单) — 发版重启段的独立入口.
 * <p>
 * 类级 {@code restart:view} (GUEST 无业务权限点 = 等价拒), 写方法方法级收紧
 * {@code restart:operate} (ReleaseController 同款).
 *
 * @author Yanglf
 */
@Tag(name = "服务重启")
@RestController
@RequestMapping("/restart")
@RequiredArgsConstructor
@RequiresPermission("restart:view")
public class RestartController {

    private final RestartTaskService taskService;

    // ============== 重启单生命周期 ==============

    @Operation(summary = "创建即冻结 (范围 30_182/183 / 在途互斥 30_181 双向查发布单; DRAFT)")
    @PostMapping("/tasks")
    @RequiresPermission("restart:operate")
    public Result<RestartTaskVO> create(@RequestBody @Valid RestartTaskCreateRequest request) {
        return Result.ok(taskService.create(request));
    }

    @Operation(summary = "重启单分页 (serviceId/status 过滤; keyword 模糊匹配重启单名)")
    @GetMapping("/tasks/page")
    public Result<PageResult<RestartTaskVO>> taskPage(PageQuery query,
            @RequestParam(value = "serviceId", required = false) String serviceId,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "keyword", required = false) String keyword) {
        return Result.ok(taskService.page(query, serviceId, status, keyword));
    }

    @Operation(summary = "重启单详情 (task + 批次列表)")
    @GetMapping("/tasks/{id}")
    public Result<RestartTaskDetailVO> taskDetail(@PathVariable String id) {
        return Result.ok(taskService.detail(id));
    }

    @Operation(summary = "实例行分页 (batchId/status 过滤, 行号升序)")
    @GetMapping("/tasks/{id}/items")
    public Result<PageResult<RestartItemVO>> items(@PathVariable String id, PageQuery query,
            @RequestParam(value = "batchId", required = false) String batchId,
            @RequestParam(value = "status", required = false) String status) {
        return Result.ok(taskService.items(id, batchId, status, query));
    }

    @Operation(summary = "行详情全量 (commandLog)")
    @GetMapping("/tasks/{id}/items/{itemId}")
    public Result<RestartItemDetailVO> itemDetail(@PathVariable String id, @PathVariable String itemId) {
        return Result.ok(taskService.itemDetail(id, itemId));
    }

    @Operation(summary = "开始重启 (CAS DRAFT→RUNNING; I3-R 启动时点互斥;"
            + " 先停止现有进程红线由前端确认框承担)")
    @PostMapping("/tasks/{id}/start")
    @RequiresPermission("restart:operate")
    public Result<Void> start(@PathVariable String id) {
        taskService.start(id);
        return Result.ok();
    }

    @Operation(summary = "取消 (三层; 仅 RUNNING 可取消)")
    @PostMapping("/tasks/{id}/cancel")
    @RequiresPermission("restart:operate")
    public Result<Void> cancel(@PathVariable String id) {
        taskService.cancel(id);
        return Result.ok();
    }

    @Operation(summary = "删除重启单 (仅 DRAFT/终态; 行/批/单事务内手工级联真删)")
    @DeleteMapping("/tasks/{id}")
    @RequiresPermission("restart:operate")
    public Result<Void> deleteTask(@PathVariable String id) {
        taskService.delete(id);
        return Result.ok();
    }
}

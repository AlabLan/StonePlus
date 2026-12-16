package io.github.alablan.stoneplus.host.controller;

import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.dto.operation.HostCollectFilterRequest;
import io.github.alablan.stoneplus.host.service.IHostOperationService;
import io.github.alablan.stoneplus.support.ItemTableConstants;
import io.github.alablan.stoneplus.task.dto.TaskVO;
import io.github.alablan.stoneplus.task.entity.HostCollectItem;
import io.github.alablan.stoneplus.task.enums.TaskTriggerReason;
import io.github.alablan.stoneplus.task.mapper.HostCollectItemMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 主机运维操作 Controller.
 * <p>
 * <b>URL 三段式</b>: {@code /{id}/collect-info} 单, {@code /collect-info/batch} 批, {@code /collect-info/all} 全.
 * <p>
 * 全部走 {@link IHostOperationService#submitCollect} 单一异步入口. 批量/全量 body 用 {@link HostCollectFilterRequest}
 * 容纳 hostIds + 可选 hostStatusFilter.
 *
 * @author Yanglf
 */
@Tag(name = "主机运维")
@RestController
@RequestMapping("/host")
@RequiredArgsConstructor
@RequiresPermission("host:view")
public class HostOperationController {

    private final IHostOperationService operationService;
    private final HostCollectItemMapper hostCollectItemMapper;

    /**
     * 单台采集资产信息 (可指定账号, query param ?accountId=X).
     */
    @Operation(summary = "单台采集资产信息 (异步, 返回 taskId)")
    @PostMapping("/{id}/collect-info")
    @RequiresPermission("host:collect")
    public Result<TaskVO> collectSingle(@PathVariable String id,
                                        @RequestParam(required = false) String accountId) {
        return Result.ok(operationService.submitCollect(
                List.of(id), null, accountId, null, TaskTriggerReason.MANUAL_COLLECT_HOST_INFO));
    }

    /**
     * 批量采集 (用户手动选择的主机 id 列表, body 必填).
     */
    @Operation(summary = "批量采集 (异步, body: {hostIds?, labelIds?, hostStatusFilter?})")
    @PostMapping("/collect-info/batch")
    @RequiresPermission("host:collect")
    public Result<TaskVO> collectBatch(@RequestBody @Valid HostCollectFilterRequest req) {
        return Result.ok(operationService.submitCollect(
                req.hostIds(), req.labelIds(), null, req.hostStatusFilter(), TaskTriggerReason.MANUAL_COLLECT_HOST_INFO));
    }

    /**
     * 全量采集 (body 可选, 用于指定 hostStatusFilter).
     */
    @Operation(summary = "全量采集 (异步, body: {hostStatusFilter?})")
    @PostMapping("/collect-info/all")
    @RequiresPermission("host:collect")
    public Result<TaskVO> collectAll(@RequestBody(required = false) HostCollectFilterRequest req) {
        var filter = req != null ? req.hostStatusFilter() : null;
        return Result.ok(operationService.submitCollect(
                null, null, null, filter, TaskTriggerReason.MANUAL_COLLECT_HOST_INFO));
    }

    // ============== collect-items 子项查询 ==============

    @Operation(summary = "主机采集子项列表 (按 taskId 分页, 不含 commandLog; 支持 success/ip/category 过滤)")
    @GetMapping("/collect-items")
    public Result<PageResult<HostCollectItem>> listCollectItemsByTask(
            @RequestParam String taskId,
            @RequestParam(required = false) Boolean success,
            @RequestParam(required = false) String ip,
            @RequestParam(required = false) String category,
            PageQuery query) {
        LambdaQueryWrapper<HostCollectItem> wrapper = new LambdaQueryWrapper<HostCollectItem>()
                .select(HostCollectItem.class, f -> !f.getColumn().equals(ItemTableConstants.COMMAND_LOG))
                .eq(HostCollectItem::getTaskId, taskId)
                .eq(success != null, HostCollectItem::getSuccess, success)
                .like(ip != null && !ip.isBlank(), HostCollectItem::getIp, ip)
                .eq(category != null && !category.isBlank(), HostCollectItem::getCategory, category)
                .orderByDesc(HostCollectItem::getCreateTime);
        Page<HostCollectItem> page = hostCollectItemMapper.selectPage(query.toMybatisPage(), wrapper);
        return Result.ok(PageResult.of(page));
    }

    @Operation(summary = "主机采集子项列表 (按 hostId 分页, 不含 commandLog)")
    @GetMapping("/{id}/collect-items")
    public Result<PageResult<HostCollectItem>> listCollectItemsByHost(
            @PathVariable String id,
            PageQuery query) {
        Page<HostCollectItem> page = hostCollectItemMapper.selectPage(
                query.toMybatisPage(),
                new LambdaQueryWrapper<HostCollectItem>()
                        .select(HostCollectItem.class, f -> !f.getColumn().equals(ItemTableConstants.COMMAND_LOG))
                        .eq(HostCollectItem::getHostId, id)
                        .orderByDesc(HostCollectItem::getCreateTime));
        return Result.ok(PageResult.of(page));
    }

    @Operation(summary = "主机采集子项详情 (含 commandLog)")
    @GetMapping("/collect-items/{itemId}")
    public Result<HostCollectItem> getCollectItem(@PathVariable String itemId) {
        HostCollectItem item = hostCollectItemMapper.selectById(itemId);
        if (item == null) {
            throw new BusinessException(ResultCode.TASK_ITEM_NOT_FOUND,
                    "主机采集子项不存在: " + itemId);
        }
        return Result.ok(item);
    }
}

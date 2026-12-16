package io.github.alablan.stoneplus.host.controller;

import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.host.dto.host.HostLabelCreateRequest;
import io.github.alablan.stoneplus.host.dto.host.HostLabelUpdateRequest;
import io.github.alablan.stoneplus.host.dto.host.HostLabelVO;
import io.github.alablan.stoneplus.host.entity.HostLabel;
import io.github.alablan.stoneplus.host.service.IHostLabelService;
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
 * 主机标签 Controller.
 * <p>
 * 标签贴在 host 上, 这里只管标签本身的 CRUD;
 * host ↔ label 的关联由 {@code HostController} 在创建/更新 host 时通过 {@code labelIds} 维护.
 * <p>
 * DEMO 阶段: 无鉴权, 所有接口公开. 后续回归 RBAC 时加 {@code @SaCheckPermission}.
 *
 * @author Yanglf
 */
@Tag(name = "主机标签管理")
@RestController
@RequestMapping("/host-label")
@RequiredArgsConstructor
@RequiresPermission("host:view")
public class HostLabelController {

    private final IHostLabelService labelService;

    @Operation(summary = "创建标签")
    @PostMapping
    @RequiresPermission("host:edit")
    public Result<HostLabelVO> create(@RequestBody @Valid HostLabelCreateRequest req) {
        return Result.ok(toVO(labelService.create(toEntity(req))));
    }

    @Operation(summary = "更新标签")
    @PutMapping("/{id}")
    @RequiresPermission("host:edit")
    public Result<HostLabelVO> update(@PathVariable String id,
                                      @RequestBody @Valid HostLabelUpdateRequest req) {
        return Result.ok(toVO(labelService.update(id, toEntity(req))));
    }

    @Operation(summary = "删除标签 (级联清空 host_label_relation)")
    @DeleteMapping("/{id}")
    @RequiresPermission("host:edit")
    public Result<Void> delete(@PathVariable String id) {
        labelService.delete(id);
        return Result.ok();
    }

    @Operation(summary = "查询标签详情")
    @GetMapping("/{id}")
    public Result<HostLabelVO> get(@PathVariable String id) {
        return Result.ok(toVO(labelService.getById(id)));
    }

    @Operation(summary = "查询标签引用计数 (被多少台 host 引用, 供删除前提示)")
    @GetMapping("/{id}/usage")
    public Result<Long> usage(@PathVariable String id) {
        return Result.ok(labelService.countUsage(id));
    }

    @Operation(summary = "分页查询标签 (keyword 模糊匹配 name / desc)")
    @GetMapping("/page")
    public Result<PageResult<HostLabelVO>> page(PageQuery query,
                                                 @RequestParam(required = false) String keyword) {
        PageResult<HostLabel> page = labelService.page(query, keyword);
        return Result.ok(page.map(HostLabelController::toVO));
    }

    // ============== DTO 转换 ==============

    private static HostLabel toEntity(HostLabelCreateRequest req) {
        HostLabel label = new HostLabel();
        label.setLabelName(req.labelName());
        label.setLabelDesc(req.labelDesc());
        label.setColor(req.color());
        return label;
    }

    private static HostLabel toEntity(HostLabelUpdateRequest req) {
        HostLabel label = new HostLabel();
        label.setLabelName(req.labelName());
        label.setLabelDesc(req.labelDesc());
        label.setColor(req.color());
        return label;
    }

    private static HostLabelVO toVO(HostLabel l) {
        return new HostLabelVO(
                l.getId(),
                l.getLabelName(),
                l.getLabelDesc(),
                l.getColor(),
                l.getCreateTime(),
                l.getUpdateTime()
        );
    }
}

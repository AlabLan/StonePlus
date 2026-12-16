package io.github.alablan.stoneplus.process.controller;

import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.process.dto.ProcessLabelCreateRequest;
import io.github.alablan.stoneplus.process.dto.ProcessLabelUpdateRequest;
import io.github.alablan.stoneplus.process.dto.ProcessLabelVO;
import io.github.alablan.stoneplus.process.entity.ProcessLabel;
import io.github.alablan.stoneplus.process.service.IProcessLabelService;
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
 * 服务标签 Controller.
 * <p>
 * 标签贴在服务纳管 (process_managed) 上, 这里只管标签本身的 CRUD;
 * process ↔ label 的关联由 {@code ProcessManagedController} 的
 * {@code PUT /process/{id}/labels} 接口维护 (1:n, 全量替换).
 * <p>
 * 镜像 {@code HostLabelController} 的独立体系: 主机标签 / 账号标签 / 服务标签互不影响.
 *
 * @author Yanglf
 */
@Tag(name = "服务标签管理")
@RestController
@RequestMapping("/process-label")
@RequiredArgsConstructor
@RequiresPermission("process:view")
public class ProcessLabelController {

    private final IProcessLabelService labelService;

    @Operation(summary = "创建标签")
    @PostMapping
    @RequiresPermission("process:operate")
    public Result<ProcessLabelVO> create(@RequestBody @Valid ProcessLabelCreateRequest req) {
        return Result.ok(toVO(labelService.create(toEntity(req))));
    }

    @Operation(summary = "更新标签")
    @PutMapping("/{id}")
    @RequiresPermission("process:operate")
    public Result<ProcessLabelVO> update(@PathVariable String id,
                                         @RequestBody @Valid ProcessLabelUpdateRequest req) {
        return Result.ok(toVO(labelService.update(id, toEntity(req))));
    }

    @Operation(summary = "删除标签 (级联清空 process_label_relation)")
    @DeleteMapping("/{id}")
    @RequiresPermission("process:operate")
    public Result<Void> delete(@PathVariable String id) {
        labelService.delete(id);
        return Result.ok();
    }

    @Operation(summary = "查询标签详情")
    @GetMapping("/{id}")
    public Result<ProcessLabelVO> get(@PathVariable String id) {
        return Result.ok(toVO(labelService.getById(id)));
    }

    @Operation(summary = "查询标签引用计数 (被多少个服务引用, 供删除前提示)")
    @GetMapping("/{id}/usage")
    public Result<Long> usage(@PathVariable String id) {
        return Result.ok(labelService.countUsage(id));
    }

    @Operation(summary = "分页查询标签 (keyword 模糊匹配 name / desc)")
    @GetMapping("/page")
    public Result<PageResult<ProcessLabelVO>> page(PageQuery query,
                                                   @RequestParam(required = false) String keyword) {
        PageResult<ProcessLabel> page = labelService.page(query, keyword);
        return Result.ok(page.map(ProcessLabelController::toVO));
    }

    // ============== DTO 转换 ==============

    private static ProcessLabel toEntity(ProcessLabelCreateRequest req) {
        ProcessLabel label = new ProcessLabel();
        label.setLabelName(req.labelName());
        label.setLabelDesc(req.labelDesc());
        label.setColor(req.color());
        return label;
    }

    private static ProcessLabel toEntity(ProcessLabelUpdateRequest req) {
        ProcessLabel label = new ProcessLabel();
        label.setLabelName(req.labelName());
        label.setLabelDesc(req.labelDesc());
        label.setColor(req.color());
        return label;
    }

    private static ProcessLabelVO toVO(ProcessLabel l) {
        return new ProcessLabelVO(
                l.getId(),
                l.getLabelName(),
                l.getLabelDesc(),
                l.getColor(),
                l.getCreateTime(),
                l.getUpdateTime()
        );
    }
}

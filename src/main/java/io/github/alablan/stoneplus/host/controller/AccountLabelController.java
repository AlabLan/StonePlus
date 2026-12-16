package io.github.alablan.stoneplus.host.controller;

import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.host.dto.accountlabel.AccountLabelCreateRequest;
import io.github.alablan.stoneplus.host.dto.accountlabel.AccountLabelUpdateRequest;
import io.github.alablan.stoneplus.host.dto.accountlabel.AccountLabelVO;
import io.github.alablan.stoneplus.host.entity.AccountLabel;
import io.github.alablan.stoneplus.host.service.IAccountLabelService;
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
 * 账号标签 Controller.
 * <p>
 * 标签贴在 SSH 账号上, 这里只管标签本身的 CRUD;
 * account ↔ label 的关联由 {@code AccountController} 在创建/更新账号时通过 {@code labelIds} 维护.
 * <p>
 * 镜像 {@link HostLabelController} 的独立体系: 主机标签与账号标签互不影响.
 *
 * @author Yanglf
 */
@Tag(name = "账号标签管理")
@RestController
@RequestMapping("/account-label")
@RequiredArgsConstructor
@RequiresPermission("account:edit")
public class AccountLabelController {

    private final IAccountLabelService labelService;

    @Operation(summary = "创建标签")
    @PostMapping
    public Result<AccountLabelVO> create(@RequestBody @Valid AccountLabelCreateRequest req) {
        return Result.ok(toVO(labelService.create(toEntity(req))));
    }

    @Operation(summary = "更新标签")
    @PutMapping("/{id}")
    public Result<AccountLabelVO> update(@PathVariable String id,
                                         @RequestBody @Valid AccountLabelUpdateRequest req) {
        return Result.ok(toVO(labelService.update(id, toEntity(req))));
    }

    @Operation(summary = "删除标签 (级联清空 account_label_relation)")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable String id) {
        labelService.delete(id);
        return Result.ok();
    }

    @Operation(summary = "查询标签详情")
    @GetMapping("/{id}")
    public Result<AccountLabelVO> get(@PathVariable String id) {
        return Result.ok(toVO(labelService.getById(id)));
    }

    @Operation(summary = "查询标签引用计数 (被多少个 account 引用, 供删除前提示)")
    @GetMapping("/{id}/usage")
    public Result<Long> usage(@PathVariable String id) {
        return Result.ok(labelService.countUsage(id));
    }

    @Operation(summary = "分页查询标签 (keyword 模糊匹配 name / desc)")
    @GetMapping("/page")
    public Result<PageResult<AccountLabelVO>> page(PageQuery query,
                                                   @RequestParam(required = false) String keyword) {
        PageResult<AccountLabel> page = labelService.page(query, keyword);
        return Result.ok(page.map(AccountLabelController::toVO));
    }

    // ============== DTO 转换 ==============

    private static AccountLabel toEntity(AccountLabelCreateRequest req) {
        AccountLabel label = new AccountLabel();
        label.setLabelName(req.labelName());
        label.setLabelDesc(req.labelDesc());
        label.setColor(req.color());
        return label;
    }

    private static AccountLabel toEntity(AccountLabelUpdateRequest req) {
        AccountLabel label = new AccountLabel();
        label.setLabelName(req.labelName());
        label.setLabelDesc(req.labelDesc());
        label.setColor(req.color());
        return label;
    }

    private static AccountLabelVO toVO(AccountLabel l) {
        return new AccountLabelVO(
                l.getId(),
                l.getLabelName(),
                l.getLabelDesc(),
                l.getColor(),
                l.getCreateTime(),
                l.getUpdateTime()
        );
    }
}

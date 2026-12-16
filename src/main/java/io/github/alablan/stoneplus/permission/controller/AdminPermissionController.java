package io.github.alablan.stoneplus.permission.controller;

import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.permission.catalog.PermissionCatalog;
import io.github.alablan.stoneplus.permission.catalog.PermissionPoint;
import io.github.alablan.stoneplus.permission.condition.ConditionCodecEngine;
import io.github.alablan.stoneplus.permission.dto.AssignUserRolesRequest;
import io.github.alablan.stoneplus.permission.dto.AttributeMetadataVO;
import io.github.alablan.stoneplus.permission.dto.CatalogTreeVO;
import io.github.alablan.stoneplus.permission.dto.EffectiveResponse;
import io.github.alablan.stoneplus.permission.dto.DraftDiffVO;
import io.github.alablan.stoneplus.permission.dto.DraftPolicyLine;
import io.github.alablan.stoneplus.permission.dto.DraftSaveRequest;
import io.github.alablan.stoneplus.permission.dto.DraftStateVO;
import io.github.alablan.stoneplus.permission.dto.PublishRequest;
import io.github.alablan.stoneplus.permission.dto.PublishResultVO;
import io.github.alablan.stoneplus.permission.dto.PolicyViewVO;
import io.github.alablan.stoneplus.permission.dto.RoleCreateRequest;
import io.github.alablan.stoneplus.permission.dto.SetRoleParentsRequest;
import io.github.alablan.stoneplus.permission.dto.RoleGrantsVO;
import io.github.alablan.stoneplus.permission.dto.RoleParentsVO;
import io.github.alablan.stoneplus.permission.dto.RoleUpdateRequest;
import io.github.alablan.stoneplus.permission.dto.RoleVO;
import io.github.alablan.stoneplus.permission.dto.SimulateRequest;
import io.github.alablan.stoneplus.permission.dto.SimulateResponse;
import io.github.alablan.stoneplus.permission.dto.SnapshotDetailVO;
import io.github.alablan.stoneplus.permission.dto.SnapshotUpsertRequest;
import io.github.alablan.stoneplus.permission.dto.SnapshotVO;
import io.github.alablan.stoneplus.permission.dto.UpdateRoleGrantsRequest;
import io.github.alablan.stoneplus.permission.dto.UserRolesVO;
import io.github.alablan.stoneplus.permission.service.IPolicyEffectiveService;
import io.github.alablan.stoneplus.permission.service.IPolicyService;
import io.github.alablan.stoneplus.permission.service.IPolicySimulationService;
import io.github.alablan.stoneplus.permission.service.IPolicyViewService;
import io.github.alablan.stoneplus.permission.service.IRoleService;
import io.github.alablan.stoneplus.permission.service.IUserRoleBindingService;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 角色与授权管理 Controller (SPEC_PERMISSION_SYSTEM §5, 全部 /admin/permission 前缀).
 * <p>
 * Phase 1 范围内接口: 目录树 / 角色 CRUD / 直改 grants / 用户-角色分配;
 * Phase 2: 草稿 diff/保存/丢弃 / 发布 / 快照(查询与回滚到草稿区) / 正向仿真.
 *
 * @author Yanglf
 */
@Tag(name = "角色与授权管理")
@RestController
@RequestMapping("/admin/permission")
@RequiredArgsConstructor
@RequiresPermission("admin:role:manage")
public class AdminPermissionController {

    private final IRoleService roleService;
    private final IPolicyService policyService;
    private final IUserRoleBindingService bindingService;
    private final IPolicySimulationService simulationService;
    private final IPolicyEffectiveService effectiveService;
    private final ConditionCodecEngine conditionCodec;
    private final IPolicyViewService policyViewService;

    @Operation(summary = "权限点分组树 (含每点当前生效的 PUBLISHED 授权概览)")
    @GetMapping("/catalog")
    public Result<List<CatalogTreeVO>> catalog() {
        Map<String, List<String>> grantMap = policyService.publishedGrantMapByObj();
        List<CatalogTreeVO> tree = new ArrayList<>();
        PermissionCatalog.findTree().forEach((group, points) -> {
            List<CatalogTreeVO.CatalogPointVO> pointVOs = points.stream()
                    .map(p -> toPointVO(p, grantMap))
                    .toList();
            tree.add(new CatalogTreeVO(group, pointVOs));
        });
        return Result.ok(List.copyOf(tree));
    }

    @Operation(summary = "角色列表")
    @GetMapping("/roles")
    public Result<List<RoleVO>> listRoles() {
        return Result.ok(roleService.listAll());
    }

    @Operation(summary = "角色详情")
    @GetMapping("/roles/{code}")
    public Result<RoleVO> getRole(@PathVariable String code) {
        return Result.ok(roleService.getByCode(code));
    }

    @Operation(summary = "创建角色")
    @PostMapping("/roles")
    public Result<RoleVO> createRole(@RequestBody @Valid RoleCreateRequest req) {
        return Result.ok(roleService.create(req));
    }

    @Operation(summary = "更新角色 (code 不可改; 支持禁用)")
    @PutMapping("/roles/{code}")
    public Result<RoleVO> updateRole(@PathVariable String code, @RequestBody @Valid RoleUpdateRequest req) {
        return Result.ok(roleService.update(code, req));
    }

    @Operation(summary = "删除角色 (builtin 拒删; 级联清理 p/g 并审计)")
    @DeleteMapping("/roles/{code}")
    public Result<Void> deleteRole(@PathVariable String code) {
        roleService.delete(code);
        return Result.ok();
    }

    @Operation(summary = "查看角色授权 (own=草稿口径 + inherited=父链 PUBLISHED 聚合, v3 拆分)")
    @GetMapping("/roles/{code}/grants")
    public Result<RoleGrantsVO> getRoleGrants(@PathVariable String code) {
        return Result.ok(policyService.getRoleGrants(code));
    }

    @Operation(summary = "写角色授权 (写草稿区; 发布后生效; ADMIN 拒写)")
    @PutMapping("/roles/{code}/grants")
    public Result<RoleGrantsVO> updateRoleGrants(@PathVariable String code,
                                                 @RequestBody @Valid UpdateRoleGrantsRequest req) {
        return Result.ok(policyService.updateRoleGrants(code, req.permCodes()));
    }

    @Operation(summary = "查看角色父继承集 (v3 块4)")
    @GetMapping("/roles/{code}/parents")
    public Result<RoleParentsVO> getRoleParents(@PathVariable String code) {
        return Result.ok(roleService.getParents(code));
    }

    @Operation(summary = "设置角色父继承集 (全量替换 + 环检测 + 审计; ADMIN 链锁定)")
    @PutMapping("/roles/{code}/parents")
    public Result<RoleParentsVO> setRoleParents(@PathVariable String code,
                                                @RequestBody @Valid SetRoleParentsRequest req) {
        return Result.ok(roleService.setParents(code, req.parentCodes()));
    }

    @Operation(summary = "草稿 vs 生效 diff (+ 草稿乐观锁 token)")
    @GetMapping("/draft/diff")
    public Result<DraftDiffVO> draftDiff() {
        return Result.ok(policyService.draftDiff());
    }

    @Operation(summary = "保存草稿 (整集覆盖草稿区 + 乐观锁)")
    @PostMapping("/draft/save")
    public Result<DraftStateVO> saveDraft(@RequestBody @Valid DraftSaveRequest req) {
        return Result.ok(policyService.saveDraft(req.policies(), req.expectedToken()));
    }

    @Operation(summary = "当前草稿口径完整 p 行集 (草稿优先回退 PUBLISHED; 含 conditionJson 原文, 供整集重构后 save)")
    @GetMapping("/draft/lines")
    public Result<List<DraftPolicyLine>> draftLines() {
        return Result.ok(policyService.listDraftLines());
    }

    @Operation(summary = "丢弃草稿")
    @PostMapping("/draft/discard")
    public Result<DraftStateVO> discardDraft() {
        return Result.ok(policyService.discardDraft());
    }

    @Operation(summary = "发布 (单事务: 发布前快照 → 原子替换 → 新快照 is_head → reload; PV8 可带 remark)")
    @PostMapping("/publish")
    public Result<PublishResultVO> publish(@RequestBody(required = false) @Valid PublishRequest req) {
        return Result.ok(policyService.publish(req == null ? null : req.remark()));
    }

    @Operation(summary = "策略检视视图 (Policy Inspector PV2-6: model + published.p + draft 二态 + g + diff; 纯只读)")
    @GetMapping("/policy-view")
    public Result<PolicyViewVO> policyView() {
        return Result.ok(policyViewService.policyView());
    }

    @Operation(summary = "快照列表")
    @GetMapping("/snapshots")
    public Result<List<SnapshotVO>> listSnapshots() {
        return Result.ok(policyService.listSnapshots());
    }

    @Operation(summary = "快照详情 (Policy Inspector PV2/PV6: 结构化 p + diffVsPublished; g 恒 null 语义占位; 纯只读)")
    @GetMapping("/snapshots/{id}")
    public Result<SnapshotDetailVO> snapshotDetail(@PathVariable String id) {
        return Result.ok(policyViewService.snapshotDetail(id));
    }

    @Operation(summary = "手动创建快照 (Policy Inspector PV10: 对当前 PUBLISHED 建档, kind=MANUAL; name 缺省自动生成)")
    @PostMapping("/snapshots")
    public Result<SnapshotVO> createSnapshot(@RequestBody(required = false) @Valid SnapshotUpsertRequest req) {
        return Result.ok(policyService.createManualSnapshot(
                req == null ? null : req.name(), req == null ? null : req.description()));
    }

    @Operation(summary = "编辑快照备注 (Policy Inspector PV11: 仅 name/description 可变, 内容禁改; 未提供字段不改)")
    @PutMapping("/snapshots/{id}")
    public Result<SnapshotVO> updateSnapshotMeta(@PathVariable String id,
                                                 @RequestBody @Valid SnapshotUpsertRequest req) {
        return Result.ok(policyService.updateSnapshotMeta(id, req.name(), req.description()));
    }

    @Operation(summary = "恢复快照到草稿区 (D9: 不直接生效, 须人工发布)")
    @PostMapping("/snapshots/{id}/restore")
    public Result<DraftStateVO> restoreSnapshot(@PathVariable String id) {
        return Result.ok(policyService.restoreSnapshot(id));
    }

    @Operation(summary = "正向仿真 (target × permCode × scope × ctxOverride, Phase 3 起 ctx 真实参与 evalRule)")
    @PostMapping("/simulate")
    public Result<SimulateResponse> simulate(@RequestBody @Valid SimulateRequest req) {
        return Result.ok(simulationService.simulate(req));
    }

    @Operation(summary = "权限反查 (catalog 全量×enforce 矩阵 + 命中策略来源角色 + g 链)")
    @GetMapping("/effective")
    public Result<EffectiveResponse> effective(@RequestParam String userId,
                                               @RequestParam(defaultValue = "PUBLISHED") String scope) {
        return Result.ok(effectiveService.effective(userId, scope));
    }

    @Operation(summary = "ABAC 条件编辑器元数据 (三维属性 + 按类型过滤的算子/函数白名单)")
    @GetMapping("/attributes/metadata")
    public Result<AttributeMetadataVO> attributesMetadata() {
        return Result.ok(new AttributeMetadataVO(
                conditionCodec.attributeMetas(),
                ConditionCodecEngine.operatorsByType(),
                ConditionCodecEngine.functionMetas()));
    }

    @Operation(summary = "查看用户-角色绑定")
    @GetMapping("/users/{userId}/roles")
    public Result<UserRolesVO> getUserRoles(@PathVariable String userId) {
        return Result.ok(new UserRolesVO(userId, bindingService.getUserRoleCodes(userId)));
    }

    @Operation(summary = "分配用户-角色 (g 行直改直生效 + 审计; 含自杀保护)")
    @PutMapping("/users/{userId}/roles")
    public Result<UserRolesVO> assignUserRoles(@PathVariable String userId,
                                               @RequestBody @Valid AssignUserRolesRequest req) {
        return Result.ok(new UserRolesVO(userId, bindingService.assignRoles(userId, req.roleCodes())));
    }

    private CatalogTreeVO.CatalogPointVO toPointVO(PermissionPoint point, Map<String, List<String>> grantMap) {
        List<String> granted = new ArrayList<>();
        // 精确授权
        List<String> exact = grantMap.get(point.code());
        if (exact != null) {
            granted.addAll(exact.stream().filter(Objects::nonNull).toList());
        }
        // 通配授权 (xxx:* 字面值匹配该点模块前缀)
        grantMap.forEach((obj, roles) -> {
            if (obj != null && obj.endsWith(":*")) {
                String prefix = obj.substring(0, obj.length() - 2);
                if (point.code().startsWith(prefix + ":")) {
                    granted.addAll(roles.stream().filter(Objects::nonNull).toList());
                }
            }
        });
        return new CatalogTreeVO.CatalogPointVO(
                point.code(), point.name(), point.kind().name(),
                granted.stream().distinct().sorted().toList());
    }
}

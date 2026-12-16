package io.github.alablan.stoneplus.release.controller;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.release.dto.CurrentVersionVO;
import io.github.alablan.stoneplus.release.dto.ReleaseArtifactDetailVO;
import io.github.alablan.stoneplus.release.dto.ReleaseArtifactVO;
import io.github.alablan.stoneplus.release.dto.ReleaseListDirsRequest;
import io.github.alablan.stoneplus.release.dto.ReleaseListDirsVO;
import io.github.alablan.stoneplus.release.dto.ReleaseItemDetailVO;
import io.github.alablan.stoneplus.release.dto.ReleaseItemVO;
import io.github.alablan.stoneplus.release.dto.ReleasePreviewProbeRequest;
import io.github.alablan.stoneplus.release.dto.ReleasePreviewRequest;
import io.github.alablan.stoneplus.release.dto.ReleasePreviewVO;
import io.github.alablan.stoneplus.release.dto.ReleaseProbeVO;
import io.github.alablan.stoneplus.release.dto.ReleaseRollbackVO;
import io.github.alablan.stoneplus.release.dto.ReleaseTaskCreateRequest;
import io.github.alablan.stoneplus.release.dto.ReleaseTaskDetailVO;
import io.github.alablan.stoneplus.release.dto.ReleaseTaskVO;
import io.github.alablan.stoneplus.release.service.ArtifactService;
import io.github.alablan.stoneplus.release.service.ReleasePreviewService;
import io.github.alablan.stoneplus.release.service.ReleaseTaskService;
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
import org.springframework.web.multipart.MultipartFile;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 服务发版 (/release/*, SPEC_RELEASE_ROLLBACK §8 全清单).
 * <p>
 * 类级 {@code release:view} (GUEST 无业务权限点 = 等价拒), 写方法方法级收紧
 * {@code release:operate} (TopoClusterController L34/L46-49 同款).
 * <p>
 * 发布单生命周期: 创建即冻结 (D14) → 详情页提交执行 → 批次闸门/重试/取消 →
 * 终态后可生成回滚单 (§7) — 状态机与操作按钮一一对应 (§10.3).
 *
 * @author Yanglf
 */
@Tag(name = "服务发版")
@RestController
@RequestMapping("/release")
@RequiredArgsConstructor
@RequiresPermission("release:view")
public class ReleaseController {

    private final ArtifactService artifactService;
    private final ReleasePreviewService previewService;
    private final ReleaseTaskService taskService;

    // ============== 制品包库 (v2 §3: 建包 → 追加文件 → finalize) ==============

    @Operation(summary = "建包 (DRAFT; version 可空 — finalize 自动生成;"
            + " 撞影子复用原行 / 撞正式包 30_161)")
    @PostMapping("/artifacts")
    @RequiresPermission("release:operate")
    public Result<ReleaseArtifactVO> createPackage(
            @RequestParam("serviceId") String serviceId,
            @RequestParam(value = "version", required = false) String version,
            @RequestParam(value = "remark", required = false) String remark) {
        return Result.ok(artifactService.createPackage(serviceId, version, remark));
    }

    @Operation(summary = "追加包内文件 (仅 DRAFT; 随流 sha256; 同名 30_176)")
    @PostMapping("/artifacts/{id}/files")
    @RequiresPermission("release:operate")
    public Result<ReleaseArtifactVO> addArtifactFile(@PathVariable String id,
            @RequestParam("file") MultipartFile file) {
        return Result.ok(artifactService.addFile(id, file));
    }

    @Operation(summary = "删包内文件 (仅 DRAFT; 同步删落盘)")
    @DeleteMapping("/artifacts/{id}/files/{fileName}")
    @RequiresPermission("release:operate")
    public Result<ReleaseArtifactVO> removeArtifactFile(@PathVariable String id,
            @PathVariable String fileName) {
        return Result.ok(artifactService.removeFile(id, fileName));
    }

    @Operation(summary = "定稿 (仅 DRAFT 且 file_count ≥ 1; version 空则自动生成;"
            + " DRAFT → FINALIZED)"
            + "")
    @PostMapping("/artifacts/{id}/finalize")
    @RequiresPermission("release:operate")
    public Result<ReleaseArtifactVO> finalizeArtifact(@PathVariable String id) {
        return Result.ok(artifactService.finalizePackage(id));
    }

    @Operation(summary = "制品包分页 (serviceId/domainId 过滤 — NONE=未归属; status 服务端过滤;"
            + " keyword 模糊匹配版本号; orderBy=createTime&asc=true 升序, 缺省入库时间倒序;"
            + " excess=超出保留上限)")
    @GetMapping("/artifacts/page")
    public Result<PageResult<ReleaseArtifactVO>> artifactPage(PageQuery query,
            @RequestParam(value = "serviceId", required = false) String serviceId,
            @RequestParam(value = "domainId", required = false) String domainId,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "keyword", required = false) String keyword) {
        return Result.ok(artifactService.page(query, serviceId, keyword, domainId, status));
    }

    @Operation(summary = "制品包详情 (基本信息 + manifest 完整 + 在途单/现行版本引用计数)"
            + " — 删除拦截 I9 透明化")
    @GetMapping("/artifacts/{id}")
    public Result<ReleaseArtifactDetailVO> artifactDetail(@PathVariable String id) {
        return Result.ok(artifactService.detail(id));
    }

    @Operation(summary = "删除制品包 (在途单引用/仍是当前版本 → 30_162; 真包连落盘目录一起删)")
    @DeleteMapping("/artifacts/{id}")
    @RequiresPermission("release:operate")
    public Result<Void> deleteArtifact(@PathVariable String id) {
        artifactService.delete(id);
        return Result.ok();
    }

    // ============== 试算 (BA2) ==============

    @Operation(summary = "落位试算 (无状态可重复; 逐实例远端探测 + 四分组汇总; RESTORE_MANIFEST 拒绝)")
    @PostMapping("/preview/resolve")
    @RequiresPermission("release:operate")
    public Result<ReleasePreviewVO> previewResolve(@RequestBody @Valid ReleasePreviewRequest request) {
        return Result.ok(previewService.resolve(request));
    }

    @Operation(summary = "目录清单一次性探测 (SPEC §7; 逐实例逐目录只读元数据, 供前端本地 fnmatch 实时预演)")
    @PostMapping("/preview/list-dirs")
    @RequiresPermission("release:operate")
    public Result<ReleaseListDirsVO> previewListDirs(@RequestBody @Valid ReleaseListDirsRequest request) {
        return Result.ok(previewService.listDirs(request));
    }

    @Operation(summary = "统一探测 (D11 三合一: 目录清单 + 落位解析 + 侦察建议;"
            + " 侦察只作建议不参与落位决策, 不落库)")
    @PostMapping("/preview/probe")
    @RequiresPermission("release:operate")
    public Result<ReleaseProbeVO> previewProbe(@RequestBody @Valid ReleasePreviewProbeRequest request) {
        return Result.ok(previewService.probe(request));
    }

    // ============== 发布单生命周期 (BA4) ==============

    @Operation(summary = "创建即冻结 (终解析 30_167 / 在途互斥 30_163 / 范围 30_165·30_166; DRAFT)"
            + " — 试算确认后的完整计划, 批次须恰好划分冻结范围")
    @PostMapping("/tasks")
    @RequiresPermission("release:operate")
    public Result<ReleaseTaskVO> create(@RequestBody @Valid ReleaseTaskCreateRequest request) {
        return Result.ok(taskService.create(request));
    }

    @Operation(summary = "发布单分页 (serviceId/status/kind 过滤; keyword 模糊匹配发布单名)")
    @GetMapping("/tasks/page")
    public Result<PageResult<ReleaseTaskVO>> taskPage(PageQuery query,
            @RequestParam(value = "serviceId", required = false) String serviceId,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "kind", required = false) String kind,
            @RequestParam(value = "keyword", required = false) String keyword) {
        return Result.ok(taskService.page(query, serviceId, status, kind, keyword));
    }

    @Operation(summary = "发布单详情 (task + 批次列表 + 回滚上下文按钮态)")
    @GetMapping("/tasks/{id}")
    public Result<ReleaseTaskDetailVO> taskDetail(@PathVariable String id) {
        return Result.ok(taskService.detail(id));
    }

    @Operation(summary = "实例行分页 (batchId/status 过滤, 行号升序)")
    @GetMapping("/tasks/{id}/items")
    public Result<PageResult<ReleaseItemVO>> items(@PathVariable String id, PageQuery query,
            @RequestParam(value = "batchId", required = false) String batchId,
            @RequestParam(value = "status", required = false) String status) {
        return Result.ok(taskService.items(id, batchId, status, query));
    }

    @Operation(summary = "行详情全量 (placement/resolved/backupManifest/commandLog)")
    @GetMapping("/tasks/{id}/items/{itemId}")
    public Result<ReleaseItemDetailVO> itemDetail(@PathVariable String id, @PathVariable String itemId) {
        return Result.ok(taskService.itemDetail(id, itemId));
    }

    @Operation(summary = "分发文件 (CAS DRAFT→DISTRIBUTING, 幂等重入; 服务不中断)"
            + " — v2 两阶段第一段")
    @PostMapping("/tasks/{id}/distribute")
    @RequiresPermission("release:operate")
    public Result<Void> distribute(@PathVariable String id) {
        taskService.distribute(id);
        return Result.ok();
    }

    @Operation(summary = "开始重启 (CAS DISTRIBUTED→RESTARTING; I11 分布门;"
            + " 先停止现有进程红线由前端确认框承担)")
    @PostMapping("/tasks/{id}/restart")
    @RequiresPermission("release:operate")
    public Result<Void> restart(@PathVariable String id) {
        taskService.restart(id);
        return Result.ok();
    }

    @Operation(summary = "取消 (三层; 不标 Deprecated — 闸门期放弃发版是常规操作)")
    @PostMapping("/tasks/{id}/cancel")
    @RequiresPermission("release:operate")
    public Result<Void> cancel(@PathVariable String id) {
        taskService.cancel(id);
        return Result.ok();
    }

    @Operation(summary = "生成回滚单 (§7; 单批 AUTO 自动提交; 30_168 全部不可回滚 / 30_163 互斥;"
            + " 非终态源单先取消)")
    @PostMapping("/tasks/{id}/rollback")
    @RequiresPermission("release:operate")
    public Result<ReleaseRollbackVO> rollback(@PathVariable String id) {
        ReleaseRollbackVO vo = taskService.rollback(id);
        // 事务提交后自动驱动 (§10 应急语义; 事务内驱动会让协调者读到不可见数据)
        taskService.distribute(vo.rollbackTaskId());
        return Result.ok(vo);
    }

    @Operation(summary = "按失败行重建新单 (仅 DEPLOY 源单且 PARTIAL/FAILED 终态;"
            + " 冻结落位逐行搬运, scope=失败行 CUSTOM 子集, 30_167/30_163 创建校验全生效)")
    @PostMapping("/tasks/{id}/recreate-failed")
    @RequiresPermission("release:operate")
    public Result<ReleaseTaskVO> recreateFromFailed(@PathVariable String id) {
        return Result.ok(taskService.recreateFromFailed(id));
    }

    @Operation(summary = "删除发布单 (仅 DRAFT/终态; 行/批/单事务内手工级联真删)")
    @DeleteMapping("/tasks/{id}")
    @RequiresPermission("release:operate")
    public Result<Void> deleteTask(@PathVariable String id) {
        taskService.delete(id);
        return Result.ok();
    }

    // ============== 当前版本台账 (I4 派生) ==============

    @Operation(summary = "台账当前版本批量反查 (processIds csv, cap 200;"
            + " {processId: {version, source, artifactId}}, 无账本不出现在 map)")
    @GetMapping("/current-versions")
    public Result<Map<String, CurrentVersionVO>> currentVersions(
            @RequestParam("processIds") String processIds) {
        List<String> ids = processIds == null || processIds.isBlank()
                ? List.of() : Arrays.stream(processIds.split(",")).toList();
        return Result.ok(taskService.currentVersions(ids));
    }
}

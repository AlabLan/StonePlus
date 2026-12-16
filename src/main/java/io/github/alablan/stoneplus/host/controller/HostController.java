package io.github.alablan.stoneplus.host.controller;

import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.enums.LabelMatchMode;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.host.dto.host.HostCreateRequest;
import io.github.alablan.stoneplus.host.dto.host.HostDetailVO;
import io.github.alablan.stoneplus.host.dto.host.HostFilterOptionsVO;
import io.github.alablan.stoneplus.host.dto.host.HostUpdateRequest;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.service.IHostService;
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
import java.util.Map;

/**
 * 主机 (机器身份) Controller.
 * <p>
 * 职责: 机器的 CRUD + 标签. 账号管理见 {@code AccountController}.
 * <p>
 * DEMO 阶段: 无鉴权, 所有接口公开. 后续回归 RBAC 时加 {@code @SaCheckPermission}.
 *
 * @author Yanglf
 */
@Tag(name = "主机管理")
@RestController
@RequestMapping("/host")
@RequiredArgsConstructor
@RequiresPermission("host:view")
public class HostController {

    private final IHostService hostService;

    @Operation(summary = "创建主机")
    @PostMapping
    @RequiresPermission("host:edit")
    public Result<HostDetailVO> create(@RequestBody @Valid HostCreateRequest req,
                                       @RequestParam(required = false) List<String> labelIds) {
        return Result.ok(toVO(hostService.create(toEntity(req, null), labelIds)));
    }

    @Operation(summary = "更新主机")
    @PutMapping("/{id}")
    @RequiresPermission("host:edit")
    public Result<HostDetailVO> update(@PathVariable String id,
                                       @RequestBody @Valid HostUpdateRequest req,
                                       @RequestParam(required = false) List<String> labelIds) {
        Host entity = toEntity(req, null);
        entity.setId(id);
        return Result.ok(toVO(hostService.update(entity, labelIds)));
    }

    @Operation(summary = "删除主机 (级联删除该机器所有账号 + 标签关联)")
    @DeleteMapping("/{id}")
    @RequiresPermission("host:edit")
    public Result<Void> delete(@PathVariable String id) {
        hostService.delete(id);
        return Result.ok();
    }

    @Operation(summary = "查询主机详情")
    @GetMapping("/{id}")
    public Result<HostDetailVO> get(@PathVariable String id) {
        return Result.ok(toVO(hostService.getById(id)));
    }

    @Operation(summary = "分页查询主机",
            description = """
                    - keyword 模糊匹配 ip / hostname / arch / 发行版 / 版本
                    - labelMatch: ALL=同时含全部所选标签 / ANY=含任一 (默认 ANY, 对齐历史 OR 语义)
                    - cpuBucket / memoryBucket / diskBucket: 资产档位筛选, 取值与工作台看板分档一致
                      (如 LE16 / 17_32 / LT100G / 1_10T), 传 UNKNOWN 即只看未采集主机; 不传为不筛
                    - arch / osDistribution / osVersion: 架构与发行版**精确**筛选 (不是模糊),
                      取值来自 GET /host/filter-options; 发行版与版本成对使用构成 "uos 20"
                    """)
    @GetMapping("/page")
    public Result<PageResult<HostDetailVO>> page(PageQuery query,
                                                  @RequestParam(required = false) String keyword,
                                                  @RequestParam(required = false) List<String> labelIds,
                                                  @RequestParam(required = false) HostStatus status,
                                                  @RequestParam(required = false, defaultValue = "ANY") LabelMatchMode labelMatch,
                                                  @RequestParam(required = false) String cpuBucket,
                                                  @RequestParam(required = false) String memoryBucket,
                                                  @RequestParam(required = false) String diskBucket,
                                                  @RequestParam(required = false) String arch,
                                                  @RequestParam(required = false) String osDistribution,
                                                  @RequestParam(required = false) String osVersion) {
        PageResult<Host> page = hostService.page(query, keyword, labelIds, status, labelMatch,
                cpuBucket, memoryBucket, diskBucket, arch, osDistribution, osVersion);
        return toPageVO(page);
    }

    @Operation(summary = "主机列表筛选项候选值",
            description = """
                    返回架构与「发行版·版本」的可选值, 供列表页筛选下拉使用。
                    取值来自 host 表自身的 DISTINCT 值 (数据驱动, 不是固定枚举), 只含真实采集到的值 ——
                    NULL 一律排除, 想筛未采集主机请用配置档位的 UNKNOWN。
                    """)
    @GetMapping("/filter-options")
    public Result<HostFilterOptionsVO> filterOptions() {
        return Result.ok(hostService.filterOptions());
    }

    // ============== DTO 转换 ==============

    /**
     * Create Request → Entity (白名单复制).
     * <p>
     * 手动建机时用户只提供 ip (必填) / sshPort (可选) / osType (可选) / description (可选).
     * 其他字段 (hostname/资产信息/status/createdSource) 全部由 Service 层 (HostDefaults) 或
     * 后续 SSH 采集写入, 此处不赋值.
     */
    private static Host toEntity(HostCreateRequest req, String id) {
        Host host = new Host();
        if (id != null) host.setId(id);
        host.setIp(req.ip());
        host.setSshPort(req.sshPort());
        host.setOsType(req.osType());
        host.setDescription(req.description());
        return host;
    }

    /**
     * Update Request → Entity (白名单复制).
     * <p>
     * 手动更新允许改 {@code sshPort} (非 22 端口机器在 SSH 采集前需手动修正) 和
     * {@code description} (业务描述). 任何 null 字段走 MyBatis-Plus {@code FieldStrategy.NOT_NULL}
     * 兜底, 等价于"该字段不动".
     * <p>
     * 其他字段 (osType/hostname/资产信息/status/createdSource) 一律不写入.
     */
    private static Host toEntity(HostUpdateRequest req, String id) {
        Host host = new Host();
        if (id != null) host.setId(id);
        host.setSshPort(req.sshPort());
        host.setDescription(req.description());
        return host;
    }

    /** 单查场景: 单独取 labelIds (get / create / update 用) */
    private HostDetailVO toVO(Host h) {
        return toVO(h, hostService.mapLabelIds(List.of(h.getId())));
    }

    /** 分页场景: 先批量查 labelIds 映射, 再逐行组装, 避免 N+1 */
    private Result<PageResult<HostDetailVO>> toPageVO(PageResult<Host> page) {
        List<String> ids = page.records() == null ? List.of()
                : page.records().stream().map(Host::getId).toList();
        Map<String, List<String>> labelMap = hostService.mapLabelIds(ids);
        return Result.ok(page.map(h -> toVO(h, labelMap)));
    }

    private HostDetailVO toVO(Host h, Map<String, List<String>> labelMap) {
        return new HostDetailVO(
                h.getId(),
                h.getIp(),
                h.getSecondIp(),
                h.getSshPort(),
                h.getHostname(),
                h.getOsType(),
                h.getOsDistribution(),
                h.getOsVersion(),
                h.getKernelVersion(),
                h.getArch(),
                h.getCpuModel(),
                h.getCpuPhysicalCores(),
                h.getCpuLogicalCores(),
                h.getMemoryTotalMb(),
                h.getDiskTotalGb(),
                h.getHypervisorType(),
                h.getManufacturer(),
                h.getProductName(),
                h.getSerialNumber(),
                h.getDescription(),
                h.getStatus(),
                h.getCreatedSource(),
                h.getLastCollectedAt(),
                h.getLastCollectedByAccountId(),
                h.getLastCollectError(),
                labelMap.getOrDefault(h.getId(), List.of()),
                h.getCreateTime(),
                h.getUpdateTime()
        );
    }
}

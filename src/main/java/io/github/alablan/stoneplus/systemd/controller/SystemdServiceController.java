package io.github.alablan.stoneplus.systemd.controller;

import io.github.alablan.stoneplus.auth.OperatorUtils;
import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.enums.LabelMatchMode;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.process.dto.ProcessLabelBindRequest;
import io.github.alablan.stoneplus.ssh.core.SshOperation;
import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import io.github.alablan.stoneplus.systemd.dto.SystemdServiceCreateRequest;
import io.github.alablan.stoneplus.systemd.dto.SystemdServiceUpdateRequest;
import io.github.alablan.stoneplus.systemd.dto.SystemdServiceVO;
import io.github.alablan.stoneplus.systemd.dto.SystemdUnitDiscoverRequest;
import io.github.alablan.stoneplus.systemd.dto.SystemdUnitEntry;
import io.github.alablan.stoneplus.systemd.entity.SystemdEntryMode;
import io.github.alablan.stoneplus.systemd.entity.SystemdOpItem;
import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import io.github.alablan.stoneplus.systemd.entity.SystemdServiceState;
import io.github.alablan.stoneplus.systemd.mapper.SystemdOpItemMapper;
import io.github.alablan.stoneplus.systemd.ops.SystemdOpSupport;
import io.github.alablan.stoneplus.systemd.ops.restart.SystemdRestartConfig;
import io.github.alablan.stoneplus.systemd.ops.restart.SystemdRestartOperation;
import io.github.alablan.stoneplus.systemd.ops.start.SystemdStartConfig;
import io.github.alablan.stoneplus.systemd.ops.start.SystemdStartOperation;
import io.github.alablan.stoneplus.systemd.ops.stop.SystemdStopConfig;
import io.github.alablan.stoneplus.systemd.ops.stop.SystemdStopOperation;
import io.github.alablan.stoneplus.systemd.service.ISystemdService;
import io.github.alablan.stoneplus.support.ItemTableConstants;
import io.github.alablan.stoneplus.task.dto.TaskVO;
import io.github.alablan.stoneplus.task.enums.TaskTriggerReason;
import io.github.alablan.stoneplus.task.service.TaskService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * systemd 服务纳管 Controller.
 * <p>
 * REST API:
 * <ul>
 *     <li>{@code POST   /systemd} — 创建纳管 (初始态 UNKNOWN, 建议创建后立即同步)</li>
 *     <li>{@code PUT    /systemd/{id}} — 更新配置 (白名单: accountId / unitName)</li>
 *     <li>{@code DELETE /systemd/{id}} — 删除 (RUNNING 拒绝)</li>
 *     <li>{@code GET    /systemd/{id}} — 详情</li>
 *     <li>{@code GET    /systemd/page} — 分页 (hostId/accountId/state/keyword 过滤)</li>
 *     <li>{@code PUT/GET /systemd/{id}/labels} — 标签 (共用服务标签定义, 独立关联表)</li>
 *     <li>{@code POST   /systemd/{id}/start|stop|restart} — 变更操作 (异步 task)</li>
 *     <li>{@code POST   /systemd/{id}/status-sync} — 同步探活 (阻塞返回, 非 task)</li>
 *     <li>{@code POST   /systemd/discover-units} — 枚举远端 unit (纳管创建页候选)</li>
 *     <li>{@code GET    /systemd/op-items} — op 子项 (任务详情页命令记录)</li>
 * </ul>
 *
 * <h2>同步 vs 异步的分界</h2>
 * 探活与 unit 枚举是<strong>同步</strong>的 (只读、毫秒到秒级), 启停重启是
 * <strong>异步 task</strong> 的 (可能阻塞到 job 完成, 且需要命令审计留痕).
 * 与进程纳管的 {@code health-check} (同步) / {@code start|stop|restart} (异步) 分工一致.
 *
 * <h2>鉴权</h2>
 * 类级 {@code @RequiresPermission("systemd:view")}, 写方法 systemd:operate — 种子矩阵下 GUEST 被拒; 与进程纳管对齐.
 *
 * @author Yanglf
 */
@Tag(name = "systemd 服务纳管")
@RestController
@RequestMapping("/systemd")
@RequiredArgsConstructor
@Slf4j
@RequiresPermission("systemd:view")
public class SystemdServiceController {

    private final ISystemdService systemdService;
    private final IHostAccountService hostAccountService;
    private final IHostService hostService;
    private final SystemdOpItemMapper systemdOpItemMapper;
    private final TaskService taskService;
    private final HostAccountMapper accountMapper;

    /** 变更操作 op bean — 反查 {@code op.name()} 拿持久化 op 名 (AGENTS.md: opName 单一来源) */
    private final SystemdStartOperation startOp;
    private final SystemdStopOperation stopOp;
    private final SystemdRestartOperation restartOp;

    @Operation(summary = "创建纳管 (EXISTING 入口纳管后自动探活一次; unit 不存在也允许创建)")
    @PostMapping
    @RequiresPermission("systemd:operate")
    public Result<SystemdServiceVO> create(@RequestBody @Valid SystemdServiceCreateRequest req) {
        SystemdService entity = toEntity(req);
        SystemdService created = systemdService.create(entity, req.labelIds());
        // EXISTING 入口: 用户是从"远端已有 unit 列表"里选的, 纳管即探活落真实态
        if (created.getEntryMode() == SystemdEntryMode.EXISTING) {
            probeAfterCreate(created.getId());
        }
        return Result.ok(toVOFilled(systemdService.getById(created.getId())));
    }

    /**
     * 纳管后首次探活 (仅 EXISTING 入口).
     * <p>
     * <strong>失败不阻断纳管</strong>: 记录已落库, 探活失败只是让状态停在 UNKNOWN
     * (失败原因已写入 lastSyncError), 用户可稍后手动重探. 若在这里抛异常, 前端会
     * 误以为"纳管失败", 但数据库里其实已经有这条记录了 — 更糟.
     */
    private void probeAfterCreate(String id) {
        try {
            systemdService.syncStatus(id);
        } catch (Exception e) {
            log.warn("[systemd create] EXISTING 入口纳管后首次探活失败 (不阻断纳管): "
                    + "serviceId={} reason={}", id, e.getMessage());
        }
    }

    @Operation(summary = "更新纳管配置 (白名单字段, hostId 不可改)")
    @PutMapping("/{id}")
    @RequiresPermission("systemd:operate")
    public Result<SystemdServiceVO> update(@PathVariable String id,
                                           @RequestBody @Valid SystemdServiceUpdateRequest req) {
        SystemdService patch = new SystemdService();
        patch.setAccountId(req.accountId());
        patch.setUnitName(req.unitName());
        return Result.ok(toVOFilled(systemdService.update(id, patch)));
    }

    @Operation(summary = "删除纳管 (RUNNING 状态拒绝, 先停再删)")
    @DeleteMapping("/{id}")
    @RequiresPermission("systemd:operate")
    public Result<Void> delete(@PathVariable String id) {
        systemdService.delete(id);
        return Result.ok();
    }

    @Operation(summary = "纳管详情")
    @GetMapping("/{id}")
    public Result<SystemdServiceVO> get(@PathVariable String id) {
        return Result.ok(toVOFilled(systemdService.getById(id)));
    }

    @Operation(summary = "分页查询 (hostId / accountId / state / keyword)")
    @GetMapping("/page")
    public Result<PageResult<SystemdServiceVO>> page(PageQuery query,
                                                     @RequestParam(required = false) String hostId,
                                                     @RequestParam(required = false) String accountId,
                                                     @RequestParam(required = false) SystemdServiceState state,
                                                     @RequestParam(required = false) String keyword,
                                                     @RequestParam(required = false) List<String> labelIds,
                                                     @RequestParam(required = false, defaultValue = "ALL") LabelMatchMode labelMatch) {
        PageResult<SystemdService> page = systemdService.page(query, hostId, accountId, state, keyword,
                labelIds, labelMatch);
        List<SystemdService> records = page.records() == null ? List.of() : page.records();
        Map<String, List<String>> labelMap = systemdService.mapLabelIds(
                records.stream().map(SystemdService::getId).toList());
        Map<String, String> usernameMap = hostAccountService.mapUsernamesByIds(
                records.stream().map(SystemdService::getAccountId).filter(Objects::nonNull).distinct().toList());
        Map<String, String> hostIpMap = hostService.mapIpsByIds(
                records.stream().map(SystemdService::getHostId).filter(Objects::nonNull).distinct().toList());
        return Result.ok(page.map(e -> toVO(e, labelMap, usernameMap, hostIpMap)));
    }

    @Operation(summary = "全局按业务态分组计数 (清单页头部状态统计条; 无筛选参数, 固定全态键)")
    @GetMapping("/state-counts")
    public Result<Map<SystemdServiceState, Long>> stateCounts() {
        return Result.ok(systemdService.countByState());
    }

    // ============== 服务标签 (共用服务标签定义, 独立关联表) ==============

    @Operation(summary = "绑定服务标签 (1:n, 全量替换; 空列表 = 清空该服务全部标签)")
    @PutMapping("/{id}/labels")
    @RequiresPermission("systemd:operate")
    public Result<SystemdServiceVO> updateLabels(@PathVariable String id,
                                                 @RequestBody @Valid ProcessLabelBindRequest req) {
        systemdService.updateLabels(id, req.labelIds());
        return Result.ok(toVOFilled(systemdService.getById(id)));
    }

    @Operation(summary = "查询服务已绑定标签 id 列表")
    @GetMapping("/{id}/labels")
    public Result<List<String>> getLabels(@PathVariable String id) {
        return Result.ok(systemdService.getLabelIds(id));
    }

    // ============== 变更操作 (异步 task; 提交门禁 + task 内二次防御) ==============

    @Operation(summary = "启动 (异步 task; RUNNING/TRANSIENT/not-found·masked/NORMAL 账号拒绝)")
    @PostMapping("/{id}/start")
    @RequiresPermission("systemd:operate")
    public Result<TaskVO> start(@PathVariable String id) {
        SystemdService service = systemdService.getById(id);
        if (service.getServiceState() == SystemdServiceState.RUNNING) {
            throw new BusinessException(ResultCode.SYSTEMD_ALREADY_RUNNING,
                    "当前业务态=RUNNING, 无需启动");
        }
        if (service.getServiceState() == SystemdServiceState.TRANSIENT) {
            throw new BusinessException(ResultCode.SYSTEMD_STATE_TRANSIENT,
                    "当前业务态=TRANSIENT (变更中), 请等待收敛或重试重启");
        }
        checkMutable(service);
        SystemdStartConfig config = new SystemdStartConfig();
        config.setServiceId(id);
        return Result.ok(submitTask(startOp, config, id));
    }

    @Operation(summary = "停止 (异步 task; STOPPED/TRANSIENT/not-found·masked/NORMAL 账号拒绝)")
    @PostMapping("/{id}/stop")
    @RequiresPermission("systemd:operate")
    public Result<TaskVO> stop(@PathVariable String id) {
        SystemdService service = systemdService.getById(id);
        if (service.getServiceState() == SystemdServiceState.STOPPED) {
            throw new BusinessException(ResultCode.SYSTEMD_ALREADY_STOPPED,
                    "当前业务态=STOPPED, 无需停止");
        }
        if (service.getServiceState() == SystemdServiceState.TRANSIENT) {
            throw new BusinessException(ResultCode.SYSTEMD_STATE_TRANSIENT,
                    "当前业务态=TRANSIENT (变更中), 请等待收敛或重试重启");
        }
        checkMutable(service);
        SystemdStopConfig config = new SystemdStopConfig();
        config.setServiceId(id);
        return Result.ok(submitTask(stopOp, config, id));
    }

    @Operation(summary = "重启 (异步 task; 重启运行中服务是常态不拒状态; TRANSIENT 中放行)")
    @PostMapping("/{id}/restart")
    @RequiresPermission("systemd:operate")
    public Result<TaskVO> restart(@PathVariable String id) {
        SystemdService service = systemdService.getById(id);
        checkMutable(service);
        SystemdRestartConfig config = new SystemdRestartConfig();
        config.setServiceId(id);
        return Result.ok(submitTask(restartOp, config, id));
    }

    /**
     * 提交门禁公共检查 (变更操作三端点共用):
     * <ul>
     *     <li>业务态 UNKNOWN / UNTRACKED → SYSTEMD_STATE_NOT_ACTIONABLE (30_097)
     *         — 只可探活; 探活端点不调本方法</li>
     *     <li>not-found / masked 快照 → SYSTEMD_UNIT_UNMANAGEABLE (30_096)</li>
     *     <li>NORMAL 账号 → SYSTEMD_ACCOUNT_NO_PRIVILEGE (30_093)</li>
     * </ul>
     */
    private void checkMutable(SystemdService service) {
        SystemdServiceState state = service.getServiceState();
        if (!state.actionable()) {
            throw new BusinessException(ResultCode.SYSTEMD_STATE_NOT_ACTIONABLE,
                    "当前业务态=" + state + ", 仅可探活"
                            + (state == SystemdServiceState.UNTRACKED
                            ? "; 远端 unit 已不存在 (可能已被删除或改名), 请核对后重新纳管"
                            : "; 服务可能尚未安装, 请先去主机安装, 再用探活刷新状态"));
        }
        if (SystemdOpSupport.isUnmanageable(service)) {
            throw new BusinessException(ResultCode.SYSTEMD_UNIT_UNMANAGEABLE,
                    "unit 不可管理 (LoadState=" + service.getLoadState()
                            + ", UnitFileState=" + service.getUnitFileState() + ")");
        }
        HostAccount account = accountMapper.selectById(service.getAccountId());
        if (account == null || account.getAccountType() == AccountType.NORMAL) {
            throw new BusinessException(ResultCode.SYSTEMD_ACCOUNT_NO_PRIVILEGE,
                    "启停需 ROOT / SUDO_NOPASS / SUDO_PASS 账号, 当前账号无权限");
        }
    }

    // ============== 探活 (同步, 手动刷新状态) ==============

    /**
     * 同步探活 — 阻塞执行一次 {@code systemctl show} 并返回最新记录.
     * <p>
     * 与启停重启不同: <strong>同步返回而非 task</strong> (对齐进程纳管的
     * {@code POST /process/{id}/health-check}). 探活是一条只读命令, 几百毫秒级,
     * 没必要绕一圈异步任务让用户去任务页看结果.
     * <p>
     * <strong>探活失败接口仍返回 200</strong>: 失败原因落在
     * {@code lastSyncSuccess=false} + {@code lastSyncError} 里由前端展示.
     * 探活失败是"预期内的常态"(主机可能就是连不上), 不该让按钮弹红色报错,
     * 而应该在状态区说明"上次同步失败: xxx".
     * <p>
     * 探活<strong>不受 {@link #checkMutable} 门禁限制</strong> — UNKNOWN / UNTRACKED
     * 态下它是唯一可用操作, 正是用户确认"服务装好没有 / unit 回来了没有"的手段.
     */
    @Operation(summary = "同步探活 (阻塞返回最新状态; 探活失败也返回 200, 原因见 lastSyncError)")
    @PostMapping("/{id}/status-sync")
    @RequiresPermission("systemd:operate")
    public Result<SystemdServiceVO> statusSync(@PathVariable String id) {
        return Result.ok(toVOFilled(systemdService.syncStatus(id)));
    }

    // ============== 远端 unit 发现 (纳管创建页候选) ==============

    /**
     * 枚举远端主机上的全部 service unit — 纳管创建页"选 unit"步骤的数据源.
     * <p>
     * 前端拿到全量后<strong>纯前端筛选</strong> (可反复输入模糊/精确名), 每条带选择框
     * 但最终单选; 选中后调 {@link #create} 并以 EXISTING 入口纳管.
     * <p>
     * 同步阻塞: 两条 systemctl 枚举命令 (list-units + list-unit-files), 通常 1 秒内.
     * 主机非 systemd (systemctl 不存在) 会抛明确异常, 前端提示"该主机不支持 systemd",
     * 而不是返回空列表让用户以为"这台机器没装任何服务".
     */
    @Operation(summary = "枚举远端主机 service unit (纳管候选; 同步阻塞, 含未加载的 unit)")
    @PostMapping("/discover-units")
    @RequiresPermission("systemd:operate")
    public Result<List<SystemdUnitEntry>> discoverUnits(
            @RequestBody @Valid SystemdUnitDiscoverRequest req) {
        return Result.ok(systemdService.discoverUnits(req.hostId(), req.accountId()));
    }

    private TaskVO submitTask(SshOperation<?, ?> op, SshOperationConfig config, String serviceId) {
        Map<String, Object> attrs = new LinkedHashMap<>(2, 1.0f);
        attrs.put("trigger", TaskTriggerReason.MANUAL_SYSTEMD_OP.code());
        attrs.put("serviceId", serviceId);
        var task = taskService.submitManual(op.name(), config, OperatorUtils.currentUsername(), 1, attrs);
        return TaskVO.pending(task.getId(), 1);
    }

    // ============== op 子项 (systemd_op_item, 任务详情页命令记录) ==============

    @Operation(summary = "systemd 纳管 op 子项列表 (按 taskId 分页, 不含 commandLog)")
    @GetMapping("/op-items")
    public Result<PageResult<SystemdOpItem>> listOpItemsByTask(@RequestParam String taskId,
                                                               PageQuery query) {
        Page<SystemdOpItem> page = systemdOpItemMapper.selectPage(
                query.toMybatisPage(),
                new LambdaQueryWrapper<SystemdOpItem>()
                        .select(SystemdOpItem.class, f -> !f.getColumn().equals(ItemTableConstants.COMMAND_LOG))
                        .eq(SystemdOpItem::getTaskId, taskId)
                        .orderByAsc(SystemdOpItem::getCreateTime));
        return Result.ok(PageResult.of(page));
    }

    @Operation(summary = "systemd 纳管 op 子项详情 (含 commandLog)")
    @GetMapping("/op-items/{itemId}")
    public Result<SystemdOpItem> getOpItem(@PathVariable String itemId) {
        SystemdOpItem item = systemdOpItemMapper.selectById(itemId);
        if (item == null) {
            throw new BusinessException(ResultCode.TASK_ITEM_NOT_FOUND,
                    "systemd 纳管子项不存在: " + itemId);
        }
        return Result.ok(item);
    }

    // ============== DTO 转换 ==============

    /** Create Request → Entity (白名单复制). */
    private static SystemdService toEntity(SystemdServiceCreateRequest req) {
        SystemdService entity = new SystemdService();
        entity.setHostId(req.hostId());
        entity.setAccountId(req.accountId());
        entity.setUnitName(req.unitName());
        entity.setEntryMode(req.entryMode());   // null 由 Service 兜底为 TO_INSTALL
        return entity;
    }

    /**
     * Entity → VO: 单查场景 — labelIds / username / hostIp 各一次补齐查询后走批量组装
     * (get / create / update / syncStatus 用).
     */
    private SystemdServiceVO toVOFilled(SystemdService e) {
        return toVO(e,
                systemdService.mapLabelIds(List.of(e.getId())),
                hostAccountService.mapUsernamesByIds(
                        e.getAccountId() == null ? List.of() : List.of(e.getAccountId())),
                hostService.mapIpsByIds(
                        e.getHostId() == null ? List.of() : List.of(e.getHostId())));
    }

    /**
     * Entity → VO (批量场景): labelIds / username / hostIp 映射由调用方批量查好后传入, 避免 N+1.
     */
    private static SystemdServiceVO toVO(SystemdService e, Map<String, List<String>> labelMap,
                                         Map<String, String> usernameMap, Map<String, String> hostIpMap) {
        return new SystemdServiceVO(
                e.getId(),
                e.getHostId(),
                e.getAccountId(),
                e.getUnitName(),
                e.getEntryMode(),
                e.getDescription(),
                e.getServiceState(),
                e.getLoadState(),
                e.getUnitFileState(),
                e.getSubState(),
                e.getMainPid(),
                e.getLastChangeCode(),
                e.getLastChangeMessage(),
                e.getLastSyncAt(),
                e.getLastSyncSuccess(),
                e.getLastSyncError(),
                labelMap.getOrDefault(e.getId(), List.of()),
                usernameMap.get(e.getAccountId()),
                hostIpMap.get(e.getHostId()),
                e.getCreateTime(),
                e.getUpdateTime()
        );
    }
}

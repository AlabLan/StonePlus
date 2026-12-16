package io.github.alablan.stoneplus.process.controller;

import io.github.alablan.stoneplus.auth.OperatorUtils;
import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.enums.LabelMatchMode;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.process.dto.DeployPathCheckRequest;
import io.github.alablan.stoneplus.process.dto.DeployPathCheckResult;
import io.github.alablan.stoneplus.process.dto.MatchPatternsUpdateRequest;
import io.github.alablan.stoneplus.process.dto.ConfirmBindResultVO;
import io.github.alablan.stoneplus.process.dto.PortBinding;
import io.github.alablan.stoneplus.process.dto.PortFilterMode;
import io.github.alablan.stoneplus.process.dto.ProcessBatchRequest;
import io.github.alablan.stoneplus.process.dto.ProcessBatchSkipVO;
import io.github.alablan.stoneplus.process.dto.ProcessBatchSubmitVO;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternSpec;
import io.github.alablan.stoneplus.process.dto.ProcessCandidateVO;
import io.github.alablan.stoneplus.process.dto.ProcessHealthCheckResponse;
import io.github.alablan.stoneplus.process.dto.ProcessLabelBindRequest;
import io.github.alablan.stoneplus.process.dto.ProcessManagedCreateRequest;
import io.github.alablan.stoneplus.process.dto.ProcessManagedUpdateRequest;
import io.github.alablan.stoneplus.process.dto.ProcessManagedVO;
import io.github.alablan.stoneplus.process.dto.ProcessExtraInfoVO;
import io.github.alablan.stoneplus.process.dto.TestPatternsRequest;
import io.github.alablan.stoneplus.process.dto.TestPatternsResponse;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.entity.ProcessOpItem;
import io.github.alablan.stoneplus.process.mapper.ProcessOpItemMapper;
import io.github.alablan.stoneplus.process.ops.ProcessBatchSupport;
import io.github.alablan.stoneplus.process.ops.restart.ProcessRestartConfig;
import io.github.alablan.stoneplus.process.ops.restart.ProcessRestartOperation;
import io.github.alablan.stoneplus.process.ops.start.ProcessStartConfig;
import io.github.alablan.stoneplus.process.ops.start.ProcessStartOperation;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopConfig;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopOperation;
import io.github.alablan.stoneplus.process.service.IProcessExtraInfoService;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.process.service.ConfirmBindResult;
import io.github.alablan.stoneplus.process.service.IProcessOperationService;
import io.github.alablan.stoneplus.process.service.ProcessHealthCheckResult;
import io.github.alablan.stoneplus.process.service.internal.DeployPathProbe;
import io.github.alablan.stoneplus.support.ItemTableConstants;
import io.github.alablan.stoneplus.ssh.core.SshOperation;
import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import io.github.alablan.stoneplus.task.dto.TaskVO;
import io.github.alablan.stoneplus.task.enums.TaskTriggerReason;
import io.github.alablan.stoneplus.task.service.TaskService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
/**
 * 进程纳管 Controller.
 * <p>
 * REST API:
 * <ul>
 *     <li>{@code POST   /process} — 创建纳管</li>
 *     <li>{@code PUT    /process/{id}} — 更新配置</li>
 *     <li>{@code DELETE /process/{id}} — 删除 (ACTIVE 拒绝)</li>
 *     <li>{@code GET    /process/{id}} — 详情</li>
 *     <li>{@code GET    /process/page} — 分页 (hostId/accountId/entryMode/businessState/keyword 过滤)</li>
 * </ul>
 * 引用数据 (下拉/级联选择器) 走 OPTIONS 通道 {@code GET /options/process?hostId=}
 * (SPEC_OPTION_CHANNEL; 老 {@code GET /process/list} 已退役).
 * <strong>v1 仅交付 CRUD 基线</strong>; test-patterns / confirm-bind / start / stop / restart
 * 见后续 PR (走异步 task 链路).
 *
 * <h2>鉴权</h2>
 * 类级 {@code @RequiresPermission("process:view")}, 写方法 process:operate — 种子矩阵下 GUEST 被拒; 与现有 host/* controller 对齐.
 *
 * @author Yanglf
 */
@Tag(name = "进程纳管")
@RestController
@RequestMapping("/process")
@RequiredArgsConstructor
@RequiresPermission("process:view")
public class ProcessManagedController {

    private final IProcessManagedService processService;
    private final IProcessExtraInfoService extraInfoService;
    private final IHostAccountService hostAccountService;
    private final IHostService hostService;
    private final TaskService taskService;
    private final ProcessOpItemMapper processOpItemMapper;
    private final DeployPathProbe deployPathProbe;
    private final IProcessOperationService operationService;
    private final StonePlusProperties properties;

    /** start op bean — 反查 {@code op.name()} 拿持久化 op 名 (AGENTS.md: opName 单一来源) */
    private final ProcessStartOperation startOp;
    private final ProcessStopOperation stopOp;
    private final ProcessRestartOperation restartOp;

    /** match_patterns JSON 反序列化的 {@link TypeReference} (List<String>) */
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};

    /** listening_ports JSON 反序列化的 {@link TypeReference} (List<PortBinding>) */
    private static final TypeReference<List<PortBinding>> PORT_BINDING_LIST_TYPE = new TypeReference<>() {};

    @Operation(summary = "创建纳管")
    @PostMapping
    @RequiresPermission("process:operate")
    public Result<ProcessManagedVO> create(@RequestBody @Valid ProcessManagedCreateRequest req) {
        ProcessManaged entity = toEntity(req);
        return Result.ok(toVOFilled(processService.create(entity)));
    }

    @Operation(summary = "更新纳管配置 (可改 name/entryMode/execStart/execStop; hostId/accountId/deployPath"
            + " 不可改 — 路径是实例身份, 值不同拒绝 30_087, V31; 特征不走本接口 — 收口到 /match-patterns 专用端点)")
    @PutMapping("/{id}")
    @RequiresPermission("process:operate")
    public Result<ProcessManagedVO> update(@PathVariable String id,
                                           @RequestBody @Valid ProcessManagedUpdateRequest req) {
        ProcessManaged patch = new ProcessManaged();
        patch.setName(req.name());
        patch.setEntryMode(req.entryMode());
        patch.setDeployPath(req.deployPath());
        patch.setExecStart(req.execStart());
        patch.setExecStop(req.execStop());
        return Result.ok(toVOFilled(processService.update(id, patch)));
    }

    @Operation(summary = "删除纳管 (ACTIVE 状态拒绝, 防孤儿进程)")
    @DeleteMapping("/{id}")
    @RequiresPermission("process:operate")
    public Result<Void> delete(@PathVariable String id) {
        processService.delete(id);
        return Result.ok();
    }

    @Operation(summary = "纳管详情")
    @GetMapping("/{id}")
    public Result<ProcessManagedVO> get(@PathVariable String id) {
        return Result.ok(toVOFilled(processService.getById(id)));
    }

    @Operation(summary = "分页查询 (hostId / accountId / entryMode / businessState 单值 /"
            + " businessStates 多值 — 批量候选列表 IN 查询, 逗号分隔如 ACTIVE,READY / keyword /"
            + " portFilter 端口筛选 ANY|NONE|EQ (NONE=未知/未监听, NULL 与 [] 合并口径; 枚举常量大写精确匹配), EQ 需随 port 传 1-65535)")
    @GetMapping("/page")
    public Result<PageResult<ProcessManagedVO>> page(PageQuery query,
                                                     @RequestParam(required = false) String hostId,
                                                     @RequestParam(required = false) String accountId,
                                                     @RequestParam(required = false) ProcessEntryMode entryMode,
                                                     @RequestParam(required = false) ProcessBusinessState businessState,
                                                     @RequestParam(required = false) List<ProcessBusinessState> businessStates,
                                                     @RequestParam(required = false) String keyword,
                                                     @RequestParam(required = false) List<String> labelIds,
                                                     @RequestParam(required = false, defaultValue = "ALL") LabelMatchMode labelMatch,
                                                     @RequestParam(required = false) PortFilterMode portFilter,
                                                     @RequestParam(required = false) Integer port) {
        PageResult<ProcessManaged> page = processService.page(query, hostId, accountId,
                entryMode, businessState, businessStates, keyword, labelIds, labelMatch, portFilter, port);
        List<ProcessManaged> records = page.records() == null ? List.of() : page.records();
        Map<String, List<String>> labelMap = processService.mapLabelIds(
                records.stream().map(ProcessManaged::getId).toList());
        Map<String, String> usernameMap = hostAccountService.mapUsernamesByIds(
                records.stream().map(ProcessManaged::getAccountId).filter(Objects::nonNull).distinct().toList());
        Map<String, String> hostIpMap = hostService.mapIpsByIds(
                records.stream().map(ProcessManaged::getHostId).filter(Objects::nonNull).distinct().toList());
        return Result.ok(page.map(e -> toVO(e, labelMap, usernameMap, hostIpMap)));
    }

    @Operation(summary = "全局按业务态分组计数 (清单页头部状态统计条; 无筛选参数, 固定 6 态键)")
    @GetMapping("/state-counts")
    public Result<Map<ProcessBusinessState, Long>> stateCounts() {
        return Result.ok(processService.countByState());
    }

    // ============== 服务标签 (1:n, process_label_relation) ==============

    @Operation(summary = "绑定服务标签 (1:n, 全量替换; 空列表 = 清空该服务全部标签)")
    @PutMapping("/{id}/labels")
    @RequiresPermission("process:operate")
    public Result<ProcessManagedVO> updateLabels(@PathVariable String id,
                                                 @RequestBody @Valid ProcessLabelBindRequest req) {
        processService.updateLabels(id, req.labelIds());
        return Result.ok(toVOFilled(processService.getById(id)));
    }

    @Operation(summary = "查询服务已绑定标签 id 列表")
    @GetMapping("/{id}/labels")
    public Result<List<String>> getLabels(@PathVariable String id) {
        return Result.ok(processService.getLabelIds(id));
    }

    @Operation(summary = "实时测试特征 (同步 SSH 跑 ps+grep, 返回候选列表)")
    @PostMapping("/{id}/test-patterns")
    @RequiresPermission("process:operate")
    public Result<TestPatternsResponse> testPatterns(@PathVariable String id,
                                                     @RequestBody @Valid TestPatternsRequest req) {
        List<ProcessCandidateVO> candidates = processService.testPatterns(id,
                ProcessPatternSpec.of(req.patterns(), req.excludePatterns(), req.cwdPattern()));
        // matchUnique = 候选唯一 (与业务状态无关) — "保存特征" 与 "绑定 PID" 按钮共同的可用性判定:
        // v3 强绑 (2026-09-09) 后绑定不按业务态收口, 候选唯一即可保存 / 绑定 (含 ACTIVE 改绑);
        // 原 isReady 字段 (按业务态收口的旧绑定可用性) 已随强绑扩展删除
        boolean matchUnique = candidates.size() == 1;
        return Result.ok(new TestPatternsResponse(candidates.size(), candidates, matchUnique));
    }

    @Operation(summary = "仅更新特征 (三组特征; 服务端再匹只记录候选数不拦截, 保存放开=1 门槛;"
            + " 与配置编辑 update 解耦, 不打断运行中进程)")
    @PutMapping("/{id}/match-patterns")
    @RequiresPermission("process:operate")
    public Result<ProcessManagedVO> updateMatchPatterns(@PathVariable String id,
                                                        @RequestBody @Valid MatchPatternsUpdateRequest req) {
        return Result.ok(toVOFilled(processService.updateMatchPatterns(id,
                ProcessPatternSpec.of(req.patterns(), req.excludePatterns(), req.cwdPattern()))));
    }

    @Operation(summary = "检测部署目录 (同步, 表单辅助 — 结果仅提示, 不影响保存)")
    @PostMapping("/check-deploy-path")
    @RequiresPermission("process:operate")
    public Result<DeployPathCheckResult> checkDeployPath(
            @RequestBody @Valid DeployPathCheckRequest req) {
        return Result.ok(deployPathProbe.check(req.hostId(), req.accountId(), req.deployPath()));
    }

    @Operation(summary = "confirm-bind/强绑 (同步, 任意状态: 服务端再匹候选=1 → 绑定 PID → ACTIVE;"
            + " ACTIVE 命中同 PID 幂等返回 noop; 追踪乱后兜底恢复追踪)")
    @PostMapping("/{id}/confirm-bind")
    @RequiresPermission("process:operate")
    public Result<ConfirmBindResultVO> confirmBind(@PathVariable String id) {
        ConfirmBindResult result = processService.confirmBind(id);
        return Result.ok(new ConfirmBindResultVO(
                toVOFilled(result.process()), result.noop(), result.message()));
    }

    @Operation(summary = "手动探活 (同步, kill -0 + 身份比对 + 漂移自动重绑, 返回探活结果)")
    @PostMapping("/{id}/health-check")
    @RequiresPermission("process:operate")
    public Result<ProcessHealthCheckResponse> healthCheck(@PathVariable String id) {
        ProcessHealthCheckResult result = processService.healthCheck(id);
        return Result.ok(new ProcessHealthCheckResponse(
                toVOFilled(result.process()),
                result.status(),
                result.message()));
    }

    // ============== 扩展信息采集 (V40, 展示专用, 不参与判定) ==============

    @Operation(summary = "采集扩展信息 (同步 SSH: 进程画像 + 主机画像 + 环境变量脱敏;"
            + " 差分派生后落库并返回, 展示专用不参与任何业务判定)")
    @PostMapping("/{id}/collect-detail")
    @RequiresPermission("process:operate")
    public Result<ProcessExtraInfoVO> collectDetail(@PathVariable String id) {
        return Result.ok(extraInfoService.collectNow(id));
    }

    @Operation(summary = "查询最近一次扩展信息采集快照 (读 process_extra_info, 从未采集返回 null)")
    @GetMapping("/{id}/extra-info")
    public Result<ProcessExtraInfoVO> extraInfo(@PathVariable String id) {
        return Result.ok(extraInfoService.getByProcessId(id));
    }

    // ============== 异步启停 (SPEC §7.1) ==============

    /**
     * start 端点 — 业务态路由 (SPEC §5.1):
     * <ul>
     *     <li>DRAFT / STOPPED / FAILED → 提交 {@code processStart} op</li>
     *     <li>READY → 等同"重启" (main_pid 可能非空, 先 stop 再 start), 转交 {@code processRestart}</li>
     *     <li>ACTIVE → 400 拒绝 ("已在运行")</li>
     * </ul>
     */
    @Operation(summary = "启动 (异步 task, 立即返回 taskId; READY 状态自动转重启;"
            + " ?debug=true 调试启动 — 输出重定向到部署目录 .stoneplus-debug-start.log 供排障)")
    @PostMapping("/{id}/start")
    @RequiresPermission("process:operate")
    public Result<TaskVO> start(@PathVariable String id,
                                @RequestParam(defaultValue = "false") boolean debug) {
        ProcessBusinessState state = processService.getById(id).getBusinessState();
        if (state == ProcessBusinessState.ACTIVE) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_ACTIVE_CANNOT_START,
                    "当前业务态=" + state + ", 已在运行");
        }
        if (state == ProcessBusinessState.READY) {
            // READY + start = 重启 (SPEC §1.3 #11-#13), 优雅停止
            return Result.ok(submitRestart(id, debug, false));
        }
        ProcessStartConfig config = new ProcessStartConfig();
        config.setProcessId(id);
        config.setDebug(debug);
        return Result.ok(submitTask(startOp, config, id));
    }

    @Operation(summary = "停止 (异步 task; 默认优雅, ?force=true 强制 SIGKILL; "
            + "?reviveWatchSeconds 缺省=观察 20s / 0=不观察单轮裁决 / 1-120=自定义)")
    @PostMapping("/{id}/stop")
    @RequiresPermission("process:operate")
    public Result<TaskVO> stop(@PathVariable String id,
                               @RequestParam(defaultValue = "false") boolean force,
                               @RequestParam(required = false) Integer reviveWatchSeconds) {
        ProcessBusinessState state = processService.getById(id).getBusinessState();
        if (state != ProcessBusinessState.ACTIVE) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_NOT_ACTIVE_CANNOT_STOP,
                    "当前业务态=" + state + ", 仅 ACTIVE 可停止");
        }
        // 拉起观察窗选项 (2026-09-04 提案): null=缺省 20s (向后兼容) / 0=不观察 / 1-120=自定义
        // (2026-11-27 参数名由 observeSeconds 改名 reviveWatchSeconds, 前端同步更新)
        if (reviveWatchSeconds != null && (reviveWatchSeconds < 0 || reviveWatchSeconds > 120)) {
            throw new BusinessException(ResultCode.PROCESS_STOP_OBSERVE_SECONDS_INVALID,
                    "reviveWatchSeconds=" + reviveWatchSeconds + ", 仅支持缺省 (观察 20 秒)、0 (不观察) 或 1-120");
        }
        ProcessStopConfig config = new ProcessStopConfig();
        config.setProcessId(id);
        config.setForce(force);
        config.setReviveWatchSeconds(reviveWatchSeconds);
        return Result.ok(submitTask(stopOp, config, id));
    }

    @Operation(summary = "重启 (异步 task; ACTIVE/READY/STOPPED/FAILED 可重启, DRAFT/UNTRACKED 拒绝;"
            + " ?force=true 停止阶段直接 KILL (强制重启);"
            + " ?debug=true 重启后的新进程输出重定向到部署目录调试日志)")
    @PostMapping("/{id}/restart")
    @RequiresPermission("process:operate")
    public Result<TaskVO> restart(@PathVariable String id,
                                  @RequestParam(defaultValue = "false") boolean force,
                                  @RequestParam(defaultValue = "false") boolean debug) {
        ProcessBusinessState state = processService.getById(id).getBusinessState();
        if (state == ProcessBusinessState.DRAFT || state == ProcessBusinessState.UNTRACKED) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_NOT_RESTARTABLE,
                    "当前业务态=" + state + ", 无唯一进程可重启, 请先启动或重新绑定");
        }
        return Result.ok(submitRestart(id, debug, force));
    }

    /**
     * 提交异步 task (MANUAL 触发, operator=当前登录用户).
     * <p>
     * 与 {@code AccountOperationServiceImpl.submitResolved} 同模式: config 序列化由
     * TaskService 完成 (SshOperationConfigTypeIdResolver 按 op name 反序列化), 这里只
     * 构造 config + 提交, 立即返回 PENDING TaskVO.
     */
    private TaskVO submitTask(SshOperation<?, ?> op,
                              SshOperationConfig config,
                              String processId) {
        Map<String, Object> attrs = new LinkedHashMap<>(2, 1.0f);
        attrs.put("trigger", TaskTriggerReason.MANUAL_PROCESS_OP.code());
        attrs.put("processId", processId);
        var task = taskService.submitManual(op.name(), config, OperatorUtils.currentUsername(), 1, attrs);
        return TaskVO.pending(task.getId(), 1);
    }

    private TaskVO submitRestart(String id, boolean debug, boolean force) {
        ProcessRestartConfig config = new ProcessRestartConfig();
        config.setProcessId(id);
        config.setDebug(debug);
        config.setForce(force);
        return submitTask(restartOp, config, id);
    }

    // ============== 批量操作 (模式 A: 一个 task 装 N 个 item, 2026-10-27) ==============

    @Operation(summary = "批量启动 (一个 task 装 N 个 item; 提交侧状态门 —"
            + " 仅 DRAFT/STOPPED/FAILED/UNTRACKED 可启动且需包含特征, 不合格进 skipped[])")
    @PostMapping("/start/batch")
    @RequiresPermission("process:operate")
    public Result<ProcessBatchSubmitVO> startBatch(@RequestBody @Valid ProcessBatchRequest req) {
        return Result.ok(validateAndSubmit(req, ProcessBatchSupport.START_CANDIDATES,
                "启动", true, op -> operationService.submitStartBatch(
                        op.accepted(), Boolean.TRUE.equals(req.debug()), op.operator())));
    }

    @Operation(summary = "批量停止 (一个 task 装 N 个 item; 仅 ACTIVE 可停止;"
            + " force 批量级统一值; reviveWatchSeconds 口径同单条 stop)")
    @PostMapping("/stop/batch")
    @RequiresPermission("process:operate")
    public Result<ProcessBatchSubmitVO> stopBatch(@RequestBody @Valid ProcessBatchRequest req) {
        // 拉起观察窗口径与单条 stop 一致: null/0/1-120 合法, 越界 30_085 (批量 UI 只发 0/20)
        if (req.reviveWatchSeconds() != null
                && (req.reviveWatchSeconds() < 0 || req.reviveWatchSeconds() > 120)) {
            throw new BusinessException(ResultCode.PROCESS_STOP_OBSERVE_SECONDS_INVALID,
                    "reviveWatchSeconds=" + req.reviveWatchSeconds()
                            + ", 仅支持缺省 (观察 20 秒)、0 (不观察) 或 1-120");
        }
        return Result.ok(validateAndSubmit(req, ProcessBatchSupport.STOP_CANDIDATES,
                "停止", false, op -> operationService.submitStopBatch(
                        op.accepted(), req.force(), req.reviveWatchSeconds(), op.operator())));
    }

    @Operation(summary = "批量重启 (一个 task 装 N 个 item; 仅 ACTIVE/READY/STOPPED/FAILED"
            + " 可重启; force 停止阶段直接 KILL, debug 调试启动)")
    @PostMapping("/restart/batch")
    @RequiresPermission("process:operate")
    public Result<ProcessBatchSubmitVO> restartBatch(@RequestBody @Valid ProcessBatchRequest req) {
        return Result.ok(validateAndSubmit(req, ProcessBatchSupport.RESTART_CANDIDATES,
                "重启", false, op -> operationService.submitRestartBatch(
                        op.accepted(), Boolean.TRUE.equals(req.debug()),
                        Boolean.TRUE.equals(req.force()), op.operator())));
    }

    @Operation(summary = "批量自动绑定 (一个 task 装 N 个 item; 仅 DRAFT/READY/UNTRACKED"
            + " 可绑定且需包含特征 — FAILED 排除防掩盖真实故障; op 内三分裁决:"
            + " 候选=1 绑定 / 候选=N 歧义 / 候选=0 未命中)")
    @PostMapping("/bind/batch")
    @RequiresPermission("process:operate")
    public Result<ProcessBatchSubmitVO> bindBatch(@RequestBody @Valid ProcessBatchRequest req) {
        return Result.ok(validateAndSubmit(req, ProcessBatchSupport.BIND_CANDIDATES,
                "绑定", true, op -> operationService.submitBindBatch(
                        op.accepted(), op.operator())));
    }

    /** 批量提交闭包 — 把已过滤的 accepted + operator 传给对应 submit 方法 */
    private interface BatchSubmitter {
        TaskVO submit(AcceptedBatch batch);
    }

    /** 已通过提交侧校验的批次 (accepted 保序去重 + operator) */
    private record AcceptedBatch(List<ProcessManaged> accepted, String operator) {
    }

    /**
     * 批量提交通用管线 (提交侧 as-of-now 校验, 冻结决策 #9):
     * <ol>
     *     <li>保序去重 (LinkedHashSet) + 单批上限 (batch-max-items, 超限整单 400)</li>
     *     <li>存在性 + 状态门 (ProcessBatchSupport 冻结矩阵): 不合格进 skipped[],
     *     不阻断提交 (剩余合法条目照常打包成 task)</li>
     *     <li>全部不合格 → 400 快速失败 (VALIDATION_ERROR + 明细汇总)</li>
     *     <li>一次 submitManual → 一个 task 装 N 个 item (模式 A)</li>
     * </ol>
     * 执行时 op 侧逐 item 新鲜重校验 (状态可能漂移), 不合格落 SKIPPED item.
     */
    private ProcessBatchSubmitVO validateAndSubmit(ProcessBatchRequest req,
                                                   Set<ProcessBusinessState> candidates,
                                                   String opLabel, boolean requirePatterns,
                                                   BatchSubmitter submitter) {
        // 1. 保序去重
        List<String> ids = new ArrayList<>(new LinkedHashSet<>(
                req.processIds() == null ? List.<String>of() : req.processIds()));
        // 2. 单批上限 (超限整单 400 — 前端"添加筛选结果"截断到 100, 此处兜直连 API)
        int max = properties.getProcess().getBatchMaxItems();
        if (ids.size() > max) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "单批最多 " + max + " 条, 当前 " + ids.size() + " 条, 请分批提交");
        }
        // 3. 存在性 + 状态门 → accepted / skipped
        Map<String, ProcessManaged> loaded = processService.listByIds(ids).stream()
                .collect(java.util.stream.Collectors.toMap(
                        ProcessManaged::getId, e -> e, (a, b) -> a, LinkedHashMap::new));
        List<ProcessManaged> accepted = new ArrayList<>(ids.size());
        List<ProcessBatchSkipVO> skipped = new ArrayList<>();
        for (String id : ids) {
            ProcessManaged pm = loaded.get(id);
            if (pm == null) {
                skipped.add(new ProcessBatchSkipVO(id, null, "记录不存在 (可能已删除)"));
                continue;
            }
            String reason = ProcessBatchSupport.gateReason(pm, candidates, opLabel, requirePatterns);
            if (reason != null) {
                skipped.add(new ProcessBatchSkipVO(id, pm.getName(), reason));
                continue;
            }
            accepted.add(pm);
        }
        // 4. 全部不合格 → 400 快速失败 (明细进 message, 前端直接展示)
        if (accepted.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "批量" + opLabel + "无可用目标 (" + ids.size() + " 条全部被跳过): "
                            + summarizeSkips(skipped));
        }
        // 5. 模式 A 提交: 一个 task 装 N 个 item
        String operator = OperatorUtils.currentUsername();
        TaskVO task = submitter.submit(new AcceptedBatch(accepted, operator));
        return new ProcessBatchSubmitVO(
                accepted.stream().map(ProcessManaged::getId).toList(), skipped, task);
    }

    /** skipped 明细摘要 (400 快速失败 message 用, 每条 "name: reason") */
    private static String summarizeSkips(List<ProcessBatchSkipVO> skipped) {
        return skipped.stream()
                .limit(5)
                .map(s -> (s.name() != null ? s.name() : s.processId()) + " (" + s.reason() + ")")
                .reduce((a, b) -> a + "; " + b)
                .map(s -> skipped.size() > 5 ? s + "; …共 " + skipped.size() + " 条" : s)
                .orElse("");
    }

    // ============== op 子项 (process_op_item, 任务详情页命令记录) ==============

    @Operation(summary = "进程纳管 op 子项列表 (按 taskId 分页, 不含 commandLog)")
    @GetMapping("/op-items")
    public Result<PageResult<ProcessOpItem>> listOpItemsByTask(@RequestParam String taskId,
                                                               PageQuery query) {
        Page<ProcessOpItem> page = processOpItemMapper.selectPage(
                query.toMybatisPage(),
                new LambdaQueryWrapper<ProcessOpItem>()
                        .select(ProcessOpItem.class, f -> !f.getColumn().equals(ItemTableConstants.COMMAND_LOG))
                        .eq(ProcessOpItem::getTaskId, taskId)
                        .orderByAsc(ProcessOpItem::getCreateTime));
        return Result.ok(PageResult.of(page));
    }

    @Operation(summary = "进程纳管 op 子项详情 (含 commandLog)")
    @GetMapping("/op-items/{itemId}")
    public Result<ProcessOpItem> getOpItem(@PathVariable String itemId) {
        ProcessOpItem item = processOpItemMapper.selectById(itemId);
        if (item == null) {
            throw new BusinessException(ResultCode.TASK_ITEM_NOT_FOUND,
                    "进程纳管子项不存在: " + itemId);
        }
        return Result.ok(item);
    }

    // ============== DTO 转换 ==============

    /**
     * Create Request → Entity (白名单复制).
     * <p>
     * matchPatterns List → JSON 字符串, 由 JsonUtils 序列化.
     */
    private static ProcessManaged toEntity(ProcessManagedCreateRequest req) {
        ProcessManaged entity = new ProcessManaged();
        entity.setHostId(req.hostId());
        entity.setAccountId(req.accountId());
        entity.setName(req.name());
        entity.setEntryMode(req.entryMode());
        entity.setDeployPath(req.deployPath());
        entity.setExecStart(req.execStart());
        entity.setExecStop(req.execStop());
        // v2.3: matchPatterns 可空 (无特征草稿) — null 不序列化, 落库 null
        entity.setMatchPatternsJson(req.matchPatterns() == null
                ? null : JsonUtils.toJson(req.matchPatterns()));
        entity.setExcludePatternsJson(req.excludePatterns() == null
                ? null : JsonUtils.toJson(req.excludePatterns()));
        entity.setCwdPattern(req.cwdPattern());
        return entity;
    }

    /**
     * Entity → VO: matchPatternsJson / listeningPortsJson 反序列化, 其他字段直接平铺.
     * <p>
     * 单查场景: labelIds / username / hostIp 各一次补齐查询后走批量组装
     * (get / create / update / confirmBind / healthCheck 用).
     */
    private ProcessManagedVO toVOFilled(ProcessManaged e) {
        return toVO(e,
                processService.mapLabelIds(List.of(e.getId())),
                hostAccountService.mapUsernamesByIds(
                        e.getAccountId() == null ? List.of() : List.of(e.getAccountId())),
                hostService.mapIpsByIds(
                        e.getHostId() == null ? List.of() : List.of(e.getHostId())));
    }

    /**
     * Entity → VO (批量场景): labelIds / username / hostIp 映射由调用方批量查好后传入, 避免 N+1.
     */
    private ProcessManagedVO toVO(ProcessManaged e, Map<String, List<String>> labelMap,
                                  Map<String, String> usernameMap, Map<String, String> hostIpMap) {
        List<String> patterns = e.getMatchPatternsJson() == null
                ? List.of()
                : JsonUtils.fromJson(e.getMatchPatternsJson(), STRING_LIST_TYPE);
        List<String> excludePatterns = e.getExcludePatternsJson() == null
                ? List.of()
                : JsonUtils.fromJson(e.getExcludePatternsJson(), STRING_LIST_TYPE);
        // listeningPorts 三态: null(未采集/未知) → VO 也 null; "[]"/"[{ip,port},...]" → 解析为列表
        // (2026-09-01 改 PortBinding: 旧数据格式 [22, 80] 反序列化失败 → 兜底 null, 前端显示"未知")
        List<PortBinding> ports = e.getListeningPortsJson() == null
                ? null
                : JsonUtils.fromJson(e.getListeningPortsJson(), PORT_BINDING_LIST_TYPE);
        return new ProcessManagedVO(
                e.getId(),
                e.getHostId(),
                e.getAccountId(),
                e.getName(),
                e.getEntryMode(),
                e.getDeployPath(),
                e.getExecStart(),
                e.getExecStop(),
                patterns,
                excludePatterns,
                e.getCwdPattern(),
                e.getBusinessState(),
                e.getMainPid(),
                e.getProcessUser(),
                e.getProcessCwd(),
                e.getProcessStartTime(),
                e.getPinnedCmdline(),
                ports,
                e.getLastMatchCount(),
                e.getLastChangeCode(),
                e.getLastChangeMessage(),
                e.getLastRestartAt(),
                e.getLastRestartCount(),
                e.getDebugRunning(),
                e.getLastHealthCheckAt(),
                labelMap.getOrDefault(e.getId(), List.of()),
                usernameMap.get(e.getAccountId()),
                hostIpMap.get(e.getHostId()),
                e.getCreateTime(),
                e.getUpdateTime()
        );
    }
}
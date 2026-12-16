package io.github.alablan.stoneplus.schedule.service.impl;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshOperation;
import io.github.alablan.stoneplus.host.ops.collecthostinfo.CollectHostInfoOperation;
import io.github.alablan.stoneplus.host.ops.getexpiretime.GetExpireTimeOperation;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryOperation;
import io.github.alablan.stoneplus.process.ops.detailcollect.ProcessDetailCollectOperation;
import io.github.alablan.stoneplus.process.ops.healthcheck.ProcessHealthCheckOperation;
import io.github.alablan.stoneplus.process.ops.restart.ProcessRestartOperation;
import io.github.alablan.stoneplus.systemd.ops.restart.SystemdRestartOperation;
import io.github.alablan.stoneplus.systemd.ops.statussync.SystemdStatusSyncOperation;
import io.github.alablan.stoneplus.schedule.dto.ScheduledTaskCreateRequest;
import io.github.alablan.stoneplus.schedule.dto.ScheduledTaskUpdateRequest;
import io.github.alablan.stoneplus.schedule.dto.ScheduledTaskVO;
import io.github.alablan.stoneplus.schedule.dto.TargetFilter;
import io.github.alablan.stoneplus.schedule.entity.ScheduledTask;
import io.github.alablan.stoneplus.schedule.mapper.ScheduledTaskMapper;
import io.github.alablan.stoneplus.schedule.service.ScheduledTaskService;
import io.github.alablan.stoneplus.schedule.service.ScheduleSyncService;
import io.github.alablan.stoneplus.ssh.core.SshOperation;
import io.github.alablan.stoneplus.ssh.core.SshOperationRegistry;
import io.github.alablan.stoneplus.task.dto.TaskVO;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.mapper.TaskMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.CronExpression;
import org.springframework.stereotype.Service;

import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 定时调度管理服务实现.
 * <p>
 * 业务校验 (op 已注册 / cron 合法 / 时区合法 / SPECIFY ids 非空) 全部在此层,
 * 不依赖 TargetFilter 紧凑构造器的兜底校验 (那是数据不变量, 反序列化异常路径会走 500).
 * <p>
 * <strong>刻意不用 {@code @Transactional}</strong>: Quartz 走 {@code JobStoreCMT}
 * (Spring 事务管理器存在时自动选型), 在有活动 Spring 事务的线程上执行 scheduler 操作会
 * 拿到被事务绑定的连接 → {@code connection closed} 直接炸 (踩坑 2026-08-19 全量回归).
 * 本类写操作都是单语句 (insert / updateById / deleteById), 无多语句一致性需求;
 * "业务写 + Quartz 同步" 的不一致 (任一步失败) 由 Job 守卫 (行缺失/disabled 忽略)
 * + 启动 reconcileAll 全量重建自愈.
 *
 * @author Yanglf
 */
@Slf4j
@Service
public class ScheduledTaskServiceImpl implements ScheduledTaskService {

    private final ScheduledTaskMapper scheduledTaskMapper;
    private final ScheduleSyncService syncService;
    private final SshOperationRegistry registry;
    private final TaskMapper taskMapper;
    private final StonePlusProperties properties;

    /** 临期模式仅 resetExpiry 可用 (bean.name() 比较, 不硬编码字面量) */
    private final ResetExpiryOperation resetExpiryOp;

    /** 探活 op — 目标语义是纳管记录, 仅 ALL / SPECIFY 合法 */
    private final ProcessHealthCheckOperation processHealthCheckOp;

    /** 重启 op — 定时重启有意义 (周期性运维), 与探活同为目标语义 */
    private final ProcessRestartOperation processRestartOp;

    /** systemd 状态同步 op — 定时探活的主手段; 目标语义是纳管记录, 仅 ALL / SPECIFY 合法 */
    private final SystemdStatusSyncOperation systemdStatusSyncOp;

    /** systemd 重启 op — 与 systemdStatusSync 同为目标语义 */
    private final SystemdRestartOperation systemdRestartOp;

    // 可调度 op 注入 (其余如 processStart/processStop 是一次性动作, 不开放定时)
    private final CheckSshOperation checkSshOp;
    private final GetExpireTimeOperation getExpireTimeOp;
    private final CollectHostInfoOperation collectHostInfoOp;

    /**
     * 可定时调度的 op 名单 — 单一真相源 (bean.name() 全取, 不硬编码字面量).
     * <p>
     * 设计取舍 (产品语义): 定时调度适合"周期性运维动作":
     * <ul>
     *     <li>账号类: checkSsh / getExpireTime / resetExpiry (周期性巡检/延期)</li>
     *     <li>主机类: collectHostInfo (周期性采集)</li>
     *     <li>进程类: processHealthCheck (探活) / processDetailCollect (扩展信息采集, V40)
     *     / processRestart (定时重启)</li>
     *     <li>systemd 类: systemdStatusSync (探活) / systemdRestart (定时重启)</li>
     * </ul>
     * processStart / processStop / systemdStart / systemdStop 是一次性动作
     * (启停一次就完事), 定时触发无意义, 且未在 ScheduleTriggerService 注册分派 →
     * 创建了也永不执行, 故从下拉 + 创建校验排除.
     */
    private final Set<String> schedulableOps;

    /**
     * 目标语义为"纳管记录"的 op (进程纳管 + systemd 纳管):
     * 仅 ALL / SPECIFY 合法, LABEL 无纳管语义 (纳管的标签是服务标签, 与主机/账号标签不同源).
     */
    private final Set<String> managedTargetOps;

    public ScheduledTaskServiceImpl(
            ScheduledTaskMapper scheduledTaskMapper,
            ScheduleSyncService syncService,
            SshOperationRegistry registry,
            TaskMapper taskMapper,
            StonePlusProperties properties,
            ResetExpiryOperation resetExpiryOp,
            ProcessHealthCheckOperation processHealthCheckOp,
            ProcessDetailCollectOperation processDetailCollectOp,
            ProcessRestartOperation processRestartOp,
            SystemdStatusSyncOperation systemdStatusSyncOp,
            SystemdRestartOperation systemdRestartOp,
            CheckSshOperation checkSshOp,
            GetExpireTimeOperation getExpireTimeOp,
            CollectHostInfoOperation collectHostInfoOp) {
        this.scheduledTaskMapper = scheduledTaskMapper;
        this.syncService = syncService;
        this.registry = registry;
        this.taskMapper = taskMapper;
        this.properties = properties;
        this.resetExpiryOp = resetExpiryOp;
        this.processHealthCheckOp = processHealthCheckOp;
        this.processRestartOp = processRestartOp;
        this.systemdStatusSyncOp = systemdStatusSyncOp;
        this.systemdRestartOp = systemdRestartOp;
        this.checkSshOp = checkSshOp;
        this.getExpireTimeOp = getExpireTimeOp;
        this.collectHostInfoOp = collectHostInfoOp;
        // 单一真相源: 全部通过 bean.name() 取, 避免与 ScheduleTriggerService 分派漂移
        this.schedulableOps = Set.of(
                checkSshOp.name(),
                getExpireTimeOp.name(),
                resetExpiryOp.name(),
                collectHostInfoOp.name(),
                processHealthCheckOp.name(),
                processDetailCollectOp.name(),
                processRestartOp.name(),
                systemdStatusSyncOp.name(),
                systemdRestartOp.name());
        this.managedTargetOps = Set.of(
                processHealthCheckOp.name(),
                processDetailCollectOp.name(),
                processRestartOp.name(),
                systemdStatusSyncOp.name(),
                systemdRestartOp.name());
    }

    @Override
    public ScheduledTaskVO create(ScheduledTaskCreateRequest req, String creator) {
        validateOpRegistered(req.opName());
        validateCron(req.cronExpression());
        validateTimezone(req.timezone());
        validateTargetFilter(req.targetFilter(), req.opName());

        ScheduledTask ent = new ScheduledTask();
        ent.setName(req.name());
        ent.setOpName(req.opName());
        ent.setTargetFilter(JsonUtils.toJson(req.targetFilter()));
        ent.setCronExpression(req.cronExpression());
        ent.setTimezone(req.timezone() != null && !req.timezone().isBlank()
                ? req.timezone()
                : properties.getTask().getSchedule().getDefaultTimezone());
        ent.setEnabled(true);
        ent.setCreator(creator);
        scheduledTaskMapper.insert(ent);

        syncService.register(ent.getId());
        log.info("[schedule] 创建调度: id={}, name={}, op={}, cron={}", ent.getId(), ent.getName(), ent.getOpName(), ent.getCronExpression());
        return detail(ent.getId());
    }

    @Override
    public ScheduledTaskVO update(String id, ScheduledTaskUpdateRequest req) {
        ScheduledTask existing = getEntity(id);
        String oldCron = existing.getCronExpression();
        String oldTimezone = existing.getTimezone();
        if (req.name() != null) existing.setName(req.name());
        if (req.targetFilter() != null) {
            validateTargetFilter(req.targetFilter(), existing.getOpName());
            existing.setTargetFilter(JsonUtils.toJson(req.targetFilter()));
        }
        if (req.cronExpression() != null) {
            validateCron(req.cronExpression());
            existing.setCronExpression(req.cronExpression());
        }
        if (req.timezone() != null) {
            validateTimezone(req.timezone());
            existing.setTimezone(req.timezone());
        }
        scheduledTaskMapper.updateById(existing);

        // 仅 cron/timezone 实际变化才 reschedule (register 幂等: 存在则 reschedule;
        // 只改 name/targetFilter 不重置 nextFireTime, 避免低频调度整体推迟一个周期)
        boolean scheduleChanged = (req.cronExpression() != null && !req.cronExpression().equals(oldCron))
                || (req.timezone() != null && !req.timezone().equals(oldTimezone));
        if (scheduleChanged) {
            syncService.register(id);
        }
        log.info("[schedule] 更新调度: id={}, name={}, scheduleChanged={}", id, existing.getName(), scheduleChanged);
        return detail(id);
    }

    @Override
    public ScheduledTaskVO detail(String id) {
        ScheduledTask ent = getEntity(id);
        return ScheduledTaskVO.from(ent, syncService.nextFireTime(id), syncService.lastFireTime(id));
    }

    @Override
    public PageResult<ScheduledTaskVO> list(PageQuery query, String name, String opName, Boolean enabled) {
        LambdaQueryWrapper<ScheduledTask> wrapper = new LambdaQueryWrapper<>();
        if (name != null && !name.isBlank()) {
            wrapper.like(ScheduledTask::getName, name);
        }
        if (opName != null && !opName.isBlank()) {
            wrapper.eq(ScheduledTask::getOpName, opName);
        }
        if (enabled != null) {
            wrapper.eq(ScheduledTask::getEnabled, enabled);
        }
        wrapper.orderByDesc(ScheduledTask::getCreateTime);
        Page<ScheduledTask> page = scheduledTaskMapper.selectPage(query.toMybatisPage(), wrapper);
        return PageResult.of(page).map(ent -> ScheduledTaskVO.from(ent,
                syncService.nextFireTime(ent.getId()), syncService.lastFireTime(ent.getId())));
    }

    @Override
    public void delete(String id) {
        getEntity(id); // 校验存在
        // 业务行先删, Quartz job 后删: 若删除行失败, job 残留但行还在 → 触发行为正确;
        // 若删 Quartz 失败, 行已删 → Job 守卫 (行不存在忽略) 兜底, 下次 reconcile 自愈
        scheduledTaskMapper.deleteById(id);
        syncService.remove(id);
        log.info("[schedule] 删除调度: id={}", id);
    }

    @Override
    public ScheduledTaskVO enable(String id) {
        ScheduledTask existing = getEntity(id);
        if (Boolean.TRUE.equals(existing.getEnabled())) {
            // 幂等: 已启用不重复 reschedule (避免 nextFireTime 被重置)
            return detail(id);
        }
        existing.setEnabled(true);
        scheduledTaskMapper.updateById(existing);
        syncService.register(id);
        log.info("[schedule] 启用调度: id={}", id);
        return detail(id);
    }

    @Override
    public ScheduledTaskVO disable(String id) {
        ScheduledTask existing = getEntity(id);
        if (Boolean.TRUE.equals(existing.getEnabled())) {
            existing.setEnabled(false);
            scheduledTaskMapper.updateById(existing);
            syncService.remove(id);
            log.info("[schedule] 停用调度: id={}", id);
        }
        // 幂等: 已停用不动 (job 本就不存在)
        return detail(id);
    }

    @Override
    public void triggerNow(String id) {
        getEntity(id); // 校验存在
        syncService.triggerNow(id);
    }

    @Override
    public PageResult<TaskVO> listTasks(String id, PageQuery query) {
        getEntity(id); // 校验存在
        LambdaQueryWrapper<Task> wrapper = new LambdaQueryWrapper<Task>()
                .eq(Task::getScheduledTaskId, id)
                .orderByDesc(Task::getCreateTime);
        Page<Task> page = taskMapper.selectPage(query.toMybatisPage(), wrapper);
        return PageResult.of(page).map(TaskVO::from);
    }

    @Override
    public List<String> operationNames() {
        // 只暴露可定时调度的 op (start/stop 一次性动作不开放)
        return List.copyOf(schedulableOps);
    }

    // ============== 私有 ==============

    private ScheduledTask getEntity(String id) {
        ScheduledTask ent = scheduledTaskMapper.selectById(id);
        if (ent == null) {
            throw new BusinessException(ResultCode.SCHEDULE_NOT_FOUND, "定时调度不存在: " + id);
        }
        return ent;
    }

    private void validateOpRegistered(String opName) {
        if (registry.find(opName).isEmpty()) {
            throw new BusinessException(ResultCode.TASK_OPERATION_NOT_FOUND,
                    "未注册的 SshOperation: " + opName + ", 可选: " + registry.names());
        }
        // 可调度白名单: 一次性动作 (processStart/processStop) 不开放定时
        if (!schedulableOps.contains(opName)) {
            throw new BusinessException(ResultCode.SCHEDULE_TARGET_INVALID,
                    "该 op 不支持定时调度 (一次性动作): " + opName
                            + ", 可选: " + operationNames());
        }
    }

    private void validateCron(String cronExpression) {
        if (!CronExpression.isValidExpression(cronExpression)) {
            throw new BusinessException(ResultCode.SCHEDULE_CRON_INVALID,
                    "非法 cron 表达式: " + cronExpression);
        }
    }

    private void validateTimezone(String timezone) {
        if (timezone == null || timezone.isBlank()) {
            return; // 走默认时区
        }
        try {
            ZoneId.of(timezone);
        } catch (Exception e) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "非法时区: " + timezone);
        }
    }

    /**
     * 校验 targetFilter 与 op 的匹配性 (数据不变量兜底, 主校验在 TargetFilter 紧凑构造器).
     * <p>
     * LABEL 模式对所有 op 合法: 账号类 op (checkSsh/getExpireTime/resetExpiry) 语义为账号标签,
     * collectHostInfo 语义为主机标签 — 由 ScheduleTargetResolver 按 op 分派.
     */
    private void validateTargetFilter(TargetFilter filter, String opName) {
        if (filter == null) {
            throw new BusinessException(ResultCode.SCHEDULE_TARGET_INVALID, "targetFilter 必填");
        }
        if (filter.mode() == TargetFilter.TargetMode.SPECIFY
                && (filter.ids() == null || filter.ids().isEmpty())) {
            throw new BusinessException(ResultCode.SCHEDULE_TARGET_INVALID, "SPECIFY 模式 ids 不能为空");
        }
        if (filter.mode() == TargetFilter.TargetMode.LABEL
                && (filter.labelIds() == null || filter.labelIds().isEmpty())) {
            throw new BusinessException(ResultCode.SCHEDULE_TARGET_INVALID, "LABEL 模式 labelIds 不能为空");
        }
        if (filter.mode() == TargetFilter.TargetMode.EXPIRING_WITHIN
                && !opName.equals(resetExpiryOp.name())) {
            throw new BusinessException(ResultCode.SCHEDULE_TARGET_INVALID,
                    "EXPIRING_WITHIN 模式仅 resetExpiry (密码延期) op 可用, 不适用于: " + opName);
        }
        if (filter.mode() == TargetFilter.TargetMode.SERVICE_REFERENCED
                && !opName.equals(checkSshOp.name())) {
            throw new BusinessException(ResultCode.SCHEDULE_TARGET_INVALID,
                    "SERVICE_REFERENCED 模式仅 checkSsh (登录校验) op 可用, 不适用于: " + opName);
        }
        // 纳管类 op (进程纳管 + systemd 纳管) 的目标 = 纳管记录 (非 host/account),
        // 标签 / 临期语义无意义 → 创建时即拦截
        if (managedTargetOps.contains(opName)
                && (filter.mode() == TargetFilter.TargetMode.LABEL
                || filter.mode() == TargetFilter.TargetMode.EXPIRING_WITHIN)) {
            throw new BusinessException(ResultCode.SCHEDULE_TARGET_INVALID,
                    "纳管类 op (" + opName + ") 仅支持 ALL / SPECIFY 目标, 不支持: "
                            + filter.mode());
        }
    }
}

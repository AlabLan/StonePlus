package io.github.alablan.stoneplus.schedule.service;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshOperation;
import io.github.alablan.stoneplus.host.ops.collecthostinfo.CollectHostInfoOperation;
import io.github.alablan.stoneplus.host.ops.getexpiretime.GetExpireTimeOperation;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryOperation;
import io.github.alablan.stoneplus.host.service.IAccountOperationService;
import io.github.alablan.stoneplus.host.service.IHostOperationService;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.ops.detailcollect.ProcessDetailCollectOperation;
import io.github.alablan.stoneplus.process.ops.healthcheck.ProcessHealthCheckOperation;
import io.github.alablan.stoneplus.process.ops.restart.ProcessRestartOperation;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.process.service.IProcessOperationService;
import io.github.alablan.stoneplus.schedule.dto.TargetFilter;
import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import io.github.alablan.stoneplus.systemd.entity.SystemdServiceState;
import io.github.alablan.stoneplus.systemd.ops.restart.SystemdRestartOperation;
import io.github.alablan.stoneplus.systemd.ops.statussync.SystemdStatusSyncOperation;
import io.github.alablan.stoneplus.systemd.service.ISystemdOperationService;
import io.github.alablan.stoneplus.systemd.service.ISystemdService;
import io.github.alablan.stoneplus.schedule.entity.ScheduledTask;
import io.github.alablan.stoneplus.schedule.mapper.ScheduledTaskMapper;
import io.github.alablan.stoneplus.ssh.core.SshOperation;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import io.github.alablan.stoneplus.task.enums.TaskTriggerType;
import io.github.alablan.stoneplus.task.service.TaskService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 定时触发服务 — Quartz Job 的唯一入口 (测试也可显式调 {@link #trigger}).
 * <p>
 * 流程 (杨总定稿):
 * <ol>
 *   <li>Job 守卫: 业务行不存在或已禁用 → log 忽略 (enabled=false 残留绝不跑)</li>
 *   <li>防重入: skipIfRunning 且最新 task ∈ {PENDING, RUNNING} → 本轮跳过</li>
 *   <li>operator = 调度创建者 (SecurityContext 已落 creator 列), 兜底 system:scheduled</li>
 *   <li>宽容解析 targets (SPECIFY 部分已删 → 跑剩下的)</li>
 *   <li>空集 → 直接落 SKIPPED 终态 (每次触发必须有可见记录); 非空 → 按 op 分派提交</li>
 *   <li>分派链路异常 → 落 FAILED 终态 (同理可见化, 不裸抛 Quartz; 2026-11-12 事故教训)</li>
 * </ol>
 * 所有定时触发都走现有 task 提交链路 (trigger_type=SCHEDULED), 不发明第二条执行通道.
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ScheduleTriggerService {

    private final ScheduledTaskMapper scheduledTaskMapper;
    private final ScheduleTargetResolver targetResolver;
    private final IAccountOperationService accountOperationService;
    private final IHostOperationService hostOperationService;
    private final TaskService taskService;
    private final StonePlusProperties properties;

    /** op 名单一真相源: 全部取 SshOperation bean 的 name(), 不硬编码字面量 */
    private final CheckSshOperation checkSshOp;
    private final GetExpireTimeOperation getExpireTimeOp;
    private final ResetExpiryOperation resetExpiryOp;
    private final CollectHostInfoOperation collectHostInfoOp;
    private final ProcessHealthCheckOperation processHealthCheckOp;
    private final ProcessDetailCollectOperation processDetailCollectOp;
    private final ProcessRestartOperation processRestartOp;

    /** 进程纳管服务 (探活目标解析 + 提交) */
    private final IProcessManagedService processManagedService;
    private final IProcessOperationService processOperationService;

    /** systemd 纳管服务 (探活/重启目标解析 + 提交) — 与进程纳管同构 */
    private final SystemdStatusSyncOperation systemdStatusSyncOp;
    private final SystemdRestartOperation systemdRestartOp;
    private final ISystemdService systemdService;
    private final ISystemdOperationService systemdOperationService;

    /**
     * 触发一次调度.
     *
     * @param scheduledTaskId 业务表主键 (JobDataMap 传入)
     */
    public void trigger(String scheduledTaskId) {
        // ① Job 守卫: 行不存在或已禁用 → 绝不触发 (不依赖启动时序, 兜底)
        ScheduledTask row = scheduledTaskMapper.selectById(scheduledTaskId);
        if (row == null) {
            log.warn("[schedule] 定时触发: 业务行不存在, 忽略: scheduledTaskId={}", scheduledTaskId);
            return;
        }
        if (!Boolean.TRUE.equals(row.getEnabled())) {
            log.info("[schedule] 定时触发: 调度已禁用, 忽略: id={}, name={}", row.getId(), row.getName());
            return;
        }

        // ② 防重入: skipIfRunning 且上一轮 task 仍在执行 → 本轮跳过 (cron 间隔 < 执行时长不堆积)
        if (properties.getTask().getSchedule().isSkipIfRunning()) {
            var latest = taskService.findLatestByScheduledTaskId(scheduledTaskId);
            if (latest.isPresent()) {
                TaskStatus st = latest.get().getStatus();
                if (st == TaskStatus.PENDING || st == TaskStatus.RUNNING) {
                    log.info("[schedule] 定时触发: 上一轮仍在执行, 本轮跳过: scheduledTaskId={}, taskId={}, status={}",
                            scheduledTaskId, latest.get().getId(), st);
                    return;
                }
            }
        }

        // ③ operator = 调度创建者, 审计可追溯到人; 兜底 system:scheduled
        String operator = row.getCreator() != null && !row.getCreator().isBlank()
                ? row.getCreator()
                : TaskTriggerType.SCHEDULED.systemOperator();

        // ④⑤ 解析 + 分派提交 — 链路内任何异常落 FAILED 可见记录, 不再裸抛给 Quartz.
        // 2026-11-12 生产事故: config_json 溢出使 submitScheduled INSERT 必败, 异常只进
        // Quartz 日志, 调度在界面上静默死亡两天无人察觉 — 兜底记录是最后防线.
        try {
            // ④ 解析 target_filter (宽容)
            TargetFilter filter = JsonUtils.fromJson(row.getTargetFilter(), TargetFilter.class);
            if (filter == null) {
                log.warn("[schedule] 定时触发: target_filter 解析失败, 落 SKIPPED 可见记录: scheduledTaskId={}", scheduledTaskId);
                taskService.submitScheduledSkipped(scheduledTaskId, row.getOpName(), operator);
                return;
            }

            // ⑤ 按 op 解析 + 分派; 空集 → SKIPPED 终态 (杨总定稿: 静默不是最优解)
            if (opNameEquals(checkSshOp, row) || opNameEquals(getExpireTimeOp, row) || opNameEquals(resetExpiryOp, row)) {
                List<HostAccount> targets = targetResolver.resolveAccountTargets(filter);
                if (targets.isEmpty()) {
                    taskService.submitScheduledSkipped(scheduledTaskId, row.getOpName(), operator);
                    return;
                }
                if (opNameEquals(checkSshOp, row)) {
                    accountOperationService.submitCheckScheduled(targets, scheduledTaskId, operator);
                } else if (opNameEquals(getExpireTimeOp, row)) {
                    accountOperationService.submitExpireScheduled(targets, scheduledTaskId, operator);
                } else {
                    accountOperationService.submitResetExpiryScheduled(targets, scheduledTaskId, operator);
                }
            } else if (opNameEquals(collectHostInfoOp, row)) {
                List<Host> targets = targetResolver.resolveHostTargets(filter);
                if (targets.isEmpty()) {
                    taskService.submitScheduledSkipped(scheduledTaskId, row.getOpName(), operator);
                    return;
                }
                hostOperationService.submitCollectScheduled(targets, scheduledTaskId, operator);
            } else if (opNameEquals(processHealthCheckOp, row) || opNameEquals(processDetailCollectOp, row)
                    || opNameEquals(processRestartOp, row)) {
                // 探活 / 扩展信息采集 / 重启: 目标是纳管记录 (非 host/account).
                // ALL=全量 ACTIVE, SPECIFY=指定纳管 IDs.
                // 只有运行中的进程有探活/采集/重启意义 → 统一按 ACTIVE 过滤.
                List<ProcessManaged> targets = resolveProcessTargets(filter);
                if (targets.isEmpty()) {
                    taskService.submitScheduledSkipped(scheduledTaskId, row.getOpName(), operator);
                    return;
                }
                if (opNameEquals(processHealthCheckOp, row)) {
                    processOperationService.submitHealthCheckScheduled(targets, scheduledTaskId, operator);
                } else if (opNameEquals(processDetailCollectOp, row)) {
                    // 扩展信息采集 (V40, 展示专用) — 与探活共用目标解析, 建议 cron 错峰
                    processOperationService.submitDetailCollectScheduled(targets, scheduledTaskId, operator);
                } else {
                    processOperationService.submitRestartScheduled(targets, scheduledTaskId, operator);
                }
            } else if (opNameEquals(systemdStatusSyncOp, row) || opNameEquals(systemdRestartOp, row)) {
                // systemd 纳管: 目标同样是纳管记录 (非 host/account), 但 ALL 语义与进程不同:
                //   statusSync → 全量纳管 (探活就是要把 UNKNOWN/过期态刷成真实态, 过滤就永远刷不出来)
                //   restart    → 仅 RUNNING (重启只对运行中服务有意义)
                boolean isSync = opNameEquals(systemdStatusSyncOp, row);
                List<SystemdService> targets = resolveSystemdTargets(filter, isSync);
                if (targets.isEmpty()) {
                    taskService.submitScheduledSkipped(scheduledTaskId, row.getOpName(), operator);
                    return;
                }
                if (isSync) {
                    systemdOperationService.submitStatusSyncScheduled(targets, scheduledTaskId, operator);
                } else {
                    systemdOperationService.submitRestartScheduled(targets, scheduledTaskId, operator);
                }
            } else {
                log.warn("[schedule] 定时触发: 未注册的 op, 忽略: opName={}, scheduledTaskId={}",
                        row.getOpName(), scheduledTaskId);
            }
        } catch (Exception e) {
            log.error("[schedule] 定时触发失败, 落 FAILED 终态: scheduledTaskId={}, opName={}",
                    scheduledTaskId, row.getOpName(), e);
            try {
                taskService.submitScheduledFailed(scheduledTaskId, row.getOpName(), operator,
                        e.getClass().getSimpleName() + ": " + e.getMessage());
            } catch (Exception recordEx) {
                // 兜底记录自身失败 (如 DB 整体不可用): 只留日志, 不掩盖原始异常语义
                log.error("[schedule] FAILED 终态记录写入失败: scheduledTaskId={}", scheduledTaskId, recordEx);
            }
        }
    }

    /**
     * systemd 纳管目标解析 (宽容).
     * <p>
     * 与 {@link #resolveProcessTargets} 的差异只在 ALL 的状态过滤上 —
     * 由 {@code includeAllStates} 开关表达, 而不是写两套几乎一样的 switch.
     *
     * @param includeAllStates true = 探活 (ALL 不过滤状态); false = 重启 (ALL 仅 RUNNING)
     */
    private List<SystemdService> resolveSystemdTargets(TargetFilter filter, boolean includeAllStates) {
        if (filter == null) {
            return List.of();
        }
        return switch (filter.mode()) {
            case ALL -> includeAllStates
                    ? systemdService.listAll()
                    : systemdService.listByState(SystemdServiceState.RUNNING);
            case SPECIFY -> systemdService.listByIds(filter.ids()).stream()
                    .filter(s -> includeAllStates || s.getServiceState() == SystemdServiceState.RUNNING)
                    .toList();
            // SERVICE_REFERENCED 仅账号类 checkSsh op 合法 (创建时已校验), 纳管类防御性空集
            case LABEL, EXPIRING_WITHIN, SERVICE_REFERENCED -> List.of();
        };
    }

    /**
     * 探活目标解析 (宽容): ALL → 全量 ACTIVE 纳管; SPECIFY → 指定纳管 (已删静默忽略);
     * LABEL / EXPIRING_WITHIN / SERVICE_REFERENCED → 空集 (创建时 Service 校验已拦截, 此处防御).
     */
    private List<ProcessManaged> resolveProcessTargets(TargetFilter filter) {
        if (filter == null) {
            return List.of();
        }
        return switch (filter.mode()) {
            case ALL -> processManagedService.listByState(ProcessBusinessState.ACTIVE);
            case SPECIFY -> processManagedService.listByIds(filter.ids()).stream()
                    .filter(p -> p.getBusinessState() == ProcessBusinessState.ACTIVE)
                    .toList();
            case LABEL, EXPIRING_WITHIN, SERVICE_REFERENCED -> List.of();
        };
    }

    private boolean opNameEquals(SshOperation<?, ?> op, ScheduledTask row) {
        return op.name().equals(row.getOpName());
    }
}

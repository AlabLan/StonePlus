package io.github.alablan.stoneplus.process.service.impl;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.ops.bind.ProcessBindBatchConfig;
import io.github.alablan.stoneplus.process.ops.bind.ProcessBindBatchOperation;
import io.github.alablan.stoneplus.process.ops.detailcollect.ProcessDetailCollectConfig;
import io.github.alablan.stoneplus.process.ops.detailcollect.ProcessDetailCollectOperation;
import io.github.alablan.stoneplus.process.ops.healthcheck.ProcessHealthCheckConfig;
import io.github.alablan.stoneplus.process.ops.healthcheck.ProcessHealthCheckOperation;
import io.github.alablan.stoneplus.process.ops.restart.ProcessRestartBatchConfig;
import io.github.alablan.stoneplus.process.ops.restart.ProcessRestartBatchOperation;
import io.github.alablan.stoneplus.process.ops.restart.ProcessRestartConfig;
import io.github.alablan.stoneplus.process.ops.restart.ProcessRestartOperation;
import io.github.alablan.stoneplus.process.ops.start.ProcessStartBatchConfig;
import io.github.alablan.stoneplus.process.ops.start.ProcessStartBatchOperation;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopBatchConfig;
import io.github.alablan.stoneplus.process.ops.stop.ProcessStopBatchOperation;
import io.github.alablan.stoneplus.process.service.IProcessOperationService;
import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import io.github.alablan.stoneplus.task.dto.TaskVO;
import io.github.alablan.stoneplus.task.enums.TaskTriggerReason;
import io.github.alablan.stoneplus.task.service.TaskService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 进程纳管操作服务实现.
 * <p>
 * <b>探活 (healthCheck) 批量化</b> (2026-09-08): 一个 task 装 N 个 item,
 * config 持 processIds 列表, Pipeline 批量解析产生 N 个 outcome.
 * <p>
 * 手动探活端点 ({@code POST /process/{id}/health-check}) 是同步路径不走本服务.
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProcessOperationServiceImpl implements IProcessOperationService {

    private final ProcessHealthCheckOperation healthCheckOp;
    private final ProcessDetailCollectOperation detailCollectOp;
    private final ProcessRestartOperation restartOp;
    private final ProcessStartBatchOperation startBatchOp;
    private final ProcessStopBatchOperation stopBatchOp;
    private final ProcessRestartBatchOperation restartBatchOp;
    private final ProcessBindBatchOperation bindBatchOp;
    private final TaskService taskService;
    private final StonePlusProperties properties;

    @Override
    public TaskVO submitHealthCheckScheduled(List<ProcessManaged> targets,
                                             String scheduledTaskId, String operator) {
        // 批量化: 一个 task 装 N 个 item
        ProcessHealthCheckConfig config = new ProcessHealthCheckConfig();
        config.setProcessIds(targets.stream().map(ProcessManaged::getId).toList());
        if (targets.size() == 1) {
            config.setProcessId(targets.get(0).getId());
        }
        Map<String, Object> attrs = new LinkedHashMap<>(2, 1.0f);
        attrs.put("trigger", TaskTriggerReason.SCHEDULED_CRON.code());
        attrs.put("targetCount", targets.size());
        String taskId = taskService.submitScheduled(
                healthCheckOp.name(), config, operator,
                targets.size(), scheduledTaskId, attrs).getId();
        log.info("[{}] 定时批量提交: 1 task / {} item, scheduledTaskId={}",
                healthCheckOp.name(), targets.size(), scheduledTaskId);
        return TaskVO.pending(taskId, targets.size());
    }

    @Override
    public TaskVO submitRestartScheduled(List<ProcessManaged> targets,
                                         String scheduledTaskId, String operator) {
        // 重启保持单纳管单 task (变更操作)
        return submitPerProcess(restartOp.name(), targets, scheduledTaskId, operator,
                pm -> {
                    ProcessRestartConfig config = new ProcessRestartConfig();
                    config.setProcessId(pm.getId());
                    return config;
                });
    }

    @Override
    public TaskVO submitDetailCollectScheduled(List<ProcessManaged> targets,
                                               String scheduledTaskId, String operator) {
        // 批量化: 一个 task 装 N 个 item (镜像 submitHealthCheckScheduled)
        ProcessDetailCollectConfig config = new ProcessDetailCollectConfig();
        config.setProcessIds(targets.stream().map(ProcessManaged::getId).toList());
        if (targets.size() == 1) {
            config.setProcessId(targets.get(0).getId());
        }
        Map<String, Object> attrs = new LinkedHashMap<>(2, 1.0f);
        attrs.put("trigger", TaskTriggerReason.SCHEDULED_CRON.code());
        attrs.put("targetCount", targets.size());
        String taskId = taskService.submitScheduled(
                detailCollectOp.name(), config, operator,
                targets.size(), scheduledTaskId, attrs).getId();
        log.info("[{}] 定时批量提交: 1 task / {} item, scheduledTaskId={}",
                detailCollectOp.name(), targets.size(), scheduledTaskId);
        return TaskVO.pending(taskId, targets.size());
    }

    /**
     * 逐纳管提交 (仅 restart 走此路径; healthCheck 已批量).
     */
    private TaskVO submitPerProcess(String opName, List<ProcessManaged> targets,
                                    String scheduledTaskId, String operator,
                                    Function<ProcessManaged, SshOperationConfig> configBuilder) {
        if (targets == null || targets.isEmpty()) {
            throw new IllegalArgumentException("定时提交目标不能为空: op=" + opName);
        }
        TaskVO last = null;
        for (ProcessManaged pm : targets) {
            SshOperationConfig config = configBuilder.apply(pm);
            Map<String, Object> attrs = new LinkedHashMap<>(2, 1.0f);
            attrs.put("trigger", TaskTriggerReason.SCHEDULED_CRON.code());
            attrs.put("processId", pm.getId());
            String taskId = taskService.submitScheduled(
                    opName, config, operator, 1, scheduledTaskId, attrs).getId();
            last = TaskVO.pending(taskId, 1);
        }
        log.info("[{}] 定时提交 {} 条 task: scheduledTaskId={}", opName, targets.size(), scheduledTaskId);
        return last;
    }

    // ============== 批量操作提交 (模式 A: 一个 task 装 N 个 item, 2026-10-27) ==============

    @Override
    public TaskVO submitStartBatch(List<ProcessManaged> accepted, boolean debug, String operator) {
        ProcessStartBatchConfig config = new ProcessStartBatchConfig();
        config.setProcessIds(idsOf(accepted));
        config.setDebug(debug);
        return submitBatch(startBatchOp.name(), config, accepted, operator);
    }

    @Override
    public TaskVO submitStopBatch(List<ProcessManaged> accepted, Boolean force,
                                  Integer reviveWatchSeconds, String operator) {
        ProcessStopBatchConfig config = new ProcessStopBatchConfig();
        config.setProcessIds(idsOf(accepted));
        config.setForce(force);
        config.setReviveWatchSeconds(reviveWatchSeconds);
        return submitBatch(stopBatchOp.name(), config, accepted, operator);
    }

    @Override
    public TaskVO submitRestartBatch(List<ProcessManaged> accepted, boolean debug,
                                     boolean force, String operator) {
        ProcessRestartBatchConfig config = new ProcessRestartBatchConfig();
        config.setProcessIds(idsOf(accepted));
        config.setDebug(debug);
        config.setForce(force);
        return submitBatch(restartBatchOp.name(), config, accepted, operator);
    }

    @Override
    public TaskVO submitBindBatch(List<ProcessManaged> accepted, String operator) {
        ProcessBindBatchConfig config = new ProcessBindBatchConfig();
        config.setProcessIds(idsOf(accepted));
        return submitBatch(bindBatchOp.name(), config, accepted, operator);
    }

    /**
     * 批量提交通用尾部 (对齐 {@link #submitHealthCheckScheduled} 的模式 A):
     * 一次 {@code submitManual} + config 持 List → 一个 task 装 N 个 item;
     * 任务级超时走 {@code batch-timeout-seconds} (大批量最坏组合留余量);
     * trigger 复用 MANUAL_PROCESS_OP (单/批/全统一, 枚举注释明确"单/批/全入口共用").
     */
    private TaskVO submitBatch(String opName, SshOperationConfig config,
                               List<ProcessManaged> accepted, String operator) {
        if (accepted == null || accepted.isEmpty()) {
            throw new IllegalArgumentException("批量提交目标不能为空: op=" + opName);
        }
        Map<String, Object> attrs = new LinkedHashMap<>(2, 1.0f);
        attrs.put("trigger", TaskTriggerReason.MANUAL_PROCESS_OP.code());
        attrs.put("targetCount", accepted.size());
        String taskId = taskService.submitManual(
                opName, config, operator, accepted.size(), attrs,
                properties.getProcess().getBatchTimeoutSeconds()).getId();
        log.info("[{}] 批量提交: 1 task / {} item, operator={}",
                opName, accepted.size(), operator);
        return TaskVO.pending(taskId, accepted.size());
    }

    private static List<String> idsOf(List<ProcessManaged> accepted) {
        return accepted.stream().map(ProcessManaged::getId).toList();
    }
}

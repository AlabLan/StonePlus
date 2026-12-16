package io.github.alablan.stoneplus.systemd.service.impl;

import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import io.github.alablan.stoneplus.systemd.ops.restart.SystemdRestartConfig;
import io.github.alablan.stoneplus.systemd.ops.restart.SystemdRestartOperation;
import io.github.alablan.stoneplus.systemd.ops.statussync.SystemdStatusSyncConfig;
import io.github.alablan.stoneplus.systemd.ops.statussync.SystemdStatusSyncOperation;
import io.github.alablan.stoneplus.systemd.service.ISystemdOperationService;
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
 * systemd 纳管定时操作提交实现.
 * <p>
 * <b>探活 (statusSync) 批量化</b> (2026-09-08): 一个 task 装 N 个 item,
 * config 持 serviceIds 列表, Pipeline 批量解析产生 N 个 outcome.
 * 同主机多 unit 的纳管 identity 相同但 targetId 不同, Pipeline 各自一条 SSH 连接
 * (连接复用收益由后续 systemctl show unit1 unit2 优化获取, 本期不动).
 * <p>
 * <b>重启 (restart) 保持单任务粒度</b>: 变更类操作需单条重试/单条取消的语义,
 * 且单次执行 40s+, 批量化无收益反增风险.
 * <p>
 * 手动探活端点 ({@code POST /systemd/{id}/status-sync}) 是同步路径不走本服务.
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SystemdOperationServiceImpl implements ISystemdOperationService {

    private final SystemdStatusSyncOperation statusSyncOp;
    private final SystemdRestartOperation restartOp;
    private final TaskService taskService;

    @Override
    public TaskVO submitStatusSyncScheduled(List<SystemdService> targets,
                                            String scheduledTaskId, String operator) {
        // 批量化: 一个 task 装 N 个 item (config 持 serviceIds 列表)
        SystemdStatusSyncConfig config = new SystemdStatusSyncConfig();
        config.setServiceIds(targets.stream().map(SystemdService::getId).toList());
        // 兼容性: 同时设单值, 旧 ResultHandler 读 config.getServiceId() 时也不丢
        // (批量 ResultHandler 优先 outcome.targetId, 单值仅兜底)
        if (targets.size() == 1) {
            config.setServiceId(targets.get(0).getId());
        }
        Map<String, Object> attrs = new LinkedHashMap<>(2, 1.0f);
        attrs.put("trigger", TaskTriggerReason.SCHEDULED_CRON.code());
        attrs.put("targetCount", targets.size());
        String taskId = taskService.submitScheduled(
                statusSyncOp.name(), config, operator,
                targets.size(), scheduledTaskId, attrs).getId();
        log.info("[{}] 定时批量提交: 1 task / {} item, scheduledTaskId={}",
                statusSyncOp.name(), targets.size(), scheduledTaskId);
        return TaskVO.pending(taskId, targets.size());
    }

    @Override
    public TaskVO submitRestartScheduled(List<SystemdService> targets,
                                         String scheduledTaskId, String operator) {
        // 重启保持单纳管单 task (变更操作, 单条重试/取消语义)
        return submitPerService(restartOp.name(), targets, scheduledTaskId, operator,
                svc -> {
                    SystemdRestartConfig config = new SystemdRestartConfig();
                    config.setServiceId(svc.getId());
                    return config;
                });
    }

    /**
     * 逐纳管提交 (仅 restart 走此路径; statusSync 已批量):
     * 每条纳管一个独立 task, 便于单独重试、单独审计命令日志.
     */
    private TaskVO submitPerService(String opName, List<SystemdService> targets,
                                    String scheduledTaskId, String operator,
                                    Function<SystemdService, SshOperationConfig> configBuilder) {
        if (targets == null || targets.isEmpty()) {
            // 调度侧已处理空集 → SKIPPED; 此处防御 (理论不会发生)
            throw new IllegalArgumentException("定时提交目标不能为空: op=" + opName);
        }
        TaskVO last = null;
        for (SystemdService svc : targets) {
            SshOperationConfig config = configBuilder.apply(svc);
            Map<String, Object> attrs = new LinkedHashMap<>(2, 1.0f);
            attrs.put("trigger", TaskTriggerReason.SCHEDULED_CRON.code());
            attrs.put("serviceId", svc.getId());
            String taskId = taskService.submitScheduled(
                    opName, config, operator, 1, scheduledTaskId, attrs).getId();
            last = TaskVO.pending(taskId, 1);
        }
        log.info("[{}] 定时提交 {} 条 task: scheduledTaskId={}", opName, targets.size(), scheduledTaskId);
        return last;
    }
}


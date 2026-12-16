package io.github.alablan.stoneplus.systemd.service;

import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import io.github.alablan.stoneplus.task.dto.TaskVO;

import java.util.List;

/**
 * systemd 纳管定时操作提交服务 (镜像 {@code IProcessOperationService}).
 * <p>
 * 只负责"定时触发时的提交", 目标解析在 {@code ScheduleTriggerService} 侧完成 —
 * 与进程纳管保持同样的职责切分, 便于两域互相对照.
 *
 * <h2>每纳管一条独立 task</h2>
 * 与进程纳管同构: 一个 {@code systemd_service} 一条 task (一连接一结果, 审计清晰).
 * 10 个服务 → 10 条 task, 而不是一条大 task 打散成 10 个子项.
 *
 * <h2>只开放两个 op 给定时</h2>
 * <ul>
 *     <li>{@code systemdStatusSync} — 探活, 定时刷新状态的<strong>主手段</strong></li>
 *     <li>{@code systemdRestart} — 定时重启, 周期性运维有意义</li>
 * </ul>
 * start / stop 是一次性动作, 不开放定时 (与既有 {@code schedulableOps} 白名单
 * 对 processStart / processStop 的处理一致).
 *
 * @author Yanglf
 */
public interface ISystemdOperationService {

    /**
     * 定时提交探活任务 (trigger_type=SCHEDULED), 每纳管一条 task.
     * <p>
     * 目标语义: <strong>ALL = 全量纳管, 不过滤状态</strong> — 这是与进程纳管探活
     * (ALL = 仅 ACTIVE) 的关键差异. 探活的目的就是把 UNKNOWN / 过期状态刷成真实态,
     * 若按状态过滤, 那些"从没同步成功过"的服务将永远刷不出来.
     *
     * @param targets         调度侧已宽容解析的纳管记录
     * @param scheduledTaskId 调度 ID
     * @param operator        触发操作者
     */
    TaskVO submitStatusSyncScheduled(List<SystemdService> targets, String scheduledTaskId, String operator);

    /**
     * 定时提交重启任务 (trigger_type=SCHEDULED), 每纳管一条 task.
     * <p>
     * 目标语义: <strong>ALL = 仅 RUNNING</strong> — 重启只对运行中的服务有意义,
     * 这条与进程纳管重启 (ALL = 仅 ACTIVE) 对齐. 没在跑的服务谈"重启"没有意义.
     *
     * @param targets         调度侧已宽容解析的 RUNNING 纳管记录
     * @param scheduledTaskId 调度 ID
     * @param operator        触发操作者
     */
    TaskVO submitRestartScheduled(List<SystemdService> targets, String scheduledTaskId, String operator);
}

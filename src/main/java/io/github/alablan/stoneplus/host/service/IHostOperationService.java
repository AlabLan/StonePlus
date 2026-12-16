package io.github.alablan.stoneplus.host.service;

import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.task.dto.TaskVO;
import io.github.alablan.stoneplus.task.enums.TaskTriggerReason;

import java.util.List;

/**
 * 主机运维操作服务 - SSH Operation 的业务包装层.
 * <p>
 * 入口只有 {@code submitCollect(hostIds, labelIds, overrideAccountId, hostStatusFilter, reason)} 一个异步方法.
 * <ul>
 *   <li>{@code hostIds == null / empty} 且 {@code labelIds == null / empty} → 全集 (按 {@code hostStatusFilter} 过滤, 默认 UNVERIFIED+FAILED 排除 DISABLED)</li>
 *   <li>{@code labelIds} 非空 → 按主机标签选目标 (OR 语义), 与 {@code hostIds} 取<b>并集</b></li>
 *   <li>{@code hostIds.size() == 1}     → 单条 ({@code overrideAccountId} 仅在此时生效, 指定账号)</li>
 *   <li>{@code hostIds.size() >  1}     → 批量 (忽略 {@code overrideAccountId}, 自动按 privilege 降序选)</li>
 * </ul>
 * 全部走 task 系统异步提交, 立即返回 {@link TaskVO#pending}.
 *
 * @author Yanglf
 */
public interface IHostOperationService {

    /**
     * 提交 collectHostInfo 任务.
     *
     * @param hostIds          主机 ID 列表; null/empty = 无显式目标 (走标签或全集)
     * @param labelIds         主机标签 ID 列表; 非空 = 按标签选目标, 与 hostIds 取并集; null/empty = 不参与
     * @param overrideAccountId 单台覆盖时指定的账号 ID; 仅 {@code hostIds.size() == 1} 时生效
     * @param hostStatusFilter 全集模式下的 host.status 单值过滤; null = op 默认 (UNVERIFIED+FAILED 排除 DISABLED).
     *                         <b>仅当等于 {@link HostStatus#VERIFIED} 时扩展为"含 VERIFIED"全集</b>; 其他值与 null 等价.
     * @param reason           触发原因
     */
    TaskVO submitCollect(List<String> hostIds, List<String> labelIds, String overrideAccountId,
                         HostStatus hostStatusFilter, TaskTriggerReason reason);

    // ============== 定时调度专用 (targets 已由调度侧宽容解析, 不再走三态入口) ==============

    /**
     * 定时提交 collectHostInfo 任务 (trigger_type=SCHEDULED).
     *
     * @param targets         调度侧已解析的目标主机 (宽容: SPECIFY 部分已删已过滤; 不做存在性/DISABLED 拦截)
     * @param scheduledTaskId 调度 ID (写入 task.scheduled_task_id 供历史反查)
     * @param operator        触发操作者 (调度创建者, 审计可追溯到人)
     */
    TaskVO submitCollectScheduled(List<Host> targets, String scheduledTaskId, String operator);
}

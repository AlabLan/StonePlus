package io.github.alablan.stoneplus.process.service;

import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.task.dto.TaskVO;

import java.util.List;

/**
 * 进程纳管操作服务 — SSH Operation 的业务包装层 (对齐 {@code IAccountOperationService}).
 * <p>
 * 定时调度支持: 探活 (processHealthCheck) + 重启 (processRestart) — 两者是
 * 周期性运维动作, 有定时意义; 启动/停止是一次性动作, 不开放定时调度
 * (白名单校验在 {@code ScheduledTaskServiceImpl}).
 * <p>
 * 调度触发时由调度侧宽容解析目标纳管, 本服务遍历提交<strong>每纳管一个独立 task</strong>.
 * <p>
 * 为什么每纳管一个 task 而非一 task 多目标: 目标是纳管记录而非主机,
 * 同一主机同一账号可纳管多个进程 → 若用 identity→processId 映射会有 key 冲突;
 * 单 processId config 与 start/stop/restart 完全同构, 审计粒度最细
 * (每纳管一条 process_op_item), 一次调度 N 个纳管 = N 条 task, 由 task 框架有界队列承担.
 *
 * @author Yanglf
 */
public interface IProcessOperationService {

    /**
     * 定时提交探活任务 (trigger_type=SCHEDULED), 每纳管一条 task.
     *
     * @param targets         调度侧已宽容解析的纳管 (ALL=全量 ACTIVE, SPECIFY=显式指定)
     * @param scheduledTaskId 调度 ID (写入 task.scheduled_task_id 供历史反查)
     * @param operator        触发操作者 (调度创建者, 审计可追溯到人)
     */
    TaskVO submitHealthCheckScheduled(List<ProcessManaged> targets, String scheduledTaskId, String operator);

    /**
     * 定时提交重启任务 (trigger_type=SCHEDULED), 每纳管一条 task.
     * <p>
     * 与探活同构: 目标为 ACTIVE 纳管 (只有运行中的进程有"重启"意义, 调度侧按 ACTIVE 过滤),
     * 每个纳管独立一条 processRestart task (stop + start 复合).
     *
     * @param targets         调度侧已宽容解析的 ACTIVE 纳管
     * @param scheduledTaskId 调度 ID
     * @param operator        触发操作者
     */
    TaskVO submitRestartScheduled(List<ProcessManaged> targets, String scheduledTaskId, String operator);

    /**
     * 定时提交扩展信息采集任务 (processDetailCollect, trigger_type=SCHEDULED) —
     * 镜像 {@link #submitHealthCheckScheduled} 的批量化: 一个 task 装 N 个 item,
     * config 持 processIds 列表 (2026-11-28).
     * <p>
     * 目标语义与探活一致: 只有 ACTIVE 纳管有 PID 可采 (调度侧按 ACTIVE 过滤);
     * 建议与探活的 cron 错峰 — 两个 op 都走 Pipeline 双反压, 错峰的意义是探活判定
     * 优先拿连接 + DB 写入峰值错开.
     *
     * @param targets         调度侧已宽容解析的 ACTIVE 纳管
     * @param scheduledTaskId 调度 ID
     * @param operator        触发操作者
     */
    TaskVO submitDetailCollectScheduled(List<ProcessManaged> targets, String scheduledTaskId, String operator);

    // ============== 批量操作提交 (模式 A: 一个 task 装 N 个 item, 2026-10-27) ==============

    /**
     * 提交批量启动 (processStartBatch) — 一次 {@code submitManual}, config 持
     * processIds 列表, 产生 <strong>一个 task</strong> (N 个 item).
     * <p>
     * 与 {@link #submitRestartScheduled} 的"每纳管一条 task"刻意不同: 批量是
     * 手动入口 (MANUAL_PROCESS_OP), 任务级超时走 {@code batch-timeout-seconds};
     * 定时重启保持单纳管单 task 不动 (Quartz 场景, 别顺手"统一").
     *
     * @param accepted 提交侧状态门已过滤的候选纳管 (非空)
     * @param debug    调试启动 (批量级统一布尔)
     * @param operator 触发操作者
     */
    TaskVO submitStartBatch(List<ProcessManaged> accepted, boolean debug, String operator);

    /**
     * 提交批量停止 (processStopBatch) — 模式 A, 参数语义同 {@link #submitStartBatch}.
     *
     * @param reviveWatchSeconds 拉起观察窗秒数 (null=缺省 20s / 0=不观察 / 1-120=自定义;
     *                       批量 UI 只发 0 或 20)
     */
    TaskVO submitStopBatch(List<ProcessManaged> accepted, Boolean force,
                           Integer reviveWatchSeconds, String operator);

    /**
     * 提交批量重启 (processRestartBatch) — 模式 A, 参数语义同 {@link #submitStartBatch}.
     */
    TaskVO submitRestartBatch(List<ProcessManaged> accepted, boolean debug,
                              boolean force, String operator);

    /**
     * 提交批量绑定 (processBindBatch) — 模式 A; op 内逐 item 三分裁决
     * (候选=1 绑定 / 候选=N 歧义 / 候选=0 未命中).
     */
    TaskVO submitBindBatch(List<ProcessManaged> accepted, String operator);
}

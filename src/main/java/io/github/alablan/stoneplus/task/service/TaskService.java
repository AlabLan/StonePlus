package io.github.alablan.stoneplus.task.service;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import io.github.alablan.stoneplus.task.dto.SubmitTaskRequest;
import io.github.alablan.stoneplus.task.dto.TaskDetailVO;
import io.github.alablan.stoneplus.task.dto.TaskVO;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.enums.TaskStatus;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 通用任务服务接口.
 *
 * @author Yanglf
 */
public interface TaskService {

    /** 通用提交入口 (HTTP / 内部调用共用) */
    Task submit(SubmitTaskRequest req);

    /** 业务事件触发专用 (trigger_type='EVENT', operator 默认 'system:event') */
    Task submitEvent(String opName, SshOperationConfig config, Map<String, Object> attributes);

    /** 用户手动触发专用 (trigger_type='MANUAL', operator 必填) */
    Task submitManual(String opName, SshOperationConfig config, String operator,
                      int totalCount, Map<String, Object> attributes);

    /**
     * 手动触发 + 显式任务级超时 (2026-09-11 扩展).
     * <p>
     * 账号类批量 op 用: 提交侧按目标规模派生 timeout_sec (JSch 单目标硬上限 × 波数 + 余量),
     * 不再裸奔 OperationContext 默认 5 分钟 — 大批量任务的死线随规模伸缩.
     *
     * @param timeoutSec 任务级超时秒数; null 走默认 5 分钟
     */
    Task submitManual(String opName, SshOperationConfig config, String operator,
                      int totalCount, Map<String, Object> attributes, Integer timeoutSec);

    /**
     * 定时调度触发专用 (trigger_type='SCHEDULED', scheduledTaskId 必填).
     * <p>
     * operator 由调度侧决定 (调度创建者, 兜底 system:scheduled); scheduledTaskId
     * 写入 task.scheduled_task_id 供执行历史反查.
     */
    Task submitScheduled(String opName, SshOperationConfig config, String operator,
                         int totalCount, String scheduledTaskId, Map<String, Object> attributes);

    /** 定时调度 + 显式任务级超时 (语义同 {@link #submitManual(String, SshOperationConfig, String, int, Map, Integer)}) */
    Task submitScheduled(String opName, SshOperationConfig config, String operator,
                         int totalCount, String scheduledTaskId, Map<String, Object> attributes,
                         Integer timeoutSec);

    /**
     * 定时调度空集时直接落终态 SKIPPED 行 (total_count=0, 不进 Worker).
     * <p>
     * 杨总定稿: "静默不是最优解", 每次触发必须有可见记录. SKIPPED 非 PENDING,
     * findPending 不捞, 无需额外 SQL.
     */
    Task submitScheduledSkipped(String scheduledTaskId, String opName, String operator);

    /**
     * 定时调度提交失败时直接落终态 FAILED 行 (total_count=0, 不进 Worker).
     * <p>
     * 与 {@link #submitScheduledSkipped} 同一设计原则: 每次触发必须有可见记录.
     * 2026-11-12 生产事故: task.config_json 溢出使 INSERT 必败, 异常只进 Quartz
     * 日志, 调度在界面上"静默死亡"两天无人察觉 — 此方法是该类失败的兜底可见化.
     *
     * @param errorSummary 失败原因摘要 (超长自动截断, 防御 error_message TEXT 上限)
     */
    Task submitScheduledFailed(String scheduledTaskId, String opName, String operator,
                               String errorSummary);

    /** 重试 FAILED 任务: 新建一条 task, config_json 复用, retry_count + 1 */
    Task retry(String taskId, String operator);

    Task getById(String id);

    TaskDetailVO getDetail(String id);

    PageResult<Task> list(PageQuery query, String opName, TaskStatus status);

    /**
     * 按 (op_name, target_id) 反查最近一次任务。
     * <p>
     * 业务场景: 账号详情页想展示 "该账号最近一次被哪个 checkSsh 任务覆盖"。
     * <ul>
     *   <li>target_id 留空 / 不存在 → 返回 {@link Optional#empty()}</li>
     *   <li>op_name 不匹配 (例如查 collectHostInfo 但 target_id 来自 checkSsh 任务) → 返回 empty</li>
     * </ul>
     */
    Optional<TaskVO> findLatestTaskByTarget(String opName, String targetId);

    /** 按 scheduled_task_id 反查最近一次执行任务 (定时调度历史 + 防重入 skipIfRunning 判定用) */
    Optional<Task> findLatestByScheduledTaskId(String id);

    void cancel(String id);

    // ============== Worker 内部使用 ==============

    /** Worker 内部: 原子抢锁 + 标记 RUNNING. {@code startedAt} 走 UTC 字面量写入. */
    boolean claimRunning(String taskId, Instant startedAt);

    /**
     * Worker 内部: 标记最终状态 (SUCCESS/PARTIAL/FAILED/CANCELLED).
     * finished_at 从 {@code task.getFinishedAt()} 取 (UTC, Worker 端 {@code Instant.now()} 写入).
     */
    void markFinished(Task task);

    /** Worker 内部: 拉取 PENDING 任务列表 (按 created_at 升序, FIFO) */
    List<Task> findPending(int limit);
}
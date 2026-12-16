package io.github.alablan.stoneplus.task.service.impl;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import io.github.alablan.stoneplus.ssh.core.SshOperationRegistry;
import io.github.alablan.stoneplus.task.dto.SubmitTaskRequest;
import io.github.alablan.stoneplus.task.dto.TaskDetailVO;
import io.github.alablan.stoneplus.task.dto.TaskVO;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import io.github.alablan.stoneplus.task.enums.TaskTriggerReason;
import io.github.alablan.stoneplus.task.enums.TaskTriggerType;
import io.github.alablan.stoneplus.task.mapper.AccountCheckItemMapper;
import io.github.alablan.stoneplus.task.mapper.HostCollectItemMapper;
import io.github.alablan.stoneplus.task.mapper.TaskMapper;
import io.github.alablan.stoneplus.task.service.TaskService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 通用任务服务实现.
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaskServiceImpl implements TaskService {

    private final TaskMapper taskMapper;
    private final AccountCheckItemMapper accountCheckItemMapper;
    private final HostCollectItemMapper hostCollectItemMapper;
    private final SshOperationRegistry registry;
    /** 运行预估贡献者 (可选 bean, @Autowired(required=false) 语义 — 无进程域实现时预估为 null) */
    @Autowired(required = false)
    @SuppressWarnings("SpringJavaInjectionPointsAutowiringInspection")
    private io.github.alablan.stoneplus.task.estimate.TaskEstimateContributor estimateContributor;

    // ============== 提交 ==============

    @Override
    @Transactional
    public Task submit(SubmitTaskRequest req) {
        if (req.getOpName() == null || req.getOpName().isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "opName 必填");
        }
        if (req.getConfig() == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "config 必填");
        }
        if (req.getTriggerType() == TaskTriggerType.MANUAL
                && (req.getOperator() == null || req.getOperator().isBlank())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "MANUAL 类型 operator 必填");
        }

        // 校验 op 已注册 (提前给友好错误)
        if (registry.find(req.getOpName()).isEmpty()) {
            throw new BusinessException(ResultCode.TASK_OPERATION_NOT_FOUND,
                    "未注册的 SshOperation: " + req.getOpName()
                            + ", 可选: " + registry.names());
        }

        Task task = new Task();
        task.setOpName(req.getOpName());
        task.setStatus(TaskStatus.PENDING);
        task.setConfigJson(serializeConfigWithType(req.getOpName(), req.getConfig()));
        task.setTriggerType(req.getTriggerType() != null ? req.getTriggerType() : TaskTriggerType.MANUAL);
        task.setOperator(req.getOperator() != null && !req.getOperator().isBlank()
                ? req.getOperator()
                : task.getTriggerType().systemOperator());
        task.setTotalCount(req.getTotalCount() != null ? req.getTotalCount() : 0);
        task.setMaxRetry(req.getMaxRetry() != null ? req.getMaxRetry() : 0);
        task.setTimeoutSec(req.getTimeoutSec());
        task.setScheduledTaskId(req.getScheduledTaskId());
        // triggerReason 从 attributes 中提取 (key="trigger")
        if (req.getAttributes() != null && req.getAttributes().containsKey("trigger")) {
            task.setTriggerReason(String.valueOf(req.getAttributes().get("trigger")));
        }

        taskMapper.insert(task);
        log.info("[{}] 提交任务: id={}, trigger={}, operator={}",
                req.getOpName(), task.getId(), task.getTriggerType(), task.getOperator());
        return task;
    }

    @Override
    public Task submitEvent(String opName, SshOperationConfig config,
                            Map<String, Object> attributes) {
        return submit(SubmitTaskRequest.builder()
                .opName(opName)
                .config(config)
                .triggerType(TaskTriggerType.EVENT)
                .operator(TaskTriggerType.EVENT.systemOperator())
                .attributes(attributes)
                .build());
    }

    @Override
    public Task submitManual(String opName, SshOperationConfig config,
                             String operator, int totalCount, Map<String, Object> attributes) {
        return submitManual(opName, config, operator, totalCount, attributes, null);
    }

    @Override
    public Task submitManual(String opName, SshOperationConfig config,
                             String operator, int totalCount, Map<String, Object> attributes,
                             Integer timeoutSec) {
        return submit(SubmitTaskRequest.builder()
                .opName(opName)
                .config(config)
                .triggerType(TaskTriggerType.MANUAL)
                .operator(operator)
                .totalCount(totalCount)
                .attributes(attributes)
                .timeoutSec(timeoutSec)
                .build());
    }

    @Override
    public Task submitScheduled(String opName, SshOperationConfig config, String operator,
                                int totalCount, String scheduledTaskId, Map<String, Object> attributes) {
        return submitScheduled(opName, config, operator, totalCount, scheduledTaskId, attributes, null);
    }

    @Override
    public Task submitScheduled(String opName, SshOperationConfig config, String operator,
                                int totalCount, String scheduledTaskId, Map<String, Object> attributes,
                                Integer timeoutSec) {
        return submit(SubmitTaskRequest.builder()
                .opName(opName)
                .config(config)
                .triggerType(TaskTriggerType.SCHEDULED)
                .operator(operator)
                .totalCount(totalCount)
                .scheduledTaskId(scheduledTaskId)
                .attributes(attributes)
                .timeoutSec(timeoutSec)
                .build());
    }

    @Override
    @Transactional
    public Task submitScheduledSkipped(String scheduledTaskId, String opName, String operator) {
        Task task = new Task();
        task.setOpName(opName);
        task.setStatus(TaskStatus.SKIPPED);
        task.setTriggerType(TaskTriggerType.SCHEDULED);
        task.setTriggerReason(TaskTriggerReason.SCHEDULED_CRON.code());
        task.setOperator(operator);
        task.setScheduledTaskId(scheduledTaskId);
        // config_json 列 NOT NULL: SKIPPED 行不进 Worker (findPending 只捞 PENDING), 填占位即可
        task.setConfigJson("{}");
        task.setTotalCount(0);
        task.setSuccessCount(0);
        task.setFailedCount(0);
        task.setSkippedCount(0);
        task.setFinishedAt(Instant.now());
        taskMapper.insert(task);
        log.info("[{}] 定时触发空集, 落 SKIPPED 终态: scheduledTaskId={}, taskId={}",
                opName, scheduledTaskId, task.getId());
        return task;
    }

    @Override
    public Task submitScheduledFailed(String scheduledTaskId, String opName, String operator,
                                        String errorSummary) {
        Task task = new Task();
        task.setOpName(opName);
        task.setStatus(TaskStatus.FAILED);
        task.setTriggerType(TaskTriggerType.SCHEDULED);
        task.setTriggerReason(TaskTriggerReason.SCHEDULED_CRON.code());
        task.setOperator(operator);
        task.setScheduledTaskId(scheduledTaskId);
        // config_json 列 NOT NULL: FAILED 行不进 Worker (findPending 只捞 PENDING), 填占位即可
        task.setConfigJson("{}");
        task.setTotalCount(0);
        task.setSuccessCount(0);
        task.setFailedCount(0);
        task.setSkippedCount(0);
        // 兜底记录自身必须写得进去: 异常摘要截断, 防 error_message (TEXT) 二次溢出
        task.setErrorMessage(summarize(errorSummary));
        task.setFinishedAt(Instant.now());
        taskMapper.insert(task);
        log.error("[{}] 定时触发提交失败, 落 FAILED 终态: scheduledTaskId={}, taskId={}, error={}",
                opName, scheduledTaskId, task.getId(), task.getErrorMessage());
        return task;
    }

    /** 异常摘要截断 (error_message 为 TEXT 64KB, 取 500 字符上限足够定位) */
    private static String summarize(String errorSummary) {
        if (errorSummary == null) {
            return null;
        }
        String trimmed = errorSummary.strip();
        return trimmed.length() <= 500 ? trimmed : trimmed.substring(0, 500);
    }

    /**
     * 序列化 config 时强制注入 {@code @type} 字段, 与 {@code SshExecuteController} 同款.
     * <p>
     * 这样 Worker 端反序列化时 Jackson 能正确选到 config 子类 (SshOperationConfig
     * 基类声明了 {@code @JsonTypeInfo(use=NAME, property="@type")}).
     */
    private String serializeConfigWithType(String opName, SshOperationConfig config) {
        Map<String, Object> payload = JsonUtils.fromJson(
                JsonUtils.toJson(config),
                new TypeReference<Map<String, Object>>() {});
        if (payload == null) {
            payload = new LinkedHashMap<>();
        }
        payload.put("@type", opName);
        return JsonUtils.toJson(payload);
    }

    // ============== 重试 ==============

    @Override
    @Transactional
    public Task retry(String taskId, String operator) {
        Task original = getById(taskId);
        if (original.getStatus() != TaskStatus.FAILED) {
            throw new BusinessException(ResultCode.TASK_NOT_RETRYABLE,
                    "任务状态非 FAILED, 不可重试: status=" + original.getStatus());
        }
        if (original.getMaxRetry() != null && original.getMaxRetry() > 0
                && original.getRetryCount() != null
                && original.getRetryCount() >= original.getMaxRetry()) {
            throw new BusinessException(ResultCode.TASK_NOT_RETRYABLE,
                    "已达最大重试次数: retry_count=" + original.getRetryCount()
                            + ", max_retry=" + original.getMaxRetry());
        }
        // op 自声明的可重试性 (SPEC_CHANGE_PASSWORD D11): changePassword 的 config 里带着当次要设置的
        // 新密码, 而 retry 是"原样复制 configJson" ⇒ 重试 = 把旧密码再设一遍, 用户以为在重试失败的那次,
        // 实际把后来手工改成的密码又回滚了. 判定经 Registry 反查 op.retryable(), 不在 task 层硬编码 op 名.
        registry.find(original.getOpName())
                .filter(op -> !op.retryable())
                .ifPresent(op -> {
                    throw new BusinessException(ResultCode.TASK_NOT_RETRYABLE,
                            "作业 " + op.name() + " 不支持重试: 其配置携带本次操作的具体凭据, "
                                    + "重跑等于把当时的旧值再执行一遍 (请修改后重新发起)");
                });

        // 注意: maxRetry<=0 表示<b>不限制</b>次数而非禁止重试 (2026-09-17 复核), 因此上面的
        // "禁止重试"必须来自 op 声明, 不能靠 max_retry 表达.

        Task retried = new Task();
        retried.setOpName(original.getOpName());
        retried.setStatus(TaskStatus.PENDING);
        retried.setConfigJson(original.getConfigJson());
        retried.setTriggerType(TaskTriggerType.MANUAL);
        retried.setTriggerReason(original.getTriggerReason());
        retried.setOperator(operator);
        retried.setTotalCount(original.getTotalCount());
        retried.setMaxRetry(original.getMaxRetry());
        retried.setRetryCount((original.getRetryCount() != null ? original.getRetryCount() : 0) + 1);
        retried.setTimeoutSec(original.getTimeoutSec());
        taskMapper.insert(retried);
        log.info("[{}] 重试任务: original_id={}, new_id={}, retry_count={}",
                original.getOpName(), taskId, retried.getId(), retried.getRetryCount());
        return retried;
    }

    // ============== 查询 ==============

    @Override
    public Task getById(String id) {
        Task task = taskMapper.selectById(id);
        if (task == null) {
            throw new BusinessException(ResultCode.TASK_NOT_FOUND, "任务不存在: " + id);
        }
        return task;
    }

    @Override
    public TaskDetailVO getDetail(String id) {
        Task task = getById(id);
        TaskDetailVO vo = TaskDetailVO.of(task);
        // 运行预估 (2026-11-27): 仅运行中任务且存在贡献者时填充 —
        // SPI 现算 (读 configJson + yml 实际配置), 不存表, 配置改值旧任务重开也是新口径
        if ((task.getStatus() == TaskStatus.PENDING || task.getStatus() == TaskStatus.RUNNING)
                && estimateContributor != null) {
            vo.setEstimate(estimateContributor.estimate(task.getOpName(), task.getConfigJson()));
        }
        return vo;
    }

    @Override
    public PageResult<Task> list(PageQuery query, String opName, TaskStatus status) {
        Page<Task> page = query.toMybatisPage();
        LambdaQueryWrapper<Task> wrapper = new LambdaQueryWrapper<>();
        if (opName != null && !opName.isBlank()) {
            wrapper.eq(Task::getOpName, opName);
        }
        if (status != null) {
            wrapper.eq(Task::getStatus, status);
        }
        wrapper.orderByDesc(Task::getCreateTime);
        Page<Task> result = taskMapper.selectPage(page, wrapper);
        return PageResult.of(result);
    }

    @Override
    public Optional<TaskVO> findLatestTaskByTarget(String opName, String targetId) {
        // 入参基本校验
        if (opName == null || opName.isBlank() || targetId == null || targetId.isBlank()) {
            return Optional.empty();
        }
        // 按 per-op item 表反查: 先 account_check_item, 再 host_collect_item
        String taskId = accountCheckItemMapper.findLatestTaskIdByAccount(targetId, opName);
        if (taskId == null) {
            taskId = hostCollectItemMapper.findLatestTaskIdByHost(targetId, opName);
        }
        if (taskId == null) {
            return Optional.empty();
        }
        Task task = taskMapper.selectById(taskId);
        return Optional.ofNullable(task).map(TaskVO::from);
    }

    @Override
    public Optional<Task> findLatestByScheduledTaskId(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(taskMapper.findLatestByScheduledTaskId(id));
    }

    // ============== 取消 ==============

    @Override
    @Transactional
    public void cancel(String id) {
        Task task = getById(id);
        if (task.getStatus() != TaskStatus.PENDING && task.getStatus() != TaskStatus.RUNNING) {
            throw new BusinessException(ResultCode.TASK_NOT_CANCELLABLE,
                    "任务已结束, 不可取消: status=" + task.getStatus());
        }
        int affected = taskMapper.cancelById(id, Instant.now());
        if (affected == 0) {
            // 已被其他 Worker 抢到完成, 不报错
            log.warn("[Cancel] 任务已结束, cancel 无效: id={}", id);
            return;
        }
        log.info("[Cancel] 任务已标记 CANCELLED: id={}", id);
    }

    // ============== Worker 内部 ==============

    @Override
    public boolean claimRunning(String taskId, Instant startedAt) {
        return taskMapper.claimRunning(taskId, startedAt) > 0;
    }

    @Override
    public void markFinished(Task task) {
        taskMapper.markFinished(
                task.getId(),
                task.getStatus(),
                task.getSuccessCount() != null ? task.getSuccessCount() : 0,
                task.getFailedCount() != null ? task.getFailedCount() : 0,
                task.getSkippedCount() != null ? task.getSkippedCount() : 0,
                task.getErrorMessage(),
                task.getFinishedAt());
    }

    @Override
    public List<Task> findPending(int limit) {
        return taskMapper.findPending(limit);
    }
}
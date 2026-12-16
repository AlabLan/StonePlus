package io.github.alablan.stoneplus.task.dto;

import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import io.github.alablan.stoneplus.task.enums.TaskTriggerType;
import lombok.Builder;
import lombok.Data;

import java.util.Map;

/**
 * 通用任务提交请求 (HTTP / 内部调用共用).
 * <p>
 * 必填字段: {@link #opName} + {@link #config} + ({@link #operator} 当 triggerType=MANUAL).
 *
 * @author Yanglf
 */
@Data
@Builder
public class SubmitTaskRequest {

    /** 必填, e.g. "collectHostInfo" / "checkSsh" */
    private String opName;

    /** 必填, 自动注入 {@code @type} 字段后序列化为 config_json */
    private SshOperationConfig config;

    /** 默认 MANUAL */
    private TaskTriggerType triggerType;

    /** MANUAL 必填, EVENT/SCHEDULED 可空 (自动填 system:*) */
    private String operator;

    /** SCHEDULED 必填 (定时触发来源), 其余类型忽略; 写入 task.scheduled_task_id */
    private String scheduledTaskId;

    /** 可选, 覆盖 op 默认 5 分钟 */
    private Integer timeoutSec;

    /** 可选, 前端乐观展示的预估值 */
    private Integer totalCount;

    /** 可选, 默认 0 = 不允许 retry */
    private Integer maxRetry;

    /** 透传到 OperationContext.attributes */
    private Map<String, Object> attributes;
}
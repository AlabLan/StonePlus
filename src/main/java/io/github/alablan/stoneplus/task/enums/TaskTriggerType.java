package io.github.alablan.stoneplus.task.enums;

import io.github.alablan.stoneplus.common.constants.DemoConstants;

/**
 * 任务触发方式.
 *
 * @author Yanglf
 */
public enum TaskTriggerType {

    /** 用户通过 Controller 触发 */
    MANUAL,

    /** 业务事件触发 (AccountCreatedEvent / Excel 导入完成 等) */
    EVENT,

    /** 用户自定义定时调度触发 (Quartz 闹钟 → ScheduleTriggerService, 见 schedule/ 包) */
    SCHEDULED;

    /** 小写名, 给 {@link #systemOperator()} 一次性计算, 避免每次拼接分配新 String */
    private final String nameLower = name().toLowerCase();

    /**
     * 系统 operator 默认值 ({@code "system:{triggerType.lowercase}"}),
     * 用于 {@code TaskServiceImpl.submit} 未显式指定 operator 时.
     */
    public String systemOperator() {
        return DemoConstants.DEMO_OPERATOR + ":" + nameLower;
    }
}
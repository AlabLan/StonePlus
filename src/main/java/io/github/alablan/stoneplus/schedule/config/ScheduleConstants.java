package io.github.alablan.stoneplus.schedule.config;

/**
 * 定时调度 (Quartz) 常量.
 * <p>
 * Quartz job/trigger group 不在本类定义: 单一来源是
 * {@code StonePlusProperties.Task.Schedule.jobGroup} (application.yml
 * {@code stone-plus.task.schedule.job-group}), 避免双源漂移.
 *
 * @author Yanglf
 */
public final class ScheduleConstants {

    private ScheduleConstants() {
    }

    /** JobDataMap 中业务表主键的 key (只放 String, 防序列化坑) */
    public static final String JOB_DATA_SCHEDULED_TASK_ID = "scheduledTaskId";
}

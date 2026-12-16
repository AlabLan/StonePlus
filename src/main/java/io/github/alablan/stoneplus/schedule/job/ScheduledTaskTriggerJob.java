package io.github.alablan.stoneplus.schedule.job;

import io.github.alablan.stoneplus.schedule.config.ScheduleConstants;
import io.github.alablan.stoneplus.schedule.service.ScheduleTriggerService;
import lombok.extern.slf4j.Slf4j;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;

/**
 * Quartz Job: 定时调度触发入口.
 * <p>
 * 不标 {@code @Component}: Spring Boot 3.5 {@code QuartzAutoConfiguration} 的
 * {@code SpringBeanJobFactory} 支持构造器注入, Job 由 Quartz 实例化并注入
 * {@link ScheduleTriggerService}.
 * <p>
 * {@code @DisallowConcurrentExecution}: 同一 job 串行执行 (JobStore 层保证),
 * 与 {@link ScheduleTriggerService} 内的 skipIfRunning 双保险防重入.
 * <p>
 * JobDataMap 只放 {@code scheduledTaskId} String (防序列化坑, 见 ScheduleConstants).
 *
 * @author Yanglf
 */
@Slf4j
@DisallowConcurrentExecution
public class ScheduledTaskTriggerJob implements Job {

    private final ScheduleTriggerService triggerService;

    public ScheduledTaskTriggerJob(ScheduleTriggerService triggerService) {
        this.triggerService = triggerService;
    }

    @Override
    public void execute(JobExecutionContext context) {
        String scheduledTaskId = context.getMergedJobDataMap()
                .getString(ScheduleConstants.JOB_DATA_SCHEDULED_TASK_ID);
        if (scheduledTaskId == null || scheduledTaskId.isBlank()) {
            log.error("[schedule] Job 触发但 JobDataMap 无 scheduledTaskId, 忽略: jobKey={}",
                    context.getJobDetail().getKey());
            return;
        }
        triggerService.trigger(scheduledTaskId);
    }
}

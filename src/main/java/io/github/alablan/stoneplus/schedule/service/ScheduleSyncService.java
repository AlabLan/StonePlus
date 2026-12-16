package io.github.alablan.stoneplus.schedule.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.schedule.config.ScheduleConstants;
import io.github.alablan.stoneplus.schedule.entity.ScheduledTask;
import io.github.alablan.stoneplus.schedule.job.ScheduledTaskTriggerJob;
import io.github.alablan.stoneplus.schedule.mapper.ScheduledTaskMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.quartz.CronScheduleBuilder;
import org.quartz.CronTrigger;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;
import org.quartz.impl.matchers.GroupMatcher;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.TimeZone;

/**
 * 业务表 ↔ Quartz 同步服务.
 * <p>
 * 业务表 (scheduled_task) 是唯一真相源, QRTZ_* 只是调度状态缓存; 启动时全量重建,
 * QRTZ_* 出任何问题可直接 DROP (重启自动恢复).
 * <p>
 * 并发安全: {@link #reconcileAll()} 用 MySQL {@code GET_LOCK} 串行化多实例启动竞争,
 * lock/release 必须同一 Connection (连接池会换连接导致锁泄漏阻塞 30s).
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ScheduleSyncService {

    /** MySQL 会话锁名 (多实例启动重建串行化) */
    private static final String LOCK_NAME = "stone_plus_schedule_sync";
    /** GET_LOCK 等待超时 (秒) */
    private static final int LOCK_TIMEOUT_SECONDS = 30;

    private final Scheduler scheduler;
    private final DataSource dataSource;
    private final ScheduledTaskMapper scheduledTaskMapper;
    private final StonePlusProperties properties;

    /**
     * 注册单个调度到 Quartz (创建 / 更新 cron 后调用).
     * <p>
     * 更新语义: job 存在 → rescheduleJob (trigger key 固定, cron/timezone 变更生效);
     * 不存在 → addJob + scheduleJob.
     */
    public void register(String id) {
        ScheduledTask row = scheduledTaskMapper.selectById(id);
        if (row == null) {
            log.warn("[schedule] register: 业务行不存在, 忽略: id={}", id);
            return;
        }
        if (!Boolean.TRUE.equals(row.getEnabled())) {
            log.info("[schedule] register: 调度未启用, 移除已注册 job: id={}", id);
            remove(id);
            return;
        }
        String timezone = row.getTimezone() != null && !row.getTimezone().isBlank()
                ? row.getTimezone()
                : properties.getTask().getSchedule().getDefaultTimezone();

        JobKey jobKey = jobKey(id);
        JobDetail jobDetail = JobBuilder.newJob(ScheduledTaskTriggerJob.class)
                .withIdentity(jobKey)
                .storeDurably(true)
                .usingJobData(ScheduleConstants.JOB_DATA_SCHEDULED_TASK_ID, id)
                .build();
        TriggerKey triggerKey = triggerKey(id);
        CronTrigger trigger = TriggerBuilder.newTrigger()
                .withIdentity(triggerKey)
                .forJob(jobKey)
                .withSchedule(CronScheduleBuilder.cronSchedule(row.getCronExpression())
                        .inTimeZone(TimeZone.getTimeZone(ZoneId.of(timezone)))
                        .withMisfireHandlingInstructionIgnoreMisfires())
                .build();

        try {
            scheduler.addJob(jobDetail, true);
            if (scheduler.checkExists(triggerKey)) {
                scheduler.rescheduleJob(triggerKey, trigger);
                log.info("[schedule] 更新 cron: id={}, cron={}, timezone={}", id, row.getCronExpression(), timezone);
            } else {
                scheduler.scheduleJob(trigger);
                log.info("[schedule] 注册 Quartz job: id={}, cron={}, timezone={}", id, row.getCronExpression(), timezone);
            }
        } catch (SchedulerException e) {
            throw new IllegalStateException("Quartz 注册失败: id=" + id, e);
        }
    }

    /** 从 Quartz 移除 (禁用 / 删除调度时调用, deleteJob 连带删 trigger) */
    public void remove(String id) {
        JobKey jobKey = jobKey(id);
        try {
            if (scheduler.deleteJob(jobKey)) {
                log.info("[schedule] 已移除 Quartz job: {}", jobKey);
            }
        } catch (SchedulerException e) {
            throw new IllegalStateException("Quartz 移除失败: id=" + id, e);
        }
    }

    /**
     * 全量重建: GET_LOCK 串行化 → pauseGroup → 清 group → 按 enabled=1 逐个 register → resumeGroup.
     * <p>
     * 多实例启动竞争时, 未抢到锁的实例直接跳过 (已有实例在建, 无需重复).
     */
    public void reconcileAll() {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement lockPs = conn.prepareStatement("SELECT GET_LOCK(?, ?)");
             PreparedStatement unlockPs = conn.prepareStatement("SELECT RELEASE_LOCK(?)")) {

            lockPs.setString(1, LOCK_NAME);
            lockPs.setInt(2, LOCK_TIMEOUT_SECONDS);
            try (ResultSet rs = lockPs.executeQuery()) {
                rs.next();
                if (rs.getInt(1) != 1) {
                    log.warn("[schedule] 获取同步锁失败 (其他实例持有?), 跳过本轮 reconcile: lock={}", LOCK_NAME);
                    return;
                }
            }
            try {
                // 暂停失败不阻断重建: Quartz 表可能被脏数据污染 (磁盘满导致写入只落一半),
                // 而 pauseJobs 内部要加载 trigger 扩展属性, 撞上残缺记录就抛异常.
                // 业务表才是唯一真相源, 下面 clearGroup + register 会重建全部调度,
                // 一次误触发的代价远小于"应用起不来" —— 详见 pauseGroup 的 javadoc.
                pauseGroup();
                try {
                    clearGroupLocked();
                    List<ScheduledTask> enabled = scheduledTaskMapper.selectList(
                            new LambdaQueryWrapper<ScheduledTask>().eq(ScheduledTask::getEnabled, true));
                    log.info("[schedule] reconcile: 共 {} 个启用调度, 开始全量注册", enabled.size());
                    for (ScheduledTask row : enabled) {
                        register(row.getId());
                    }
                } finally {
                    // 单行 register 失败也不能让 group 遗留 PAUSED (否则调度静默停摆)
                    resumeGroup();
                }
            } finally {
                // lock/release 必须同一 Connection (try-with-resources 保证)
                unlockPs.setString(1, LOCK_NAME);
                unlockPs.execute();
            }
        } catch (SQLException e) {
            // 启动路径 fail-fast: 调度全量未注册 = 功能静默失效, 不能吞
            throw new IllegalStateException("[schedule] reconcileAll 失败 (连接关闭自动释放锁)", e);
        }
    }

    /**
     * 清空 group 下所有 Quartz job (schedule.enabled=false 时启动兜底, 防残留触发).
     * <p>
     * 暂停/恢复失败均降级为告警: 清空走 {@link #clearGroupLocked()} (deleteJob 只按 key 删,
     * 不加载 trigger 扩展属性), 不会像 pauseJobs 那样被脏 trigger 拖垮.
     */
    public void clearGroup() {
        pauseGroup();
        try {
            clearGroupLocked();
        } finally {
            resumeGroup();
        }
    }

    /** 立即触发一次 (测试 / 手工验证用; 触发语义由 ScheduleTriggerService.trigger 守卫) */
    public void triggerNow(String id) {
        JobKey jobKey = jobKey(id);
        try {
            if (!scheduler.checkExists(jobKey)) {
                throw new BusinessException(ResultCode.SCHEDULE_NOT_FOUND,
                        "调度未注册到 Quartz (可能已禁用或未启用调度): " + id);
            }
            scheduler.triggerJob(jobKey);
            log.info("[schedule] 手工触发: {}", jobKey);
        } catch (SchedulerException e) {
            throw new IllegalStateException("Quartz 手工触发失败: id=" + id, e);
        }
    }

    /** 下一次触发时间 (UTC; 未注册返回 null) */
    public Instant nextFireTime(String id) {
        return fireTime(id, true);
    }

    /** 最近一次触发时间 (UTC; 未注册返回 null) */
    public Instant lastFireTime(String id) {
        return fireTime(id, false);
    }

    // ============== 私有 ==============

    private String jobGroup() {
        return properties.getTask().getSchedule().getJobGroup();
    }

    private JobKey jobKey(String id) {
        return JobKey.jobKey(id, jobGroup());
    }

    private TriggerKey triggerKey(String id) {
        return TriggerKey.triggerKey(id, jobGroup());
    }

    /**
     * 暂停 group 下所有 job (重建前防误触发).
     * <p>
     * <b>失败降级为告警, 不抛异常</b>: Quartz 的 pauseJobs 内部要加载每个 trigger 的扩展属性
     * ({@code QRTZ_SIMPLE_TRIGGERS} / {@code QRTZ_CRON_TRIGGERS}), 一旦表里存在残缺记录
     * (磁盘满导致写入只落一半的典型症状) 就抛 SchedulerException.
     * <p>
     * 此前这里抛异常会一路冒泡到 ApplicationRunner → 整个应用启动失败 —— 一条脏 trigger
     * 换整站不可用, 代价过高. 而暂停只是"重建期间防误触发"的优化项: 业务表
     * ({@code scheduled_task}) 才是唯一真相源, 随后的清空 + 重建会让最终状态与暂停成功与否无关,
     * 最多多一次误触发, 远小于应用起不来.
     */
    private void pauseGroup() {
        try {
            scheduler.pauseJobs(GroupMatcher.jobGroupEquals(jobGroup()));
        } catch (SchedulerException e) {
            log.warn("[schedule] 暂停 group 失败 (Quartz 表可能有脏数据), 继续重建: group={}, cause={}",
                    jobGroup(), e.getMessage());
        }
    }

    /**
     * 恢复 group 下所有 job (重建后解除暂停).
     * <p>
     * 与 {@link #pauseGroup()} 同理降级为告警: 恢复失败的最坏后果是 group 停留在 PAUSED
     * (调度不触发), 但那只是"调度没起来", 远好过把整个应用拖垮.
     */
    private void resumeGroup() {
        try {
            scheduler.resumeJobs(GroupMatcher.jobGroupEquals(jobGroup()));
        } catch (SchedulerException e) {
            log.warn("[schedule] 恢复 group 失败 (Quartz 表可能有脏数据), 调度可能未启用: group={}, cause={}",
                    jobGroup(), e.getMessage());
        }
    }

    /**
     * 清空 group 下所有 Quartz job + trigger.
     * <p>
     * <b>用 SQL 直删, 不走 Quartz API</b>: {@code scheduler.deleteJob()} 内部先调
     * {@code getTriggersOfJob()} 加载每个 trigger 的扩展属性, 表里只要有一条残缺记录
     * (磁盘满导致写入只落一半的典型症状) 就抛 JobPersistenceException ——
     * 2026-11-08 生产启动失败正是这条路径.
     * <p>
     * 直删只按 key 操作, 不读扩展属性, 对脏数据免疫; 语义与 Quartz 的
     * deleteJob 一致 (删 trigger + 删 job detail).
     * <p>
     * 删除范围: JOB_GROUP = 本 group 的 job, 挂在这些 job 上的 trigger
     * (trigger 的 TRIGGER_GROUP 可能不同于 JOB_GROUP —— 手工触发产生的 MT_ 前缀
     * trigger 落在 DEFAULT 组, 正是当初漏网的那条), 以及 TRIGGER_GROUP = 本 group 的孤儿 trigger.
     * <p>
     * FK 顺序: 扩展表 → QRTZ_FIRED_TRIGGERS → QRTZ_TRIGGERS → QRTZ_JOB_DETAILS.
     */
    private void clearGroupLocked() {
        String group = jobGroup();
        String schedName;
        try {
            schedName = scheduler.getSchedulerName();
        } catch (SchedulerException e) {
            throw new IllegalStateException("[schedule] 读取 scheduler 名失败: " + group, e);
        }
        try (Connection conn = dataSource.getConnection()) {
            // 1) 扩展表 (QRTZ_SIMPLE/CRON/BLOB/SIMPROP_TRIGGERS): 子表, 必须先删
            for (String table : List.of("QRTZ_SIMPLE_TRIGGERS", "QRTZ_CRON_TRIGGERS",
                    "QRTZ_BLOB_TRIGGERS", "QRTZ_SIMPROP_TRIGGERS")) {
                exec(conn,
                        "DELETE e FROM " + table + " e JOIN QRTZ_TRIGGERS t "
                                + "ON t.SCHED_NAME = e.SCHED_NAME AND t.TRIGGER_NAME = e.TRIGGER_NAME "
                                + "AND t.TRIGGER_GROUP = e.TRIGGER_GROUP "
                                + "WHERE e.SCHED_NAME = ? AND (t.JOB_GROUP = ? OR t.TRIGGER_GROUP = ?)",
                        schedName, group, group);
            }
            // 2) 已触发记录 (无 FK, 但 trigger 没了它就是悬空行)
            exec(conn,
                    "DELETE f FROM QRTZ_FIRED_TRIGGERS f JOIN QRTZ_TRIGGERS t "
                            + "ON t.SCHED_NAME = f.SCHED_NAME AND t.TRIGGER_NAME = f.TRIGGER_NAME "
                            + "AND t.TRIGGER_GROUP = f.TRIGGER_GROUP "
                            + "WHERE f.SCHED_NAME = ? AND (t.JOB_GROUP = ? OR t.TRIGGER_GROUP = ?)",
                    schedName, group, group);
            // 3) trigger 主表
            exec(conn,
                    "DELETE FROM QRTZ_TRIGGERS WHERE SCHED_NAME = ? AND (JOB_GROUP = ? OR TRIGGER_GROUP = ?)",
                    schedName, group, group);
            // 4) job detail (QRTZ_TRIGGERS 的父表, 最后删)
            exec(conn,
                    "DELETE FROM QRTZ_JOB_DETAILS WHERE SCHED_NAME = ? AND JOB_GROUP = ?",
                    schedName, group);
        } catch (SQLException e) {
            throw new IllegalStateException("[schedule] 清空 group 失败: " + group, e);
        }
    }

    /** 执行一条带参数 SQL (清空 group 专用) */
    private void exec(Connection conn, String sql, String... args) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                ps.setString(i + 1, args[i]);
            }
            ps.executeUpdate();
        }
    }

    private Instant fireTime(String id, boolean next) {
        try {
            Trigger trigger = scheduler.getTrigger(triggerKey(id));
            if (trigger == null) {
                return null;
            }
            var time = next ? trigger.getNextFireTime() : trigger.getPreviousFireTime();
            return time != null ? time.toInstant() : null;
        } catch (SchedulerException e) {
            throw new IllegalStateException("读取 Quartz trigger 失败: id=" + id, e);
        }
    }
}

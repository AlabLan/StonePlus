package io.github.alablan.stoneplus.schedule;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshOperation;
import io.github.alablan.stoneplus.schedule.dto.TargetFilter;
import io.github.alablan.stoneplus.schedule.entity.ScheduledTask;
import io.github.alablan.stoneplus.schedule.mapper.ScheduledTaskMapper;
import io.github.alablan.stoneplus.schedule.service.ScheduleSyncService;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.quartz.JobKey;
import org.quartz.SchedulerException;
import org.quartz.TriggerKey;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * {@link ScheduleSyncService} IT: 启动重建 / 注册 / reschedule / 移除 / 手工触发.
 * <p>
 * 直接显式调 reconcileAll (test profile 启动不自动跑), 控制时序.
 *
 * @author Yanglf
 */
class ScheduleSyncReconcileIT extends IntegrationTestBase {

    @Autowired
    private ScheduleSyncService syncService;
    @Autowired
    private ScheduledTaskMapper scheduledTaskMapper;
    @Autowired
    private CheckSshOperation checkSshOp;

    private String jobGroup() {
        return stonePlusProperties.getTask().getSchedule().getJobGroup();
    }

    private JobKey jobKey(String id) {
        return JobKey.jobKey(id, jobGroup());
    }

    private ScheduledTask insertRow(String cron, boolean enabled) {
        ScheduledTask ent = new ScheduledTask();
        ent.setId(String.valueOf(IdWorker.getId()));
        ent.setName("reconcile-" + enabled);
        ent.setOpName(checkSshOp.name());
        ent.setTargetFilter(JsonUtils.toJson(TargetFilter.all()));
        ent.setCronExpression(cron);
        ent.setTimezone("Asia/Shanghai");
        ent.setEnabled(enabled);
        ent.setCreator("tester");
        scheduledTaskMapper.insert(ent);
        return ent;
    }

    private boolean jobExists(String id) {
        try {
            return quartzScheduler.checkExists(jobKey(id));
        } catch (SchedulerException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("reconcileAll: enabled=1 注册, enabled=0 不注册; nextFireTime 可查")
    void reconcileRegistersEnabledOnly() throws Exception {
        ScheduledTask enabled = insertRow("0 0 3 * * ?", true);
        ScheduledTask disabled = insertRow("0 0 4 * * ?", false);

        syncService.reconcileAll();

        assertThat(jobExists(enabled.getId())).as("enabled 行应注册").isTrue();
        assertThat(jobExists(disabled.getId())).as("disabled 行不应注册").isFalse();
        assertThat(syncService.nextFireTime(enabled.getId())).isNotNull();
        assertThat(syncService.lastFireTime(enabled.getId())).isNull(); // 从未触发

        // 触发器存在
        assertThat(quartzScheduler.checkExists(TriggerKey.triggerKey(enabled.getId(), jobGroup()))).isTrue();
    }

    @Test
    @DisplayName("reconcileAll 幂等: 重复调用不重复注册 (reschedule 语义)")
    void reconcileIsIdempotent() throws Exception {
        ScheduledTask enabled = insertRow("0 0 3 * * ?", true);

        syncService.reconcileAll();
        syncService.reconcileAll();

        assertThat(jobExists(enabled.getId())).isTrue();
        assertThat(quartzScheduler.getTriggersOfJob(jobKey(enabled.getId())).size()).isEqualTo(1);
    }

    @Test
    @DisplayName("register 更新 cron -> reschedule (nextFireTime 变化)")
    void registerReschedules() throws Exception {
        ScheduledTask row = insertRow("0 0 3 * * ?", true);
        syncService.reconcileAll();
        long before = syncService.nextFireTime(row.getId()).toEpochMilli();

        // 改 cron 为秒级, register → reschedule
        ScheduledTask loaded = scheduledTaskMapper.selectById(row.getId());
        loaded.setCronExpression("0 0/5 * * * ?");
        scheduledTaskMapper.updateById(loaded);
        syncService.register(row.getId());

        long after = syncService.nextFireTime(row.getId()).toEpochMilli();
        assertThat(after).isNotEqualTo(before);
    }

    @Test
    @DisplayName("remove: 删除 job + trigger, nextFireTime 归 null")
    void removeDeletesJob() {
        ScheduledTask row = insertRow("0 0 3 * * ?", true);
        syncService.reconcileAll();
        assertThat(jobExists(row.getId())).isTrue();

        syncService.remove(row.getId());

        assertThat(jobExists(row.getId())).isFalse();
        assertThat(syncService.nextFireTime(row.getId())).isNull();
    }

    @Test
    @DisplayName("clearGroup: 清空本 group 所有 job")
    void clearGroupEmpties() {
        insertRow("0 0 3 * * ?", true);
        insertRow("0 0 4 * * ?", true);
        syncService.reconcileAll();

        syncService.clearGroup();

        try {
            assertThat(quartzScheduler.getJobKeys(
                    org.quartz.impl.matchers.GroupMatcher.jobGroupEquals(jobGroup()))).isEmpty();
        } catch (SchedulerException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 回归: Quartz 表被脏数据污染时, reconcileAll 仍要成功 (2026-11-08 生产事故).
     * <p>
     * 事故复现: 生产库磁盘满, Quartz 写 trigger 时只落了主表行 (QRTZ_TRIGGERS),
     * 扩展表行 (QRTZ_SIMPLE_TRIGGERS) 没写成 → 留下一条"半成品 trigger".
     * 启动时 pauseJobs 要加载 trigger 扩展属性, 撞上这条残缺记录就抛 SchedulerException,
     * 一路冒泡到 ApplicationRunner → 整个应用起不来.
     * <p>
     * 修复后: pause 失败降级为告警, 清空 + 重建照常进行.
     */
    /**
     * 插一条"半成品 trigger": 只写 QRTZ_TRIGGERS 主行, 不写 QRTZ_SIMPLE_TRIGGERS 扩展行.
     * <p>
     * 模拟磁盘满导致 Quartz 写入只落一半. trigger 的 TRIGGER_GROUP 用 DEFAULT
     * (与生产一致: 手工触发产生的 MT_ 前缀 trigger 落在 DEFAULT 组, 不在业务 group 内),
     * JOB_NAME/JOB_GROUP 指向真实 job 以满足 QRTZ_TRIGGERS → QRTZ_JOB_DETAILS 的外键.
     *
     * @param jobId 宿主 job id (须已注册到 Quartz, 否则外键失败)
     * @return 脏 trigger 名
     */
    private String insertCorruptTrigger(String jobId, String tag) {
        String dirtyTriggerName = "MT_corrupt_" + tag + "_" + System.nanoTime();
        jdbc.update("INSERT INTO QRTZ_TRIGGERS "
                        + "(SCHED_NAME, TRIGGER_NAME, TRIGGER_GROUP, JOB_NAME, JOB_GROUP, "
                        + "DESCRIPTION, NEXT_FIRE_TIME, PREV_FIRE_TIME, PRIORITY, TRIGGER_STATE, "
                        + "TRIGGER_TYPE, START_TIME, END_TIME, CALENDAR_NAME, MISFIRE_INSTR, JOB_DATA) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                "stone-plus-scheduler", dirtyTriggerName, "DEFAULT",
                jobId, jobGroup(), "corrupt", 0L, 0L, 5, "WAITING",
                "SIMPLE", 0L, 0L, null, 0, null);
        return dirtyTriggerName;
    }

    /** 脏 trigger 是否还在 QRTZ_TRIGGERS 里 */
    private int corruptTriggerCount(String triggerName) {
        Integer c = jdbc.queryForObject(
                "SELECT COUNT(*) FROM QRTZ_TRIGGERS WHERE TRIGGER_NAME = ?", Integer.class, triggerName);
        return c == null ? 0 : c;
    }

    @Test
    @DisplayName("reconcileAll: 脏 trigger (主表行在、扩展行缺) 不阻断重建")
    void reconcileSurvivesCorruptTrigger() {
        ScheduledTask enabled = insertRow("0 0 3 * * ?", true);
        syncService.reconcileAll();
        assertThat(jobExists(enabled.getId())).isTrue();

        String dirtyTriggerName = insertCorruptTrigger(enabled.getId(), "reconcile");

        // 关键断言: 不抛异常 = 应用能启动
        assertThatCode(() -> syncService.reconcileAll()).doesNotThrowAnyException();

        // 脏 trigger 必须被清掉 (clearGroupLocked 走 SQL 直删, 范围含 TRIGGER_GROUP=DEFAULT)
        assertThat(corruptTriggerCount(dirtyTriggerName)).as("脏 trigger 应已被清空").isZero();

        // 重建后业务调度仍正常注册
        assertThat(jobExists(enabled.getId())).as("业务调度应重建成功").isTrue();
        assertThat(syncService.nextFireTime(enabled.getId())).isNotNull();
    }

    /**
     * 回归: clearGroup (schedule.enabled=false 的启动兜底路径) 同样要扛得住脏 trigger.
     * <p>
     * 该路径也会先调 pauseGroup, 且它的语义是"清空 group 防残留触发" ——
     * 脏数据挡在这里的话, 开着 schedule.enabled=false 的部署同样起不来.
     */
    @Test
    @DisplayName("clearGroup: 脏 trigger 不阻断清空")
    void clearGroupSurvivesCorruptTrigger() {
        ScheduledTask enabled = insertRow("0 0 3 * * ?", true);
        syncService.reconcileAll();
        // reconcileAll 后 job 已在 Quartz 里 (clearGroup 会清空它, 插脏 trigger 前先确认)
        assertThat(jobExists(enabled.getId())).isTrue();

        String dirtyTriggerName = insertCorruptTrigger(enabled.getId(), "clear");

        assertThatCode(() -> syncService.clearGroup()).doesNotThrowAnyException();

        assertThat(corruptTriggerCount(dirtyTriggerName)).as("脏 trigger 应已被清空").isZero();
        assertThat(jobExists(enabled.getId())).as("group 内 job 应被清空").isFalse();
    }
}

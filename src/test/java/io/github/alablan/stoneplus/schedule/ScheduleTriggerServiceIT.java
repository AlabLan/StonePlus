package io.github.alablan.stoneplus.schedule;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshOperation;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.schedule.dto.TargetFilter;
import io.github.alablan.stoneplus.schedule.entity.ScheduledTask;
import io.github.alablan.stoneplus.schedule.mapper.ScheduledTaskMapper;
import io.github.alablan.stoneplus.schedule.service.ScheduleTriggerService;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import io.github.alablan.stoneplus.task.enums.TaskTriggerType;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * {@link ScheduleTriggerService} IT (主用显式 {@code trigger} 调用, 不真等 cron).
 * <p>
 * 覆盖: 空集 SKIPPED / SPECIFY 宽容 / disabled 守卫 / operator=creator.
 * <p>
 * skipIfRunning=true 的场景由 {@link ScheduleTriggerSkipIfRunningIT} 单独开属性测
 * (test profile 默认 false, 便于断言每次触发都落库).
 *
 * @author Yanglf
 */
class ScheduleTriggerServiceIT extends IntegrationTestBase {

    @Autowired
    private ScheduleTriggerService triggerService;
    @Autowired
    private ScheduledTaskMapper scheduledTaskMapper;
    @Autowired
    private CheckSshOperation checkSshOp;
    @Autowired
    private io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper processManagedMapper;

    /** 插入一条调度行 (不走 Service, 直接 mapper, 控制 enabled/creator) */
    private ScheduledTask insertRow(String name, String opName, TargetFilter filter,
                                    boolean enabled, String creator) {
        ScheduledTask ent = new ScheduledTask();
        ent.setId(String.valueOf(IdWorker.getId()));
        ent.setName(name);
        ent.setOpName(opName);
        ent.setTargetFilter(JsonUtils.toJson(filter));
        ent.setCronExpression("0 0 0 1 1 ? 2099"); // 不会真的触发
        ent.setTimezone("Asia/Shanghai");
        ent.setEnabled(enabled);
        ent.setCreator(creator);
        scheduledTaskMapper.insert(ent);
        return ent;
    }

    @Test
    @DisplayName("空集 (ALL 无账号) -> SKIPPED 终态行, operator=creator")
    void emptyAllLandsSkipped() {
        ScheduledTask row = insertRow("空集调度", checkSshOp.name(), TargetFilter.all(),
                true, "tester");

        // 前提显式声明 (不假设环境干净): ALL 模式取全量可检查账号 → 本用例要求 host_account 为空.
        // 2026-09-21: 该前提原先只写在注释里, 上一轮运行残留 1 行 host_account 就会让"空集"
        // 变成"解析到 1 个目标" → 落 FAILED (ScheduledTaskE2EIT 已踩过). 基类现已在每个类启动时
        // 清库, 这里再断言一次, 前提被破坏时立刻给出可读原因, 而不是让人去猜 FAILED 从何而来.
        assertThat(accountMapper.selectCount(null)).as("ALL 空集前提: host_account 必须为空").isZero();

        triggerService.trigger(row.getId());

        Task task = taskService.getById(taskService.findLatestByScheduledTaskId(row.getId()).orElseThrow().getId());
        assertThat(task.getStatus()).isEqualTo(TaskStatus.SKIPPED);
        assertThat(task.getTriggerType()).isEqualTo(TaskTriggerType.SCHEDULED);
        assertThat(task.getOperator()).isEqualTo("tester");
        assertThat(task.getTotalCount()).isZero();
        assertThat(task.getFinishedAt()).isNotNull();
    }

    @Test
    @DisplayName("SPECIFY 宽容: 部分 ID 已删 -> 过滤后跑剩下的 (totalCount=1)")
    void specifyPartialDeletedRunsRemaining() {
        Host host = createHost("10.9.9.1");
        HostAccount alive = createAccount("10.9.9.1", "alive", AccountType.ROOT);
        HostAccount ghost = new HostAccount();
        ghost.setId(String.valueOf(IdWorker.getId()));
        ghost.setHostId(host.getId());
        ghost.setIp(host.getIp());
        ghost.setUsername("ghost");
        ghost.setPassword("x");
        ghost.setAccountType(AccountType.ROOT);
        accountMapper.insert(ghost); // 先落库
        accountMapper.deleteById(ghost.getId()); // 再删 → 模拟"调度创建时还在, 触发时已删"

        ScheduledTask row = insertRow("宽容调度", checkSshOp.name(),
                TargetFilter.specify(List.of(alive.getId(), ghost.getId())), true, "tester");

        triggerService.trigger(row.getId());

        Task task = taskService.getById(taskService.findLatestByScheduledTaskId(row.getId()).orElseThrow().getId());
        assertThat(task.getStatus()).isEqualTo(TaskStatus.PENDING); // worker 关闭, 停在 PENDING
        assertThat(task.getTotalCount()).isEqualTo(1);
        assertThat(task.getConfigJson()).contains(alive.getId());
        assertThat(task.getConfigJson()).doesNotContain(ghost.getId());
    }

    @Test
    @DisplayName("SPECIFY 全消失 -> SKIPPED 终态 (宽容不报错)")
    void specifyAllGoneLandsSkipped() {
        ScheduledTask row = insertRow("全消失调度", checkSshOp.name(),
                TargetFilter.specify(List.of("no-such-id-1")), true, "tester");

        triggerService.trigger(row.getId());

        Task task = taskService.getById(taskService.findLatestByScheduledTaskId(row.getId()).orElseThrow().getId());
        assertThat(task.getStatus()).isEqualTo(TaskStatus.SKIPPED);
        assertThat(task.getScheduledTaskId()).isEqualTo(row.getId());
    }

    @Test
    @DisplayName("disabled 守卫: enabled=false 绝不触发 (Job 侧兜底)")
    void disabledGuardSkips() {
        ScheduledTask row = insertRow("禁用调度", checkSshOp.name(), TargetFilter.all(),
                false, "tester");

        triggerService.trigger(row.getId());

        assertThat(taskService.findLatestByScheduledTaskId(row.getId())).isEmpty();
        // 按业务键断言"该调度一行都没落"; 不再用全表计数 (那样会依赖库状态)
        assertThat(taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getScheduledTaskId, row.getId()))).isZero();
    }

    @Test
    @DisplayName("行不存在 -> 静默忽略不落库")
    void missingRowIgnored() {
        long taskCountBefore = taskMapper.selectCount(null);

        triggerService.trigger("no-such-id");

        // 增量断言: "不新增 task" 才是本用例语义, 旧写法 (全表计数为 0) 依赖库状态
        assertThat(taskMapper.selectCount(null))
                .as("业务行不存在应静默忽略, 不新增 task").isEqualTo(taskCountBefore);
    }

    @Test
    @DisplayName("creator 为空 -> 兜底 system:scheduled")
    void nullCreatorFallsBackToSystem() {
        ScheduledTask row = insertRow("无创建者调度", checkSshOp.name(), TargetFilter.all(),
                true, null);

        triggerService.trigger(row.getId());

        Task task = taskService.getById(taskService.findLatestByScheduledTaskId(row.getId()).orElseThrow().getId());
        assertThat(task.getOperator()).isEqualTo("system:scheduled");
    }

    @Test
    @DisplayName("collectHostInfo 定时分派: 主机 SPECIFY 空集 -> SKIPPED")
    void collectHostInfoDispatch() {
        // 直接造一条 collectHostInfo 调度 + 不存在的 host id → 空集 → SKIPPED
        ScheduledTask row = insertRow("采集调度", "collectHostInfo",
                TargetFilter.specify(List.of("no-such-host")), true, "tester");

        triggerService.trigger(row.getId());

        Task task = taskService.getById(taskService.findLatestByScheduledTaskId(row.getId()).orElseThrow().getId());
        assertThat(task.getStatus()).isEqualTo(TaskStatus.SKIPPED);
        assertThat(task.getOpName()).isEqualTo("collectHostInfo");
    }

    @Test
    @DisplayName("触发链路异步安全: 连续触发 3 次各落一行 (skipIfRunning=false)")
    void repeatedTriggersEachLand() {
        ScheduledTask row = insertRow("连续触发", checkSshOp.name(), TargetFilter.all(),
                true, "tester");

        triggerService.trigger(row.getId());
        triggerService.trigger(row.getId());
        triggerService.trigger(row.getId());

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                        .eq(Task::getScheduledTaskId, row.getId()))).isEqualTo(3));
    }

    // ============== 进程探活 (processHealthCheck) ==============

    @Test
    @DisplayName("探活 ALL 模式: 有 ACTIVE 纳管 -> 每纳管一条探活 task")
    void healthCheckAllDispatch() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged pm = createDraft(host, account);
        // 模拟 ACTIVE (探活只对 ACTIVE 有意义)
        markActive(pm.getId(), 12345);

        ScheduledTask row = insertRow("探活调度", "processHealthCheck", TargetFilter.all(),
                true, "tester");

        triggerService.trigger(row.getId());

        // worker 可能已异步消费 (RUNNING/终态), 只验证"提交了 1 条探活 task"这一事实
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                        .eq(Task::getScheduledTaskId, row.getId()))).isEqualTo(1));
        Task task = taskService.getById(taskService.findLatestByScheduledTaskId(row.getId()).orElseThrow().getId());
        assertThat(task.getOpName()).isEqualTo("processHealthCheck");
        assertThat(task.getTotalCount()).isEqualTo(1);
        assertThat(task.getTriggerType()).isEqualTo(TaskTriggerType.SCHEDULED);
    }

    @Test
    @DisplayName("探活 ALL 模式: 无 ACTIVE 纳管 -> SKIPPED 终态")
    void healthCheckAllEmptyLandsSkipped() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "testuser", AccountType.ROOT);
        createDraft(host, account);  // DRAFT 不算探活目标

        ScheduledTask row = insertRow("探活调度", "processHealthCheck", TargetFilter.all(),
                true, "tester");

        triggerService.trigger(row.getId());

        Task task = taskService.getById(taskService.findLatestByScheduledTaskId(row.getId()).orElseThrow().getId());
        assertThat(task.getStatus()).isEqualTo(TaskStatus.SKIPPED);
        assertThat(task.getOpName()).isEqualTo("processHealthCheck");
    }

    @Test
    @DisplayName("探活 SPECIFY: 指定纳管 -> 只探活 ACTIVE 的")
    void healthCheckSpecifyOnlyActive() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged active = createDraft(host, account);
        markActive(active.getId(), 12345);
        ProcessManaged draft = createDraft(host, account);
        // name 唯一约束: 第二个需要不同名
        draft.setName("other");
        processManagedMapper.updateById(draft);

        ScheduledTask row = insertRow("探活调度", "processHealthCheck",
                TargetFilter.specify(List.of(active.getId(), draft.getId())), true, "tester");

        triggerService.trigger(row.getId());

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                        .eq(Task::getScheduledTaskId, row.getId()))).isEqualTo(1));
        Task task = taskService.getById(taskService.findLatestByScheduledTaskId(row.getId()).orElseThrow().getId());
        assertThat(task.getTotalCount()).isEqualTo(1);  // DRAFT 被过滤, 只探活 1 个
    }

    @Test
    @DisplayName("探活批量: 多个 ACTIVE 纳管 (同主机) -> 一个 task 装 N 个 item (totalCount=N)")
    void healthCheckBatchSingleTaskMultiItems() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "testuser", AccountType.ROOT);
        // 同主机同账号 3 个 ACTIVE 进程 — 验证 identity 重复但 targetId 不同时
        // 批量化后一个 task 装满 N item, 而非 N 个单 item task (改造前的旧行为)
        ProcessManaged pm1 = createDraft(host, account);
        markActive(pm1.getId(), 11111);
        ProcessManaged pm2 = createDraft(host, account);
        markActive(pm2.getId(), 22222);
        ProcessManaged pm3 = createDraft(host, account);
        markActive(pm3.getId(), 33333);

        ScheduledTask row = insertRow("探活批量", "processHealthCheck", TargetFilter.all(),
                true, "tester");

        triggerService.trigger(row.getId());

        // 批量化: 一次触发 1 个 task (totalCount=3), 而非 3 个单 item task
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                        .eq(Task::getScheduledTaskId, row.getId()))).isEqualTo(1));
        Task task = taskService.getById(taskService.findLatestByScheduledTaskId(row.getId()).orElseThrow().getId());
        assertThat(task.getOpName()).isEqualTo("processHealthCheck");
        assertThat(task.getTotalCount()).isEqualTo(3);
        assertThat(task.getTriggerType()).isEqualTo(TaskTriggerType.SCHEDULED);
    }

    @Test
    @DisplayName("探活/重启白名单: processStart 不开放定时调度 (创建即拒)")
    void processStartNotSchedulable() {
        ScheduledTask row = insertRow("启动调度", "processStart", TargetFilter.all(),
                true, "tester");

        // trigger 直接走未注册分支忽略; 关键验证在 create 校验 — 这里只验证 trigger 不炸
        triggerService.trigger(row.getId());
        // 未注册分派 → 无 task 落库
        assertThat(taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getScheduledTaskId, row.getId()))).isZero();
    }

    @Test
    @DisplayName("重启调度 ALL 模式: 有 ACTIVE 纳管 -> 每纳管一条 processRestart task")
    void restartAllDispatch() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged pm = createDraft(host, account);
        markActive(pm.getId(), 12345);

        ScheduledTask row = insertRow("重启调度", "processRestart", TargetFilter.all(),
                true, "tester");

        triggerService.trigger(row.getId());

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                        .eq(Task::getScheduledTaskId, row.getId()))).isEqualTo(1));
        Task task = taskService.getById(taskService.findLatestByScheduledTaskId(row.getId()).orElseThrow().getId());
        assertThat(task.getOpName()).isEqualTo("processRestart");
        assertThat(task.getTotalCount()).isEqualTo(1);
        assertThat(task.getTriggerType()).isEqualTo(TaskTriggerType.SCHEDULED);
    }

    // ============== helper ==============

    private ProcessManaged createDraft(Host host, HostAccount account) {
        ProcessManaged entity = new ProcessManaged();
        entity.setHostId(host.getId());
        entity.setAccountId(account.getId());
        entity.setName("myapp-" + System.nanoTime());
        entity.setEntryMode(ProcessEntryMode.RUNNING);
        // V31 uk_host_account_deploy_path: 同 host+account 可多次造行 (探活 SPECIFY 用例),
        // 路径必须随行唯一 — name 已用 nanoTime, 路径同步拼上
        entity.setDeployPath("/opt/myapp-" + System.nanoTime());
        entity.setMatchPatternsJson(JsonUtils.toJson(List.of("java", "-jar")));
        return processManagedService.create(entity);
    }

    /** 绕过 Service.update 白名单, 用 mapper 强写 ACTIVE + mainPid (探活目标前置) */
    private void markActive(String id, int pid) {
        ProcessManaged raw = processManagedService.getById(id);
        raw.setBusinessState(ProcessBusinessState.ACTIVE);
        raw.setMainPid(pid);
        processManagedMapper.updateById(raw);
    }
}

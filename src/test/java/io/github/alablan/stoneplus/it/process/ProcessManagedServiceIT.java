package io.github.alablan.stoneplus.it.process;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.dto.PortFilterMode;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import com.fasterxml.jackson.core.type.TypeReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 进程纳管 CRUD + 校验 IT.
 * <p>
 * 覆盖:
 * <ul>
 *     <li>基础 CRUD (create / getById / update / delete / page / listByHostId)</li>
 *     <li>字段默认填充 (businessState=DRAFT / lastRestartCount=0 / 业务态字段 NULL)</li>
 *     <li>校验: deployPath 含空格/元字符拒绝</li>
 *     <li>校验: matchPatterns 为空数组拒绝</li>
 *     <li>校验: name 同 host 同账号下唯一 (V26 收窄; 服务层先查 + DB uk_host_account_name 兜底)</li>
 *     <li>校验: deployPath 同 host 同账号下唯一 (V31; 服务层先查 + DB uk_host_account_deploy_path 兜底)</li>
 *     <li>校验: deployPath 不可变 (V31 三元组身份收口 — 同值放行 / 异值 30_087 且无半更新)</li>
 *     <li>校验: entryMode=PENDING → execStart 必填</li>
 *     <li>校验: ACTIVE 状态拒绝删除</li>
 *     <li>校验: DISABLED host 拒绝纳管</li>
 *     <li>校验: account.hostId 必须匹配</li>
 *     <li>级联: host 删除 → process_managed 同步清</li>
 *     <li>级联: account 删除 → process_managed 同步清</li>
 *     <li>matchPatterns JSON 序列化 / 反序列化</li>
 *     <li>page 端口筛选: ANY / NONE (未知=ACTIVE 且 NULL 或 [] 合并口径) / EQ 指定端口与越界拒绝</li>
 * </ul>
 *
 * @author Yanglf
 */
class ProcessManagedServiceIT extends IntegrationTestBase {

    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};

    private static final List<String> DEFAULT_PATTERNS = List.of("java", "-jar", "myapp.jar");

    @Autowired
    private ProcessManagedMapper processManagedMapper;

    // ============== 基础 CRUD ==============

    @Test
    void countByState_sixKeysComplete_andCountsIncrease() {
        // 增量断言而非绝对断言 — 双层清理兜底之下仍不赌"全表状态" (历史教训: 空表断言可疑)
        Map<ProcessBusinessState, Long> before = processManagedService.countByState();

        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        processManagedService.create(draft("cnt-a", host, account, ProcessEntryMode.RUNNING));
        ProcessManaged b = processManagedService.create(
                draft("cnt-b", host, account, ProcessEntryMode.RUNNING));
        b.setBusinessState(ProcessBusinessState.ACTIVE);
        processManagedMapper.updateById(b);

        Map<ProcessBusinessState, Long> after = processManagedService.countByState();
        // 契约 1: 6 态键齐全且不为 null (mapper 只返回有数据的态, service 负责缺态补 0)
        for (ProcessBusinessState state : ProcessBusinessState.values()) {
            assertThat(after).containsKey(state);
            assertThat(after.get(state)).isNotNull();
        }
        // 契约 2: 计数 = 基线 + 本次新增 (DRAFT 1 条 + 手工置 ACTIVE 1 条)
        assertThat(after.get(ProcessBusinessState.DRAFT))
                .isEqualTo(before.get(ProcessBusinessState.DRAFT) + 1);
        assertThat(after.get(ProcessBusinessState.ACTIVE))
                .isEqualTo(before.get(ProcessBusinessState.ACTIVE) + 1);
    }

    @Test
    void create_then_getById_roundTrip() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);

        ProcessManaged entity = draft("myapp", host, account, ProcessEntryMode.PENDING);
        entity.setExecStart("java -jar /opt/myapp/myapp.jar");

        ProcessManaged created = processManagedService.create(entity);

        assertThat(created.getId()).isNotBlank();
        assertThat(created.getBusinessState()).isEqualTo(ProcessBusinessState.DRAFT);
        assertThat(created.getLastRestartCount()).isEqualTo(0);
        assertThat(created.getMainPid()).isNull();
        assertThat(created.getProcessUser()).isNull();
        assertThat(created.getProcessCwd()).isNull();
        assertThat(created.getProcessStartTime()).isNull();
        assertThat(created.getPinnedCmdline()).isNull();
        assertThat(created.getLastMatchCount()).isNull();
        assertThat(created.getLastChangeCode()).isNull();
        assertThat(created.getLastChangeMessage()).isNull();
        assertThat(created.getLastRestartAt()).isNull();
        assertThat(created.getCreateTime()).isNotNull();
        assertThat(created.getUpdateTime()).isNotNull();
        assertThat(created.getCreateBy()).isEqualTo("system");
        assertThat(created.getUpdateBy()).isEqualTo("system");

        // getById 回读
        ProcessManaged loaded = processManagedService.getById(created.getId());
        assertThat(loaded.getName()).isEqualTo("myapp");
        // JSON 列回读
        List<String> patterns = JsonUtils.fromJson(loaded.getMatchPatternsJson(), STRING_LIST_TYPE);
        assertThat(patterns).containsExactly("java", "-jar", "myapp.jar");
    }

    @Test
    void create_runningMode_doesNotRequireExecStart() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);

        ProcessManaged entity = draft("redis", host, account, ProcessEntryMode.RUNNING);
        // execStart 留空 (running 模式可后补)

        ProcessManaged created = processManagedService.create(entity);
        assertThat(created.getExecStart()).isNull();
        assertThat(created.getEntryMode()).isEqualTo(ProcessEntryMode.RUNNING);
    }

    @Test
    void update_whitelistFieldsOnly() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        ProcessManaged created = processManagedService.create(
                draft("myapp", host, account, ProcessEntryMode.RUNNING));

        ProcessManaged patch = new ProcessManaged();
        patch.setName("myapp-renamed");                  // v4: 允许改名
        patch.setEntryMode(ProcessEntryMode.PENDING);
        patch.setExecStart("bash /opt/myapp/start.sh");
        // deployPath 不再可改 (V31 只读) — patch 不携带; 即使携带也会被不可变门拒绝
        patch.setExecStop("kill -TERM ${MAIN_PID}");
        // v2: 特征不在 update 白名单 (收口到专用端点) — patch 里的 matchPatternsJson 被忽略
        patch.setMatchPatternsJson(JsonUtils.toJson(List.of("bash", "start.sh")));

        ProcessManaged updated = processManagedService.update(created.getId(), patch);

        assertThat(updated.getName()).isEqualTo("myapp-renamed");
        assertThat(updated.getEntryMode()).isEqualTo(ProcessEntryMode.PENDING);
        assertThat(updated.getExecStart()).isEqualTo("bash /opt/myapp/start.sh");
        assertThat(updated.getDeployPath()).isEqualTo("/opt/myapp");   // 路径保持 create 原值
        assertThat(updated.getExecStop()).isEqualTo("kill -TERM ${MAIN_PID}");
        // 特征保持 create 时的值, 未被 update 改写 (潜在后门已收口)
        assertThat(JsonUtils.fromJson(updated.getMatchPatternsJson(), STRING_LIST_TYPE))
                .containsExactlyElementsOf(DEFAULT_PATTERNS);
    }

    @Test
    void update_sameDeployPath_allowed() {
        // V31 回归锁 (§1.2): 判据是"值不同才拒" — 编辑弹窗整表单回传含未改的路径, 同值必须放行
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        ProcessManaged created = processManagedService.create(
                draft("myapp", host, account, ProcessEntryMode.RUNNING));

        ProcessManaged patch = new ProcessManaged();
        patch.setName("myapp-renamed");
        patch.setDeployPath("/opt/myapp");               // 与原值相同

        ProcessManaged updated = processManagedService.update(created.getId(), patch);
        assertThat(updated.getName()).isEqualTo("myapp-renamed");
        assertThat(updated.getDeployPath()).isEqualTo("/opt/myapp");
    }

    @Test
    void update_changedDeployPath_rejected_nothingWritten() {
        // V31 硬门: 值不同 → 30_087; 且拒绝点在 updateById 之前 ⇒ 其它字段也不落库
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        ProcessManaged created = processManagedService.create(
                draft("myapp", host, account, ProcessEntryMode.RUNNING));

        ProcessManaged patch = new ProcessManaged();
        patch.setName("myapp-renamed");
        patch.setDeployPath("/opt/myapp-v2");

        assertThatThrownBy(() -> processManagedService.update(created.getId(), patch))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_DEPLOY_PATH_IMMUTABLE.getCode());

        // DB 原值未动 (事务内无半更新)
        ProcessManaged db = processManagedMapper.selectById(created.getId());
        assertThat(db.getName()).isEqualTo("myapp");
        assertThat(db.getDeployPath()).isEqualTo("/opt/myapp");
    }

    @Test
    void update_deployPathEmptyString_rejected() {
        // V31: 空串 ≠ 原值 → 拒 (覆盖前端漏传空串直调 API 的场景, §1.5)
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        ProcessManaged created = processManagedService.create(
                draft("myapp", host, account, ProcessEntryMode.RUNNING));

        ProcessManaged patch = new ProcessManaged();
        patch.setDeployPath("");

        assertThatThrownBy(() -> processManagedService.update(created.getId(), patch))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_DEPLOY_PATH_IMMUTABLE.getCode());
    }

    @Test
    void update_rename_duplicateRejected() {
        // 同 host 下已存在同名 → 拒绝 (排除自身外唯一)
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        processManagedService.create(draft("myapp", host, account, ProcessEntryMode.RUNNING));
        ProcessManaged second = processManagedService.create(
                draft("myapp-2", host, account, ProcessEntryMode.RUNNING));

        ProcessManaged patch = new ProcessManaged();
        patch.setName("myapp");

        assertThatThrownBy(() -> processManagedService.update(second.getId(), patch))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_NAME_DUPLICATE.getCode());
    }

    @Test
    void update_rename_sameNameKept() {
        // 改回自身当前名字 (同 host 同名但就是自己) → 不拒绝
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        ProcessManaged created = processManagedService.create(
                draft("myapp", host, account, ProcessEntryMode.RUNNING));

        ProcessManaged patch = new ProcessManaged();
        patch.setName("myapp");
        ProcessManaged updated = processManagedService.update(created.getId(), patch);

        assertThat(updated.getName()).isEqualTo("myapp");
    }

    @Test
    void update_rename_blankRejected() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        ProcessManaged created = processManagedService.create(
                draft("myapp", host, account, ProcessEntryMode.RUNNING));

        ProcessManaged patch = new ProcessManaged();
        patch.setName("   ");

        assertThatThrownBy(() -> processManagedService.update(created.getId(), patch))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_NAME_INVALID.getCode());
    }

    @Test
    void delete_draft_ok() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        ProcessManaged created = processManagedService.create(
                draft("myapp", host, account, ProcessEntryMode.RUNNING));

        processManagedService.delete(created.getId());

        assertThatThrownBy(() -> processManagedService.getById(created.getId()))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_NOT_FOUND.getCode());
    }

    @Test
    void delete_activeState_forceOk() {
        // v4: 任何状态 (含 ACTIVE) 都允许强制删除 — 删除后平台不再接管, 进程可能仍在远端运行 (孤儿)
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        ProcessManaged created = processManagedService.create(
                draft("myapp", host, account, ProcessEntryMode.RUNNING));

        // 直接 mapper 强制改成 ACTIVE 模拟已绑 PID (Service.update 不接受业务态字段)
        ProcessManaged raw = processManagedService.getById(created.getId());
        raw.setBusinessState(ProcessBusinessState.ACTIVE);
        raw.setMainPid(12345);
        processManagedMapper.updateById(raw);

        processManagedService.delete(created.getId());

        assertThatThrownBy(() -> processManagedService.getById(created.getId()))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_NOT_FOUND.getCode());
    }

    @Test
    void delete_stoppedState_ok() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        ProcessManaged created = processManagedService.create(
                draft("myapp", host, account, ProcessEntryMode.RUNNING));
        ProcessManaged raw = processManagedService.getById(created.getId());
        raw.setBusinessState(ProcessBusinessState.STOPPED);
        processManagedMapper.updateById(raw);

        processManagedService.delete(created.getId());  // STOPPED 可删
    }

    @Test
    void page_filters_and_ordering() {
        Host host1 = createHost("10.0.0.1");
        Host host2 = createHost("10.0.0.2");
        HostAccount account1 = createAccount("10.0.0.1", "root", AccountType.ROOT);
        HostAccount account2 = createAccount("10.0.0.2", "root", AccountType.ROOT);

        processManagedService.create(draft("myapp1", host1, account1, ProcessEntryMode.RUNNING));
        ProcessManaged myapp2 = draft("myapp2", host1, account1, ProcessEntryMode.PENDING);
        myapp2.setExecStart("bash /opt/myapp2/start.sh");
        processManagedService.create(myapp2);
        processManagedService.create(draft("redis", host2, account2, ProcessEntryMode.RUNNING));

        // 全量分页
        PageResult<ProcessManaged> all = processManagedService.page(
                PageQuery.defaultPage(), null, null, null, null, null, null, null);
        assertThat(all.records()).hasSize(3);

        // 按 host 过滤
        PageResult<ProcessManaged> byHost1 = processManagedService.page(
                PageQuery.defaultPage(), host1.getId(), null, null, null, null, null, null);
        assertThat(byHost1.records()).hasSize(2);

        // 按 entryMode 过滤
        PageResult<ProcessManaged> pending = processManagedService.page(
                PageQuery.defaultPage(), null, null, ProcessEntryMode.PENDING, null, null, null, null);
        assertThat(pending.records()).hasSize(1);
        assertThat(pending.records().get(0).getName()).isEqualTo("myapp2");

        // keyword 模糊匹配服务名
        PageResult<ProcessManaged> keyword = processManagedService.page(
                PageQuery.defaultPage(), null, null, null, null, "redis", null, null);
        assertThat(keyword.records()).hasSize(1);
        assertThat(keyword.records().get(0).getName()).isEqualTo("redis");

        // keyword 模糊匹配部署主机 IP (跨表) — "10.0.0.2" 命中 host2 → redis
        PageResult<ProcessManaged> byIp = processManagedService.page(
                PageQuery.defaultPage(), null, null, null, null, "10.0.0.2", null, null);
        assertThat(byIp.records()).hasSize(1);
        assertThat(byIp.records().get(0).getName()).isEqualTo("redis");

        // keyword 模糊匹配启动账号用户名 (跨表) — "root" 命中两个账号 → 3 条全中
        PageResult<ProcessManaged> byUser = processManagedService.page(
                PageQuery.defaultPage(), null, null, null, null, "root", null, null);
        assertThat(byUser.records()).hasSize(3);
    }

    @Test
    void page_portFilter_anyNoneEq() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);

        // 端口造数 (底层三态, UI 合并 NULL/[] 为「未知」): ACTIVE+[] / ACTIVE+对象数组 /
        // ACTIVE+NULL=运行中未监听 / STOPPED+NULL=非运行行 (列上显示 "-", 不参与端口筛选)
        setActivePorts(draft("app-none", host, account, ProcessEntryMode.RUNNING), "[]");
        setActivePorts(draft("app-8080", host, account, ProcessEntryMode.RUNNING),
                "[{\"ip\":\"0.0.0.0\",\"port\":8080}]");
        setActivePorts(draft("app-9090", host, account, ProcessEntryMode.RUNNING),
                "[{\"ip\":\"0.0.0.0\",\"port\":9090}]");
        setActivePorts(draft("app-nocollect", host, account, ProcessEntryMode.RUNNING), null);
        ProcessManaged stopped = processManagedService.create(
                draft("app-stopped", host, account, ProcessEntryMode.RUNNING));
        ProcessManaged rawStopped = processManagedService.getById(stopped.getId());
        rawStopped.setBusinessState(ProcessBusinessState.STOPPED);
        processManagedMapper.updateById(rawStopped);

        // ANY: 有监听 = 8080/9090 两行; NULL 与 [] 都不命中
        PageResult<ProcessManaged> any = processManagedService.page(
                PageQuery.defaultPage(), null, null, null, null, null, null, null, null,
                PortFilterMode.ANY, null);
        assertThat(any.records()).extracting(ProcessManaged::getName)
                .containsExactlyInAnyOrder("app-8080", "app-9090");

        // NONE: 未知(未监听) = ACTIVE 且 NULL 或 [] (合并口径) → app-none + app-nocollect;
        // STOPPED 行虽也是 NULL 但列上显示 "-", 不参与
        PageResult<ProcessManaged> none = processManagedService.page(
                PageQuery.defaultPage(), null, null, null, null, null, null, null, null,
                PortFilterMode.NONE, null);
        assertThat(none.records()).extracting(ProcessManaged::getName)
                .containsExactlyInAnyOrder("app-none", "app-nocollect");

        // EQ: 包含指定端口 / 未命中空页
        PageResult<ProcessManaged> eq8080 = processManagedService.page(
                PageQuery.defaultPage(), null, null, null, null, null, null, null, null,
                PortFilterMode.EQ, 8080);
        assertThat(eq8080.records()).extracting(ProcessManaged::getName)
                .containsExactly("app-8080");
        PageResult<ProcessManaged> eqMiss = processManagedService.page(
                PageQuery.defaultPage(), null, null, null, null, null, null, null, null,
                PortFilterMode.EQ, 9999);
        assertThat(eqMiss.records()).isEmpty();

        // EQ 端口号越界 → 校验拒绝
        assertThatThrownBy(() -> processManagedService.page(
                PageQuery.defaultPage(), null, null, null, null, null, null, null, null,
                PortFilterMode.EQ, 70000))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.VALIDATION_ERROR.getCode());
    }

    @Test
    void page_uptimeSort_durationOrder_nullRowsLast() {
        // 「已运行」排序契约 (2026-10-27): 时长 = now - process_start_time,
        // 仅 ACTIVE 有 start_time (v3 身份不变量), 无身份行两个方向都垫底
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);

        ProcessManaged oldRun = processManagedService.create(
                draft("svc-old", host, account, ProcessEntryMode.RUNNING));
        ProcessManaged newRun = processManagedService.create(
                draft("svc-new", host, account, ProcessEntryMode.RUNNING));
        ProcessManaged stopped = processManagedService.create(
                draft("svc-stopped", host, account, ProcessEntryMode.RUNNING));

        // 直接 mapper 置态 + 身份 (绕过 service apply 语义, 与本类既有用例同法):
        // old 启动于 30 天前 (跑得最久) / new 启动于 1 小时前 (刚启动) / stopped 无身份
        markActiveWithStartTime(oldRun, Instant.now().minus(Duration.ofDays(30)));
        markActiveWithStartTime(newRun, Instant.now().minus(Duration.ofHours(1)));
        markStopped(stopped);

        // 时长降序 (asc=false 缺省): 最久在前 → old, new, "-" 垫底
        PageResult<ProcessManaged> durationDesc = processManagedService.page(
                new PageQuery(1L, 10L, "uptime", false),
                null, null, null, null, null, null, null);
        assertThat(durationDesc.records()).extracting(ProcessManaged::getName)
                .containsExactly("svc-old", "svc-new", "svc-stopped");

        // 时长升序 (asc=true): 刚启动在前 → new, old, "-" 仍垫底
        PageResult<ProcessManaged> durationAsc = processManagedService.page(
                new PageQuery(1L, 10L, "uptime", true),
                null, null, null, null, null, null, null);
        assertThat(durationAsc.records()).extracting(ProcessManaged::getName)
                .containsExactly("svc-new", "svc-old", "svc-stopped");
    }

    @Test
    void page_orderByNotWhitelisted_fallsBackToDefault_noSqlError() {
        // 白名单外 → 回默认 update_time DESC. 关键回归点: 改造前合法字符的未知列名
        // 会被 OrderItem 原样拼进 ORDER BY → DB unknown column 异常 (注入面同源)
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        processManagedService.create(draft("svc-a", host, account, ProcessEntryMode.RUNNING));
        processManagedService.create(draft("svc-b", host, account, ProcessEntryMode.RUNNING));

        // 未知列名 (合法字符, 不在语义白名单) — 若被透传, DB 直接报错
        PageResult<ProcessManaged> unknownColumn = processManagedService.page(
                new PageQuery(1L, 10L, "nonexistent_column", false),
                null, null, null, null, null, null, null);
        assertThat(unknownColumn.records()).hasSize(2);

        // 注入形状 — PageQuery 构造器归一化为 null, 同样回默认
        PageResult<ProcessManaged> injected = processManagedService.page(
                new PageQuery(1L, 10L, "(select sleep(3))", false),
                null, null, null, null, null, null, null);
        assertThat(injected.records()).hasSize(2);
    }

    /** uptime 排序用例造数: 置 ACTIVE + 写身份 start_time (getById 带乐观锁版本) */
    private void markActiveWithStartTime(ProcessManaged entity, Instant startTime) {
        ProcessManaged raw = processManagedService.getById(entity.getId());
        raw.setBusinessState(ProcessBusinessState.ACTIVE);
        raw.setMainPid(12345);
        raw.setProcessStartTime(startTime);
        processManagedMapper.updateById(raw);
    }

    /** uptime 排序用例造数: 置 STOPPED, 身份字段保持 NULL (页面显示 "-") */
    private void markStopped(ProcessManaged entity) {
        ProcessManaged raw = processManagedService.getById(entity.getId());
        raw.setBusinessState(ProcessBusinessState.STOPPED);
        processManagedMapper.updateById(raw);
    }

    @Test
    void listByHostId_returnsAll() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        processManagedService.create(draft("svc-a", host, account, ProcessEntryMode.RUNNING));
        ProcessManaged svcB = draft("svc-b", host, account, ProcessEntryMode.PENDING);
        svcB.setExecStart("bash /opt/svc-b/start.sh");
        processManagedService.create(svcB);

        List<ProcessManaged> list = processManagedService.listByHostId(host.getId());
        assertThat(list).hasSize(2);
    }

    // ============== 校验 ==============

    @Test
    void create_deployPathWithSpace_rejected() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);

        ProcessManaged entity = draft("myapp", host, account, ProcessEntryMode.RUNNING);
        entity.setDeployPath("/opt/my app");  // 含空格

        assertThatThrownBy(() -> processManagedService.create(entity))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_DEPLOY_PATH_INVALID.getCode());
    }

    @Test
    void create_deployPathWithShellMetachar_rejected() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);

        ProcessManaged entity = draft("myapp", host, account, ProcessEntryMode.RUNNING);
        entity.setDeployPath("/opt/my$app");  // 含 $

        assertThatThrownBy(() -> processManagedService.create(entity))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_DEPLOY_PATH_INVALID.getCode());
    }

    @Test
    void create_deployPathWithBacktick_rejected() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);

        ProcessManaged entity = draft("myapp", host, account, ProcessEntryMode.RUNNING);
        entity.setDeployPath("/opt/my`app`");

        assertThatThrownBy(() -> processManagedService.create(entity))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_DEPLOY_PATH_INVALID.getCode());
    }

    @Test
    void create_emptyPatterns_draftAllowed() {
        // v2.3: 特征允许为空 — 先建无特征草稿, 到详情页「特征匹配」再测试/保存/绑定;
        // 空数组归一化为 null (库里不落 "[]"), 完整校验留在特征保存入口 (updateMatchPatterns)
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);

        ProcessManaged entity = draft("myapp", host, account, ProcessEntryMode.RUNNING);
        entity.setMatchPatternsJson(JsonUtils.toJson(List.of()));

        ProcessManaged created = processManagedService.create(entity);
        assertThat(created.getBusinessState()).isEqualTo(ProcessBusinessState.DRAFT);
        assertThat(created.getMatchPatternsJson()).isNull();
    }

    @Test
    void create_duplicateNameUnderSameHost_rejected() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        processManagedService.create(draft("myapp", host, account, ProcessEntryMode.RUNNING));

        assertThatThrownBy(() -> processManagedService.create(
                draft("myapp", host, account, ProcessEntryMode.RUNNING)))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_NAME_DUPLICATE.getCode());
    }

    @Test
    void create_duplicatePathUnderSameHostAccount_rejected() {
        // V31: 同 host 同账号下同路径不同名 — 撞路径唯一 (导入两行不同名同路径就是这种形状)
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        processManagedService.create(draft("myapp", host, account, ProcessEntryMode.RUNNING));

        ProcessManaged second = draft("myapp-2", host, account, ProcessEntryMode.RUNNING);
        second.setDeployPath("/opt/myapp");              // 显式同路径 (draft 按 name 拼路径, 必须覆盖)

        assertThatThrownBy(() -> processManagedService.create(second))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_DEPLOY_PATH_DUPLICATE.getCode());
    }

    @Test
    void create_samePathDifferentAccountUnderSameHost_ok() {
        // V31: 路径唯一域 = (host_id, account_id, deploy_path) —
        // 一台机器不同账号下相同目录 (如各自 home 下的同名目录) 合法, 与 V26 name 收窄同逻辑
        Host host = createHost("10.0.0.1");
        HostAccount account1 = createAccount("10.0.0.1", "root", AccountType.ROOT);
        HostAccount account2 = createAccount("10.0.0.1", "appuser", AccountType.NORMAL);

        processManagedService.create(draft("myapp", host, account1, ProcessEntryMode.RUNNING));
        ProcessManaged second = draft("myapp-2", host, account2, ProcessEntryMode.RUNNING);
        second.setDeployPath("/opt/myapp");              // 显式同路径 (draft 按 name 拼路径, 必须覆盖)
        processManagedService.create(second);

        assertThat(second.getId()).isNotBlank();
        assertThat(second.getAccountId()).isEqualTo(account2.getId());
    }

    @Test
    void create_sameNameDifferentHost_ok() {
        Host host1 = createHost("10.0.0.1");
        Host host2 = createHost("10.0.0.2");
        HostAccount account1 = createAccount("10.0.0.1", "root", AccountType.ROOT);
        HostAccount account2 = createAccount("10.0.0.2", "root", AccountType.ROOT);

        // 同名不同 host — 应允许 (uk_host_account_name 是 (host_id, account_id, name) 复合唯一)
        processManagedService.create(draft("myapp", host1, account1, ProcessEntryMode.RUNNING));
        ProcessManaged second = processManagedService.create(
                draft("myapp", host2, account2, ProcessEntryMode.RUNNING));

        assertThat(second.getId()).isNotBlank();
    }

    @Test
    void create_sameNameDifferentAccountUnderSameHost_ok() {
        // V26: 唯一域收窄到 (host_id, account_id, name) —
        // 一台机器不同用户在不同目录运行同名实例是合法的
        Host host = createHost("10.0.0.1");
        HostAccount account1 = createAccount("10.0.0.1", "root", AccountType.ROOT);
        HostAccount account2 = createAccount("10.0.0.1", "appuser", AccountType.NORMAL);

        processManagedService.create(draft("myapp", host, account1, ProcessEntryMode.RUNNING));
        ProcessManaged second = processManagedService.create(
                draft("myapp", host, account2, ProcessEntryMode.RUNNING));

        assertThat(second.getId()).isNotBlank();
        assertThat(second.getAccountId()).isEqualTo(account2.getId());
    }

    @Test
    void create_trailingSlash_normalized() {
        // V31 归一化: 尾部 '/' (含连续多根) 剥掉落库 — /a/b/ 与 /a/b 物理同目录,
        // 身份必须收敛到同一串; 根目录 "/" 保留
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);

        ProcessManaged entity = draft("myapp", host, account, ProcessEntryMode.RUNNING);
        entity.setDeployPath("/opt/myapp///");

        ProcessManaged created = processManagedService.create(entity);
        assertThat(created.getDeployPath()).isEqualTo("/opt/myapp");

        ProcessManaged reloaded = processManagedService.getById(created.getId());
        assertThat(reloaded.getDeployPath()).isEqualTo("/opt/myapp");
    }

    @Test
    void create_trailingSlashDuplicate_rejected() {
        // V31 归一化与查重的顺序契约: 先归一化再查重 —
        // 已存 /opt/myapp 时再建 /opt/myapp/ 必须命中 30_088 (物理同目录不可二次纳管)
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        processManagedService.create(draft("myapp", host, account, ProcessEntryMode.RUNNING));

        ProcessManaged second = draft("myapp-2", host, account, ProcessEntryMode.RUNNING);
        second.setDeployPath("/opt/myapp/");

        assertThatThrownBy(() -> processManagedService.create(second))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_DEPLOY_PATH_DUPLICATE.getCode());
    }

    @Test
    void create_pendingWithoutExecStart_rejected() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);

        ProcessManaged entity = draft("myapp", host, account, ProcessEntryMode.PENDING);
        entity.setExecStart(null);  // pending 模式必须填

        assertThatThrownBy(() -> processManagedService.create(entity))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_EXEC_START_REQUIRED.getCode());
    }

    @Test
    void create_disabledHost_rejected() {
        Host host = createHost("10.0.0.1");
        host.setStatus(HostStatus.DISABLED);
        hostMapper.updateById(host);
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);

        ProcessManaged entity = draft("myapp", host, account, ProcessEntryMode.RUNNING);

        assertThatThrownBy(() -> processManagedService.create(entity))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_HOST_DISABLED.getCode());
    }

    @Test
    void create_accountNotBelong_rejected() {
        Host host1 = createHost("10.0.0.1");
        Host host2 = createHost("10.0.0.2");
        HostAccount account2 = createAccount("10.0.0.2", "root", AccountType.ROOT);

        ProcessManaged entity = draft("myapp", host1, account2, ProcessEntryMode.RUNNING);
        // account2 归属 host2, 但 entity.hostId = host1 → 应拒绝

        assertThatThrownBy(() -> processManagedService.create(entity))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_ACCOUNT_NOT_BELONG.getCode());
    }

    @Test
    void getById_notFound_throws() {
        assertThatThrownBy(() -> processManagedService.getById("non-existent"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_NOT_FOUND.getCode());
    }

    // ============== 级联删除 ==============

    @Test
    void cascade_hostDelete_clearsProcessManaged() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        processManagedService.create(draft("svc-a", host, account, ProcessEntryMode.RUNNING));
        processManagedService.create(draft("svc-b", host, account, ProcessEntryMode.RUNNING));

        hostService.delete(host.getId());

        assertThat(processManagedService.listByHostId(host.getId())).isEmpty();
    }

    @Test
    void cascade_accountDelete_clearsProcessManaged() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        processManagedService.create(draft("svc-a", host, account, ProcessEntryMode.RUNNING));

        accountService.delete(host.getId(), account.getId());

        assertThat(processManagedService.listByAccountId(account.getId())).isEmpty();
    }

    // ============== v3: 启动命令执行后命中候选=1 → applyStartAutoBind ==============

    @Test
    void applyStartAutoBind_writesMainPidAndIdentity_marksActive() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        ProcessManaged entity = processManagedService.create(draft("myapp", host, account, ProcessEntryMode.RUNNING));

        ProcessCandidate winner = new ProcessCandidate(12345, 0, "root", "/opt/myapp", "/opt/myapp",
                "10:24", "01:23", "java -jar myapp.jar");
        ProcessCandidate.Meta meta = new ProcessCandidate.Meta("root", "/opt/myapp",
                Instant.ofEpochSecond(1787846656L), "java -jar myapp.jar");

        ProcessManaged bound = processManagedService.applyStartAutoBind(entity.getId(), 1,
                LastChangeCode.START_MATCH_ACTIVE, "启动成功, 已自动绑定 PID=12345", winner, meta, false);

        assertThat(bound.getBusinessState()).isEqualTo(ProcessBusinessState.ACTIVE);
        assertThat(bound.getMainPid()).isEqualTo(12345);
        // 身份字段填充 (user=ps 列, cwd/startTime/cmdline=/proc meta)
        assertThat(bound.getProcessUser()).isEqualTo("root");
        assertThat(bound.getProcessCwd()).isEqualTo("/opt/myapp");
        assertThat(bound.getProcessStartTime()).isEqualTo(Instant.ofEpochSecond(1787846656L));
        assertThat(bound.getPinnedCmdline()).isEqualTo("java -jar myapp.jar");
        assertThat(bound.getLastMatchCount()).isEqualTo(1);
        assertThat(bound.getLastChangeCode()).isEqualTo(LastChangeCode.START_MATCH_ACTIVE);
        // 首次接管语义: 不计重绑 (对齐 BIND_FIRST)
        assertThat(bound.getLastRestartAt()).isNull();
        assertThat(bound.getLastRestartCount()).isEqualTo(0);
        // 正常启动 → debug_running=false (显式 false 落库, 区别于 null 非平台启动)
        assertThat(bound.getDebugRunning()).isFalse();
        // 必须真正写库 (mainPid 字段 updateStrategy=ALWAYS)
        ProcessManaged db = processManagedMapper.selectById(entity.getId());
        assertThat(db.getBusinessState()).isEqualTo(ProcessBusinessState.ACTIVE);
        assertThat(db.getMainPid()).isEqualTo(12345);
        assertThat(db.getProcessCwd()).isEqualTo("/opt/myapp");
        assertThat(db.getDebugRunning()).isFalse();
    }

    @Test
    void applyStartAutoBind_debugStart_writesDebugRunningTrue() {
        // 调试启动 (2026-09-10): debug_running=true 落库 → 前端展示 DEBUG 徽标 + banner
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        ProcessManaged entity = processManagedService.create(draft("myapp", host, account, ProcessEntryMode.RUNNING));

        ProcessCandidate winner = new ProcessCandidate(12345, 0, "root", "/opt/myapp", "/opt/myapp",
                "10:24", "01:23", "java -jar myapp.jar");
        ProcessCandidate.Meta meta = new ProcessCandidate.Meta("root", "/opt/myapp",
                Instant.ofEpochSecond(1787846656L), "java -jar myapp.jar");

        ProcessManaged bound = processManagedService.applyStartAutoBind(entity.getId(), 1,
                LastChangeCode.START_MATCH_ACTIVE, "调试启动成功", winner, meta, true);

        assertThat(bound.getDebugRunning()).isTrue();
        ProcessManaged db = processManagedMapper.selectById(entity.getId());
        assertThat(db.getDebugRunning()).isTrue();

        // 排障完成 → 正常模式重启 (同一 apply 入口 debug=false) → 标记翻回 false
        ProcessManaged rebound = processManagedService.applyStartAutoBind(entity.getId(), 1,
                LastChangeCode.START_MATCH_ACTIVE, "恢复正常启动", winner, meta, false);
        assertThat(rebound.getDebugRunning()).isFalse();
    }

    @Test
    void applyStartAutoBind_winnerNull_keepsMainPidNull() {
        // 防御: winner 为空时 (理论上 matchCount=1 必带 winner, 防御性) 不写 main_pid 也不崩
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        ProcessManaged entity = processManagedService.create(draft("myapp", host, account, ProcessEntryMode.RUNNING));

        ProcessManaged bound = processManagedService.applyStartAutoBind(entity.getId(), 1,
                LastChangeCode.START_MATCH_ACTIVE, "启动成功", null, null, false);

        assertThat(bound.getBusinessState()).isEqualTo(ProcessBusinessState.ACTIVE);
        assertThat(bound.getMainPid()).isNull();
    }

    // ============== 调试启动标记生命周期 + 最近探活时间 (2026-09-10) ==============

    @Test
    void debugRunning_clearedOnStopAndOnTerminalApplyPaths() {
        // 调试启动标记生命周期 (2026-09-10): 任期语义 — 离开 ACTIVE (停止成功/判死) 清空;
        // confirm-bind 强绑置 null 的用例在 ProcessManagedSshIT (需要 sshd stub)
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        ProcessManaged entity = processManagedService.create(draft("myapp", host, account, ProcessEntryMode.RUNNING));

        ProcessCandidate winner = new ProcessCandidate(12345, 0, "root", "/opt/myapp", "/opt/myapp",
                "10:24", "01:23", "java -jar myapp.jar");
        processManagedService.applyStartAutoBind(entity.getId(), 1,
                LastChangeCode.START_MATCH_ACTIVE, "调试启动", winner, null, true);
        assertThat(processManagedMapper.selectById(entity.getId()).getDebugRunning()).isTrue();

        // 停止成功 → clearIdentity 清调试标记 (置 null 落库)
        processManagedService.applyStopResult(entity.getId(), LastChangeCode.STOPPED_BY_USER, "已停止");
        assertThat(processManagedMapper.selectById(entity.getId()).getDebugRunning()).isNull();

        // 探活判死 (PROCESS_DIED) 同样走 clearIdentity → 保持 null (若曾为 true 也被清)
        processManagedService.applyHealthCheckFailed(entity.getId(), 0,
                LastChangeCode.PROCESS_DIED, "进程已死");
        assertThat(processManagedMapper.selectById(entity.getId()).getDebugRunning()).isNull();
    }

    @Test
    void lastHealthCheckAt_updatedOnProbeConclusions_clearedNever() {
        // 最近探活时间: ALIVE/REBIND/FAILED 结论都刷新 (探活是"拿到答案"); null = 从未探活
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        ProcessManaged entity = processManagedService.create(draft("myapp", host, account, ProcessEntryMode.RUNNING));

        assertThat(processManagedMapper.selectById(entity.getId()).getLastHealthCheckAt()).isNull();

        ProcessCandidate.Meta meta = new ProcessCandidate.Meta("root", "/opt/myapp",
                Instant.ofEpochSecond(1787846656L), "java -jar myapp.jar");
        processManagedService.applyHealthCheckAlive(entity.getId(), meta, "运行正常");
        Instant aliveAt = processManagedMapper.selectById(entity.getId()).getLastHealthCheckAt();
        assertThat(aliveAt).isNotNull();

        // 判死也刷新 (进程死亡是探测的成功答案)
        processManagedService.applyHealthCheckFailed(entity.getId(), 0,
                LastChangeCode.PROCESS_DIED, "进程已死");
        Instant failedAt = processManagedMapper.selectById(entity.getId()).getLastHealthCheckAt();
        assertThat(failedAt).isNotNull();
        assertThat(failedAt).isAfterOrEqualTo(aliveAt);
    }

    // ============== 工具方法 ==============

    /** 造端口筛选测试行: create 后直改 ACTIVE + 指定端口 JSON (绕过探活链路, 直测 page 口径). */
    private void setActivePorts(ProcessManaged draft, String portsJson) {
        ProcessManaged created = processManagedService.create(draft);
        ProcessManaged raw = processManagedService.getById(created.getId());
        raw.setBusinessState(ProcessBusinessState.ACTIVE);
        raw.setListeningPortsJson(portsJson);
        processManagedMapper.updateById(raw);
    }

    private static ProcessManaged draft(String name, Host host, HostAccount account,
                                         ProcessEntryMode entryMode) {
        ProcessManaged entity = new ProcessManaged();
        entity.setHostId(host.getId());
        entity.setAccountId(account.getId());
        entity.setName(name);
        entity.setEntryMode(entryMode);
        entity.setDeployPath("/opt/" + name);
        entity.setMatchPatternsJson(JsonUtils.toJson(DEFAULT_PATTERNS));
        return entity;
    }
}
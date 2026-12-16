package io.github.alablan.stoneplus.it.systemd;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.enums.LabelMatchMode;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.process.entity.ProcessLabel;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.service.IProcessLabelService;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.systemd.entity.SystemdEntryMode;
import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import io.github.alablan.stoneplus.systemd.entity.SystemdServiceState;
import io.github.alablan.stoneplus.systemd.mapper.SystemdLabelRelationMapper;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdUnitSnapshot;
import io.github.alablan.stoneplus.systemd.mapper.SystemdServiceMapper;
import io.github.alablan.stoneplus.systemd.service.ISystemdService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * systemd 服务纳管 CRUD + 校验 + 级联 IT.
 * <p>
 * 覆盖:
 * <ul>
 *     <li>基础 CRUD (create / getById / update / delete / page / listAll)</li>
 *     <li>字段默认填充 (serviceState=UNKNOWN / 快照字段全 NULL)</li>
 *     <li>校验: unit 名非法拒绝 (30_091) / 同主机重复拒绝 (30_092)</li>
 *     <li>校验: DISABLED host 拒绝 / account.hostId 必须匹配</li>
 *     <li>校验: RUNNING 拒绝删除 (30_099), 其他状态可删</li>
 *     <li>标签: 全量替换 + 共用标签定义 (删标签清两张关联表 / usage 两表求和)</li>
 *     <li>级联: host 删除 / account 删除 → systemd_service 同步清</li>
 * </ul>
 *
 * @author Yanglf
 */
class SystemdServiceIT extends IntegrationTestBase {

    @Autowired
    private ISystemdService systemdService;

    @Autowired
    private SystemdServiceMapper systemdServiceMapper;

    @Autowired
    private SystemdLabelRelationMapper systemdLabelRelationMapper;

    @Autowired
    private IProcessLabelService processLabelService;

    // ============== 基础 CRUD ==============

    @Test
    void create_then_getById_roundTrip() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);

        SystemdService created = systemdService.create(
                entity(host, account, "nginx.service"), null);

        assertThat(created.getId()).isNotBlank();
        assertThat(created.getServiceState()).isEqualTo(SystemdServiceState.UNKNOWN);
        assertThat(created.getLoadState()).isNull();
        assertThat(created.getUnitFileState()).isNull();
        assertThat(created.getSubState()).isNull();
        assertThat(created.getMainPid()).isNull();
        assertThat(created.getDescription()).isNull();
        assertThat(created.getLastChangeCode()).isNull();
        assertThat(created.getLastChangeMessage()).isNull();
        assertThat(created.getLastSyncAt()).isNull();
        assertThat(created.getCreateTime()).isNotNull();
        assertThat(created.getCreateBy()).isEqualTo("system");

        SystemdService loaded = systemdService.getById(created.getId());
        assertThat(loaded.getUnitName()).isEqualTo("nginx.service");
    }

    @Test
    void create_templateInstanceUnit_ok() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);

        // 含 @ 的模板实例是合法 unit 名
        SystemdService created = systemdService.create(
                entity(host, account, "getty@tty1.service"), null);
        assertThat(created.getId()).isNotBlank();
    }

    @Test
    void update_whitelistFieldsOnly() {
        Host host = createHost("10.0.0.1");
        HostAccount root = createAccount("10.0.0.1", "root", AccountType.ROOT);
        HostAccount ops = createAccount("10.0.0.1", "ops", AccountType.SUDO_NOPASS);
        SystemdService created = systemdService.create(entity(host, root, "nginx.service"), null);

        SystemdService patch = new SystemdService();
        patch.setAccountId(ops.getId());
        patch.setUnitName("nginx-v2.service");

        SystemdService updated = systemdService.update(created.getId(), patch);

        assertThat(updated.getAccountId()).isEqualTo(ops.getId());
        assertThat(updated.getUnitName()).isEqualTo("nginx-v2.service");
        assertThat(updated.getHostId()).isEqualTo(host.getId());
    }

    @Test
    void update_accountNotBelong_rejected() {
        Host host1 = createHost("10.0.0.1");
        Host host2 = createHost("10.0.0.2");
        HostAccount account1 = createAccount("10.0.0.1", "root", AccountType.ROOT);
        HostAccount account2 = createAccount("10.0.0.2", "root", AccountType.ROOT);
        SystemdService created = systemdService.create(entity(host1, account1, "nginx.service"), null);

        SystemdService patch = new SystemdService();
        patch.setAccountId(account2.getId());  // 归属 host2, 与服务的 host1 不符

        assertThatThrownBy(() -> systemdService.update(created.getId(), patch))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_ACCOUNT_NOT_BELONG.getCode());
    }

    @Test
    void delete_unknownState_ok() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        SystemdService created = systemdService.create(entity(host, account, "nginx.service"), null);

        systemdService.delete(created.getId());

        assertThatThrownBy(() -> systemdService.getById(created.getId()))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.SYSTEMD_SERVICE_NOT_FOUND.getCode());
    }

    @Test
    void delete_runningState_forceOk() {
        // v4: 任何状态 (含 RUNNING) 可强制删除 — unit 由 systemd 托管, 删除记录只是平台不再管理
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        SystemdService created = systemdService.create(entity(host, account, "nginx.service"), null);

        // 直接 mapper 强制改成 RUNNING 模拟已同步出运行态 (Service.update 不接受业务态字段)
        SystemdService raw = systemdService.getById(created.getId());
        raw.setServiceState(SystemdServiceState.RUNNING);
        raw.setMainPid(1234);
        systemdServiceMapper.updateById(raw);

        systemdService.delete(created.getId());

        assertThatThrownBy(() -> systemdService.getById(created.getId()))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.SYSTEMD_SERVICE_NOT_FOUND.getCode());
    }

    @Test
    void page_filters_and_keyword() {
        Host host1 = createHost("10.0.0.1");
        Host host2 = createHost("10.0.0.2");
        HostAccount account1 = createAccount("10.0.0.1", "root", AccountType.ROOT);
        HostAccount account2 = createAccount("10.0.0.2", "ops", AccountType.SUDO_NOPASS);

        systemdService.create(entity(host1, account1, "nginx.service"), null);
        systemdService.create(entity(host1, account1, "redis.service"), null);
        systemdService.create(entity(host2, account2, "mysql.service"), null);

        PageResult<SystemdService> all = systemdService.page(
                PageQuery.defaultPage(), null, null, null, null, null, null);
        assertThat(all.records()).hasSize(3);

        PageResult<SystemdService> byHost1 = systemdService.page(
                PageQuery.defaultPage(), host1.getId(), null, null, null, null, null);
        assertThat(byHost1.records()).hasSize(2);

        // keyword 模糊匹配 unit 名
        PageResult<SystemdService> keyword = systemdService.page(
                PageQuery.defaultPage(), null, null, null, "redis", null, null);
        assertThat(keyword.records()).hasSize(1);
        assertThat(keyword.records().get(0).getUnitName()).isEqualTo("redis.service");

        // keyword 模糊匹配主机 IP (跨表)
        PageResult<SystemdService> byIp = systemdService.page(
                PageQuery.defaultPage(), null, null, null, "10.0.0.2", null, null);
        assertThat(byIp.records()).hasSize(1);
        assertThat(byIp.records().get(0).getUnitName()).isEqualTo("mysql.service");

        // keyword 模糊匹配账号用户名 (跨表)
        PageResult<SystemdService> byUser = systemdService.page(
                PageQuery.defaultPage(), null, null, null, "ops", null, null);
        assertThat(byUser.records()).hasSize(1);

        // 按状态过滤
        PageResult<SystemdService> byState = systemdService.page(
                PageQuery.defaultPage(), null, null, SystemdServiceState.UNKNOWN, null, null, null);
        assertThat(byState.records()).hasSize(3);
    }

    @Test
    void page_labelMatch_all_and_any() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        var l1 = processLabelService.create(label("match-all-a"));
        var l2 = processLabelService.create(label("match-all-b"));

        // svc1: l1+l2 / svc2: 仅 l1 / svc3: 无标签
        var svc1 = systemdService.create(entity(host, account, "a.service"), null);
        var svc2 = systemdService.create(entity(host, account, "b.service"), null);
        systemdService.create(entity(host, account, "c.service"), null);
        systemdService.updateLabels(svc1.getId(), List.of(l1.getId(), l2.getId()));
        systemdService.updateLabels(svc2.getId(), List.of(l1.getId()));

        // ANY 并集: 含 l1 或 l2 → svc1 + svc2
        PageResult<SystemdService> any = systemdService.page(
                PageQuery.defaultPage(), null, null, null, null,
                List.of(l1.getId(), l2.getId()), LabelMatchMode.ANY);
        assertThat(any.records()).extracting(SystemdService::getUnitName)
                .containsExactlyInAnyOrder("a.service", "b.service");

        // ALL 交集: 同时含 l1+l2 → 仅 svc1
        PageResult<SystemdService> all = systemdService.page(
                PageQuery.defaultPage(), null, null, null, null,
                List.of(l1.getId(), l2.getId()), LabelMatchMode.ALL);
        assertThat(all.records()).extracting(SystemdService::getUnitName)
                .containsExactly("a.service");

        // ALL 交集: 含不存在标签 → 空页 (宽容, 不抛异常)
        PageResult<SystemdService> allMiss = systemdService.page(
                PageQuery.defaultPage(), null, null, null, null,
                List.of(l1.getId(), "no-such-label"), LabelMatchMode.ALL);
        assertThat(allMiss.records()).isEmpty();

        // ANY 并集: 含不存在标签 → 宽容, 命中部分仍返回
        PageResult<SystemdService> anyMiss = systemdService.page(
                PageQuery.defaultPage(), null, null, null, null,
                List.of(l1.getId(), "no-such-label"), LabelMatchMode.ANY);
        assertThat(anyMiss.records()).extracting(SystemdService::getUnitName)
                .containsExactlyInAnyOrder("a.service", "b.service");
    }

    @Test
    void listByState_and_listAll() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        systemdService.create(entity(host, account, "a.service"), null);
        SystemdService b = systemdService.create(entity(host, account, "b.service"), null);
        SystemdService raw = systemdService.getById(b.getId());
        raw.setServiceState(SystemdServiceState.RUNNING);
        systemdServiceMapper.updateById(raw);

        assertThat(systemdService.listAll()).hasSize(2);
        assertThat(systemdService.listByState(SystemdServiceState.RUNNING)).hasSize(1);
        assertThat(systemdService.listByState(SystemdServiceState.FAILED)).isEmpty();
        assertThat(systemdService.listByState(null)).hasSize(2);
    }

    // ============== 校验 ==============

    @Test
    void create_invalidUnitName_rejected() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);

        for (String bad : List.of("nginx;rm -rf /", "a$(reboot)", "-dash.service", ".hidden", "has space.service")) {
            assertThatThrownBy(() -> systemdService.create(entity(host, account, bad), null))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(ResultCode.SYSTEMD_UNIT_NAME_INVALID.getCode());
        }
    }

    @Test
    void create_duplicateUnitUnderSameHost_rejected() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        systemdService.create(entity(host, account, "nginx.service"), null);

        assertThatThrownBy(() -> systemdService.create(entity(host, account, "nginx.service"), null))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.SYSTEMD_UNIT_DUPLICATE.getCode());
    }

    @Test
    void create_sameUnitDifferentHost_ok() {
        Host host1 = createHost("10.0.0.1");
        Host host2 = createHost("10.0.0.2");
        HostAccount account1 = createAccount("10.0.0.1", "root", AccountType.ROOT);
        HostAccount account2 = createAccount("10.0.0.2", "root", AccountType.ROOT);

        systemdService.create(entity(host1, account1, "nginx.service"), null);
        SystemdService second = systemdService.create(entity(host2, account2, "nginx.service"), null);

        assertThat(second.getId()).isNotBlank();
    }

    @Test
    void create_disabledHost_rejected() {
        Host host = createHost("10.0.0.1");
        host.setStatus(HostStatus.DISABLED);
        hostMapper.updateById(host);
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);

        assertThatThrownBy(() -> systemdService.create(entity(host, account, "nginx.service"), null))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_HOST_DISABLED.getCode());
    }

    @Test
    void create_accountNotBelong_rejected() {
        Host host1 = createHost("10.0.0.1");
        Host host2 = createHost("10.0.0.2");
        HostAccount account2 = createAccount("10.0.0.2", "root", AccountType.ROOT);

        assertThatThrownBy(() -> systemdService.create(entity(host1, account2, "nginx.service"), null))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_ACCOUNT_NOT_BELONG.getCode());
    }

    @Test
    void getById_notFound_throws() {
        assertThatThrownBy(() -> systemdService.getById("non-existent"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.SYSTEMD_SERVICE_NOT_FOUND.getCode());
    }

    // ============== 标签 (共用服务标签定义, 独立关联表) ==============

    @Test
    void labels_bindAndReplace() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        String labelA = processLabelService.create(label("web")).getId();
        String labelB = processLabelService.create(label("core")).getId();

        SystemdService created = systemdService.create(
                entity(host, account, "nginx.service"), List.of(labelA));
        assertThat(systemdService.getLabelIds(created.getId())).containsExactly(labelA);

        // 全量替换: [A] → [B]
        systemdService.updateLabels(created.getId(), List.of(labelB));
        assertThat(systemdService.getLabelIds(created.getId())).containsExactly(labelB);

        // 清空
        systemdService.updateLabels(created.getId(), List.of());
        assertThat(systemdService.getLabelIds(created.getId())).isEmpty();

        // mapLabelIds 批量映射
        systemdService.updateLabels(created.getId(), List.of(labelA, labelB));
        Map<String, List<String>> map = systemdService.mapLabelIds(List.of(created.getId()));
        assertThat(map.get(created.getId())).containsExactlyInAnyOrder(labelA, labelB);
    }

    @Test
    void labels_deleteLabel_clearsBothRelationTables_andUsageSums() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        ProcessLabel shared = processLabelService.create(label("shared"));

        // 同一标签绑到 进程纳管 + systemd 纳管 各一条
        ProcessManaged process = new ProcessManaged();
        process.setHostId(host.getId());
        process.setAccountId(account.getId());
        process.setName("app");
        process.setEntryMode(ProcessEntryMode.RUNNING);
        process.setDeployPath("/opt/app");
        process.setMatchPatternsJson("[\"java\"]");
        processManagedService.create(process);
        processManagedService.updateLabels(process.getId(), List.of(shared.getId()));

        SystemdService service = systemdService.create(
                entity(host, account, "nginx.service"), List.of(shared.getId()));

        // usage = 两表之和
        assertThat(processLabelService.countUsage(shared.getId())).isEqualTo(2);

        // 删标签 → 两张关联表都清
        processLabelService.delete(shared.getId());
        assertThat(systemdLabelRelationMapper.countByLabelId(shared.getId())).isZero();
        assertThat(processManagedService.getLabelIds(process.getId())).isEmpty();
        assertThat(systemdService.getLabelIds(service.getId())).isEmpty();
    }

    // ============== 级联删除 ==============

    @Test
    void cascade_hostDelete_clearsSystemdServices() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        String labelId = processLabelService.create(label("web")).getId();
        SystemdService svcA = systemdService.create(entity(host, account, "a.service"), List.of(labelId));
        systemdService.create(entity(host, account, "b.service"), null);

        hostService.delete(host.getId());

        assertThat(systemdService.listByState(null)).isEmpty();
        // 标签关联也清 (RUNNING 校验不适用于级联)
        assertThat(systemdLabelRelationMapper.countByLabelId(labelId)).isZero();
        assertThat(svcA.getId()).isNotBlank();
    }

    @Test
    void cascade_accountDelete_clearsSystemdServices() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        systemdService.create(entity(host, account, "a.service"), null);

        accountService.delete(host.getId(), account.getId());

        assertThat(systemdService.listByState(null)).isEmpty();
    }

    // ============== 纳管入口模式 (entryMode) ==============

    @Test
    void create_withoutEntryMode_fallsBackToToInstall() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);

        SystemdService created = systemdService.create(entity(host, account, "nginx.service"), null);

        // 保守兜底: 未声明"远端已存在"就按"还没装"处理, 门禁上只放行探活
        assertThat(created.getEntryMode()).isEqualTo(SystemdEntryMode.TO_INSTALL);
    }

    @Test
    void create_existingEntryMode_persisted() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        SystemdService req = entity(host, account, "nginx.service");
        req.setEntryMode(SystemdEntryMode.EXISTING);

        SystemdService created = systemdService.create(req, null);

        assertThat(created.getEntryMode()).isEqualTo(SystemdEntryMode.EXISTING);
        // 两个入口的初始业务态一致 — 状态只由后续探活刷新, 不因入口而异
        assertThat(created.getServiceState()).isEqualTo(SystemdServiceState.UNKNOWN);
    }

    // ============== 同步结果与业务态正交 (失败可感知但状态不乱) ==============

    @Test
    void markSyncFailure_keepsServiceState_butRecordsError() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        SystemdService created = systemdService.create(
                entity(host, account, "nginx.service"), null);

        systemdService.markSyncFailure(created.getId(), "SYNC_CMD_FAILED",
                "systemctl show 失败: exit=127 stderr=command not found");

        SystemdService loaded = systemdService.getById(created.getId());
        // 核心约定: 失败不改业务态 (保"下次同步自愈"语义)
        assertThat(loaded.getServiceState()).isEqualTo(SystemdServiceState.UNKNOWN);
        // 但失败必须可见
        assertThat(loaded.getLastSyncSuccess()).isFalse();
        assertThat(loaded.getLastSyncError()).contains("exit=127");
        assertThat(loaded.getLastChangeCode()).isEqualTo("SYNC_CMD_FAILED");
        // lastSyncAt 语义是"最近一次成功探测时刻", 失败不应刷新
        assertThat(loaded.getLastSyncAt()).isNull();
    }

    @Test
    void markSyncFailure_doesNotClobberExistingState() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        SystemdService created = systemdService.create(
                entity(host, account, "nginx.service"), null);
        // 先造一个"运行中"的服务
        SystemdService raw = systemdService.getById(created.getId());
        raw.setServiceState(SystemdServiceState.RUNNING);
        systemdServiceMapper.updateById(raw);

        // 随后一次探活因 SSH 抖动失败
        systemdService.markSyncFailure(created.getId(), "SYNC_REJECTED", "SSH 连接超时");

        SystemdService loaded = systemdService.getById(created.getId());
        // 状态保持 RUNNING — 不能因为连不上就把运行中的服务显示成别的状态
        assertThat(loaded.getServiceState()).isEqualTo(SystemdServiceState.RUNNING);
        assertThat(loaded.getLastSyncSuccess()).isFalse();
        assertThat(loaded.getLastSyncError()).isEqualTo("SSH 连接超时");
    }

    @Test
    void applySnapshot_marksSyncSuccess_andClearsPreviousError() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        SystemdService created = systemdService.create(
                entity(host, account, "nginx.service"), null);
        systemdService.markSyncFailure(created.getId(), "SYNC_REJECTED", "SSH 连接超时");

        // 探活恢复: 拿到权威快照
        SystemdUnitSnapshot snapshot = new SystemdUnitSnapshot(
                "loaded", "active", "running", "enabled", 1234, "The nginx HTTP server");
        systemdService.applySnapshot(created.getId(), snapshot,
                SystemdServiceState.RUNNING, "SYNC_OK", "状态同步成功");

        SystemdService loaded = systemdService.getById(created.getId());
        assertThat(loaded.getServiceState()).isEqualTo(SystemdServiceState.RUNNING);
        assertThat(loaded.getLastSyncSuccess()).isTrue();
        assertThat(loaded.getLastSyncError()).isNull();   // 上次失败的告警必须清掉
        assertThat(loaded.getLastSyncAt()).isNotNull();
    }

    @Test
    void applySnapshot_untrackedUnit_isSyncSuccessNotFailure() {
        Host host = createHost("10.0.0.1");
        HostAccount account = createAccount("10.0.0.1", "root", AccountType.ROOT);
        SystemdService created = systemdService.create(
                entity(host, account, "nginx.service"), null);

        // unit 被删: 探测本身是成功的 (拿到了权威答案), 答案是"unit 没了"
        SystemdUnitSnapshot snapshot = new SystemdUnitSnapshot(
                "not-found", "inactive", "dead", null, null, null);
        systemdService.applySnapshot(created.getId(), snapshot,
                SystemdServiceState.UNTRACKED, "SYNC_UNTRACKED", "追踪丢失");

        SystemdService loaded = systemdService.getById(created.getId());
        assertThat(loaded.getServiceState()).isEqualTo(SystemdServiceState.UNTRACKED);
        // 不是同步失败 — 平台确实拿到了真相
        assertThat(loaded.getLastSyncSuccess()).isTrue();
        assertThat(loaded.getLastSyncError()).isNull();
    }

    // ============== 业务态门禁 (actionable) ==============

    @Test
    void actionableStates_onlyUnknownAndUntrackedAreProbeOnly() {
        assertThat(SystemdServiceState.UNKNOWN.actionable()).isFalse();
        assertThat(SystemdServiceState.UNTRACKED.actionable()).isFalse();
        assertThat(SystemdServiceState.RUNNING.actionable()).isTrue();
        assertThat(SystemdServiceState.STOPPED.actionable()).isTrue();
        assertThat(SystemdServiceState.FAILED.actionable()).isTrue();
        // TRANSIENT 归为可操作, 细粒度放行由各 op 的 allowTransient 决定
        assertThat(SystemdServiceState.TRANSIENT.actionable()).isTrue();
    }

    // ============== 工具方法 ==============

    private static SystemdService entity(Host host, HostAccount account, String unitName) {
        SystemdService entity = new SystemdService();
        entity.setHostId(host.getId());
        entity.setAccountId(account.getId());
        entity.setUnitName(unitName);
        return entity;
    }

    private static ProcessLabel label(String name) {
        ProcessLabel label = new ProcessLabel();
        label.setLabelName(name);
        return label;
    }
}

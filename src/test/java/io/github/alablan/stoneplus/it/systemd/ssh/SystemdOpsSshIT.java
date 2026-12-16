package io.github.alablan.stoneplus.it.systemd.ssh;

import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.ssh.core.OperationContext;

import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.systemd.controller.SystemdServiceController;
import io.github.alablan.stoneplus.systemd.dto.SystemdServiceCreateRequest;
import io.github.alablan.stoneplus.systemd.entity.SystemdEntryMode;
import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import io.github.alablan.stoneplus.systemd.entity.SystemdServiceState;
import io.github.alablan.stoneplus.systemd.mapper.SystemdServiceMapper;
import io.github.alablan.stoneplus.systemd.ops.restart.SystemdRestartConfig;
import io.github.alablan.stoneplus.systemd.ops.restart.SystemdRestartOperation;
import io.github.alablan.stoneplus.systemd.ops.start.SystemdStartConfig;
import io.github.alablan.stoneplus.systemd.ops.start.SystemdStartOperation;
import io.github.alablan.stoneplus.systemd.ops.statussync.SystemdStatusSyncConfig;
import io.github.alablan.stoneplus.systemd.ops.statussync.SystemdStatusSyncOperation;
import io.github.alablan.stoneplus.systemd.ops.stop.SystemdStopConfig;
import io.github.alablan.stoneplus.systemd.ops.stop.SystemdStopOperation;
import io.github.alablan.stoneplus.systemd.service.ISystemdService;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdCommands;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdProber.SystemdProbeException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * systemd 服务纳管 SSH IT (in-JVM sshd + CannedCommands).
 * <p>
 * 通过 {@code SshTaskPipeline.execute(op, config, ctx)} 同步执行完整 op 链路:
 * TargetResolver → createTask → doExecute → ResultHandler.onSuccess/onFailure → ItemWriter.
 * <p>
 * 覆盖:
 * <ul>
 *     <li>statusSync: active→RUNNING / inactive→STOPPED / failed→FAILED / not-found→UNTRACKED</li>
 *     <li>statusSync 探测失败: systemctl show exit!=0 → markSyncFailure (业务态不变)</li>
 *     <li>start 成功: systemctl start exit 0 + show active → RUNNING + START_OK</li>
 *     <li>start sudo 认证失败: stderr 含 "incorrect password" → onFailure + START_AUTH_FAILED</li>
 *     <li>stop 成功: systemctl stop exit 0 + show inactive → STOPPED + STOP_OK</li>
 *     <li>restart 成功: systemctl restart exit 0 + show active → RUNNING + RESTART_OK</li>
 *     <li>门禁: UNKNOWN (未探活) 拒绝 start, 业务态不动 + 失败原因落库</li>
 *     <li>discoverUnits 失败: systemctl exit 127 → 抛 SystemdProbeException (非 systemd 主机不能返空)</li>
 *     <li>discoverUnits 成功: 合并 list-units + list-unit-files (互相补字段 / 排他补 null / 按名排序)</li>
 *     <li>EXISTING 入口自动探活成功: controller 重查返回 RUNNING (守护 getById 重查动作)</li>
 *     <li>EXISTING 入口自动探活失败: 纳管仍 200 + UNKNOWN + lastSyncError 非空 (探活失败不阻断纳管)</li>
 * </ul>
 * <p>
 * 注: op item 持久化属异步任务 (GenericTaskWorker) 职责, 同步 pipeline 不写 —
 * 本类不覆盖; 需覆盖时走完整异步链路验证.
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
class SystemdOpsSshIT extends IntegrationTestBase {

    @Autowired
    private SystemdStatusSyncOperation statusSyncOp;
    @Autowired
    private SystemdStartOperation startOp;
    @Autowired
    private SystemdStopOperation stopOp;
    @Autowired
    private SystemdRestartOperation restartOp;
    @Autowired
    private ISystemdService systemdService;
    @Autowired
    private SystemdServiceMapper systemdServiceMapper;
    @Autowired
    private SystemdServiceController systemdServiceController;

    private static final String UNIT = "myapp.service";

    // ============== statusSync: 状态映射 ==============

    @Test
    void statusSync_active_mapsToRunning() {
        String serviceId = createService(SystemdServiceState.STOPPED);
        stubShowActive();

        sshdPipeline.execute(statusSyncOp, syncConfig(serviceId),
                OperationContext.system());

        SystemdService svc = systemdService.getById(serviceId);
        assertThat(svc.getServiceState()).isEqualTo(SystemdServiceState.RUNNING);
        assertThat(svc.getLoadState()).isEqualTo("loaded");
        assertThat(svc.getSubState()).isEqualTo("running");
        assertThat(svc.getLastChangeCode()).isEqualTo("SYNC_OK");
        // message = 枚举基句 (2026-09-01 用户化: 正常同步不再附 ActiveState 原值)
        assertThat(svc.getLastChangeMessage()).isEqualTo("状态同步成功");
        assertThat(svc.getLastSyncSuccess()).isTrue();
        assertThat(svc.getLastSyncError()).isNull();
        assertThat(svc.getLastSyncAt()).isNotNull();
    }

    @Test
    void statusSync_inactive_mapsToStopped() {
        String serviceId = createService(SystemdServiceState.RUNNING);
        stubShowInactive();

        sshdPipeline.execute(statusSyncOp, syncConfig(serviceId),
                OperationContext.system());

        SystemdService svc = systemdService.getById(serviceId);
        assertThat(svc.getServiceState()).isEqualTo(SystemdServiceState.STOPPED);
        assertThat(svc.getLastChangeCode()).isEqualTo("SYNC_OK");
        assertThat(svc.getLastSyncSuccess()).isTrue();
    }

    @Test
    void statusSync_failed_mapsToFailed() {
        String serviceId = createService(SystemdServiceState.RUNNING);
        stubShowFailed();

        sshdPipeline.execute(statusSyncOp, syncConfig(serviceId),
                OperationContext.system());

        SystemdService svc = systemdService.getById(serviceId);
        assertThat(svc.getServiceState()).isEqualTo(SystemdServiceState.FAILED);
        assertThat(svc.getSubState()).isEqualTo("failed");
        assertThat(svc.getLastChangeCode()).isEqualTo("SYNC_OK");
    }

    @Test
    void statusSync_notFound_mapsToUntracked() {
        String serviceId = createService(SystemdServiceState.RUNNING);
        stubShowNotFound();

        sshdPipeline.execute(statusSyncOp, syncConfig(serviceId),
                OperationContext.system());

        SystemdService svc = systemdService.getById(serviceId);
        assertThat(svc.getServiceState()).isEqualTo(SystemdServiceState.UNTRACKED);
        assertThat(svc.getLoadState()).isEqualTo("not-found");
        assertThat(svc.getLastChangeCode()).isEqualTo("SYNC_UNTRACKED");
        // 2026-09-01 用户化: 追踪丢失基句 + 括号补充原因 (含改名场景, 不再附 LoadState 原值)
        assertThat(svc.getLastChangeMessage())
                .isEqualTo("追踪丢失（远端 unit 不存在、已改名或已被屏蔽）");
        assertThat(svc.getLastSyncSuccess()).isTrue();
        assertThat(svc.getLastSyncError()).isNull();
    }

    // ============== statusSync: 探测失败 ==============

    @Test
    void statusSync_commandFailed_marksSyncFailure_keepsState() {
        String serviceId = createService(SystemdServiceState.RUNNING);
        stubShowFail();

        sshdPipeline.execute(statusSyncOp, syncConfig(serviceId),
                OperationContext.system());

        SystemdService svc = systemdService.getById(serviceId);
        assertThat(svc.getServiceState()).isEqualTo(SystemdServiceState.RUNNING);
        assertThat(svc.getLastSyncSuccess()).isFalse();
        assertThat(svc.getLastSyncError()).isNotBlank();
    }

    // ============== start ==============

    @Test
    void start_success_mapsToRunning() {
        String serviceId = createService(SystemdServiceState.STOPPED);
        stubActionAndShow("start", showActiveOutput());

        sshdPipeline.execute(startOp, startConfig(serviceId),
                OperationContext.system());

        SystemdService svc = systemdService.getById(serviceId);
        assertThat(svc.getServiceState()).isEqualTo(SystemdServiceState.RUNNING);
        assertThat(svc.getLastChangeCode()).isEqualTo("START_OK");
        assertThat(svc.getLastSyncSuccess()).isTrue();
    }

    @Test
    void start_sudoAuthFailure_marksSyncFailure_keepsState() {
        String serviceId = createService(SystemdServiceState.STOPPED);
        overrideAccountToSudoPass(serviceId);
        String actionCmd = SystemdCommands.buildActionCommand("start", UNIT, false, true);
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onFail(actionCmd, "sudo: incorrect password attempt", 1)
                .build());

        sshdPipeline.execute(startOp, startConfig(serviceId),
                OperationContext.system());

        SystemdService svc = systemdService.getById(serviceId);
        assertThat(svc.getServiceState()).isEqualTo(SystemdServiceState.STOPPED);
        assertThat(svc.getLastSyncSuccess()).isFalse();
        assertThat(svc.getLastSyncError()).contains("sudo");
    }

    // ============== stop ==============

    @Test
    void stop_success_mapsToStopped() {
        String serviceId = createService(SystemdServiceState.RUNNING);
        stubActionAndShow("stop", showInactiveOutput());

        sshdPipeline.execute(stopOp, stopConfig(serviceId),
                OperationContext.system());

        SystemdService svc = systemdService.getById(serviceId);
        assertThat(svc.getServiceState()).isEqualTo(SystemdServiceState.STOPPED);
        assertThat(svc.getLastChangeCode()).isEqualTo("STOP_OK");
    }

    // ============== restart ==============

    @Test
    void restart_success_mapsToRunning() {
        String serviceId = createService(SystemdServiceState.RUNNING);
        stubActionAndShow("restart", showActiveOutput());

        sshdPipeline.execute(restartOp, restartConfig(serviceId),
                OperationContext.system());

        SystemdService svc = systemdService.getById(serviceId);
        assertThat(svc.getServiceState()).isEqualTo(SystemdServiceState.RUNNING);
        assertThat(svc.getLastChangeCode()).isEqualTo("RESTART_OK");
    }

    // ============== 门禁: UNKNOWN 拒变更 ==============

    @Test
    void start_rejectedWhenUnknown() {
        String serviceId = createService(SystemdServiceState.UNKNOWN);

        sshdPipeline.execute(startOp, startConfig(serviceId),
                OperationContext.system());

        SystemdService svc = systemdService.getById(serviceId);
        assertThat(svc.getServiceState()).isEqualTo(SystemdServiceState.UNKNOWN);
        assertThat(svc.getLastSyncSuccess()).isFalse();
        assertThat(svc.getLastSyncError()).contains("仅可探活");
    }

    // ============== 端点契约: discoverUnits 失败语义 (非 systemd 主机必须抛异常, 不能返空) ==============

    /**
     * 非 systemd 主机 (systemctl 命令不存在 → exit 127) 必须抛 {@link SystemdProbeException},
     * <strong>而不是</strong>返回空列表 — 返回空会让用户以为"这台机器没装任何服务", 实际是
     * "systemctl 都不存在" (非 systemd 主机 / 容器无 systemd). 该契约是
     * {@code SystemdServiceController.discoverUnits} 注释明确写下的硬约束.
     * <p>
     * 守护对象: {@code SystemdProber.discoverUnits} 不能把 {@link SystemdProbeException}
     * 降级为 catch-返空; {@code SystemdServiceImpl.discoverUnits} 也不能吞异常改返空.
     */
    @Test
    void discoverUnits_nonSystemdHost_throwsExplicitException() {
        // 主机建在 in-JVM sshd 上, 指向真实 SSH 端口
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        stubListUnitsFail();

        // 必须抛 SystemdProbeException, 不能返空列表
        assertThatThrownBy(() -> systemdService.discoverUnits(host.getId(), account.getId()))
                .isInstanceOf(SystemdProbeException.class)
                .hasMessageContaining("exit=127")
                .hasMessageContaining("systemctl: command not found");
    }

    // ============== 端点契约: EXISTING 入口自动探活失败不阻断纳管 ==============

    /**
     * EXISTING 入口创建后, controller 会立即触发一次探活. 如果探活失败
     * (systemctl 命令不存在), 创建必须不抛 + 返回 {@code code==0} (Result.ok 等价 HTTP 200),
     * 库内行落 UNKNOWN + {@code lastSyncSuccess=false} + {@code lastSyncError} 非空 —
     * 失败原因必须可感知.
     * <p>
     * 守护对象: {@code SystemdServiceImpl.syncStatus} 的 try/catch + {@code markSyncFailure}
     * 落失败详情这条契约 (探活失败 → 业务态保持 UNKNOWN + 写失败原因). 这是用户实际能感知的
     * 行为 — controller 层 {@code probeAfterCreate} 的 try/catch 是双重保险, 未被本测试直接
     * 覆盖: 异常在 service 层已被吞, 不会冒到 controller.
     * <p>
     * 直接调 controller.create(req) 而不是 MockMvc: HTTP 协议层只是序列化包装, 跑 MockMvc
     * 不会增加契约覆盖.
     */
    @Test
    void create_existingEntryMode_probeFailureStillReturnsOk() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        // 让 controller 触发探活时调 show 命令失败 — 模拟非 systemd 主机
        stubShowFailForUnit(UNIT);

        // controller 入口 (不抛 = 端点 200)
        var result = systemdServiceController.create(new SystemdServiceCreateRequest(
                host.getId(), account.getId(), UNIT, SystemdEntryMode.EXISTING, null));
        assertThat(result).isNotNull();
        assertThat(result.code()).isEqualTo(ResultCode.SUCCESS.getCode());

        // 库内行: 纳管成功 + 探活失败标记
        String serviceId = result.data().id();
        SystemdService svc = systemdService.getById(serviceId);
        assertThat(svc).isNotNull();
        assertThat(svc.getEntryMode()).isEqualTo(SystemdEntryMode.EXISTING);
        assertThat(svc.getServiceState()).isEqualTo(SystemdServiceState.UNKNOWN);
        assertThat(svc.getLastSyncSuccess()).isFalse();
        assertThat(svc.getLastSyncError())
                .as("探活失败原因必须落库, 否则用户看不出为什么状态停在 UNKNOWN")
                .isNotBlank()
                .contains("exit=127");
        assertThat(svc.getLastChangeCode()).isEqualTo("SYNC_CMD_FAILED");
    }

    // ============== 端点契约: EXISTING 入口自动探活成功主路径 ==============

    /**
     * EXISTING 入口 + 探活成功的主路径: 用户从"远端 unit 列表"选的, 纳管当下就该落真实态
     * 而不是 UNKNOWN. 守护两个关键点:
     * <ol>
     *     <li>controller 的 {@code systemdService.getById(created.getId())} 重查动作 — 不能
     *         改成 {@code toVO(created)} (那样前端会永远看到 UNKNOWN, 探活效果看不到)</li>
     *     <li>SYNC_OK message 走枚举基句 + 动态后缀 (statusSync 路径与 ResultHandler 同构,
     *         共同守住"基句只有一份拷贝")</li>
     * </ol>
     */
    @Test
    void create_existingEntryMode_probeSuccessReturnsRealState() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        stubShowActive();

        var result = systemdServiceController.create(new SystemdServiceCreateRequest(
                host.getId(), account.getId(), UNIT, SystemdEntryMode.EXISTING, null));
        assertThat(result).isNotNull();
        assertThat(result.code()).isEqualTo(ResultCode.SUCCESS.getCode());

        // 1) 库内行: 探活后真实态
        String serviceId = result.data().id();
        SystemdService svc = systemdService.getById(serviceId);
        assertThat(svc.getServiceState()).isEqualTo(SystemdServiceState.RUNNING);
        assertThat(svc.getLastSyncSuccess()).isTrue();

        // 2) VO 字段: controller 重查后才能拿到探活后的 state. 谁改回 toVO(created),
        //    前端就永远看到 UNKNOWN.
        assertThat(result.data().serviceState()).isEqualTo(SystemdServiceState.RUNNING);
        // message 走枚举基句 — 锁死文案契约, 避免基句漂移成两份拷贝
        assertThat(svc.getLastChangeMessage()).isEqualTo("状态同步成功");
    }

    // ============== 端点契约: discoverUnits 成功路径的合并逻辑 ==============

    /**
     * discoverUnits 跑两条命令再合并, 合并策略 (mergeUnitSources) 才是它的核心价值:
     * <ul>
     *     <li>只在 list-units 出现: load/active/sub/description 取 list-units, unitFileState 留 null</li>
     *     <li>只在 list-unit-files 出现 (装了但没加载): 全状态字段 null, unitFileState 填入</li>
     *     <li>两边都有: list-units 的状态字段 + list-unit-files 的 unitFileState 合并</li>
     *     <li>按 unit 名排序 — 前端渲染稳定</li>
     * </ul>
     * 守护对象: {@code SystemdProber.mergeUnitSources} 合并逻辑不能错 — 错一处前端就拿到错数据.
     */
    @Test
    void discoverUnits_mergesTwoSources() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        // 4 case 覆盖 (见 javadoc):
        //   sentinel — 只在 list-units: systemd 已加载但磁盘上没有 unit 文件
        //              (transient / generated unit, 或 unit 文件被删而服务仍在跑) → fileState 无值可补
        //   myapp    — 两条命令都有 (真实生产绝大多数 unit): loaded/active/running
        //   redis    — 两条命令都有, 但 load/active/sub 与 myapp 不同 (inactive/dead)
        //              → 守合并不会把某个 unit 的 fileState 串到别的 unit 上
        //   extra    — 只在 list-unit-files (装了但从未加载): 状态字段全 null
        stubDiscoverUnits(
                "sentinel.service loaded   active   running   Sentinel Watchdog\n"
                        + "myapp.service    loaded   active   running   My Application\n"
                        + "redis.service    loaded   inactive dead     Cache Service\n",
                "myapp.service    enabled\n"
                        + "redis.service    enabled\n"
                        + "extra.service    disabled\n");

        var units = systemdService.discoverUnits(host.getId(), account.getId());

        // 合并: 4 个 unit
        assertThat(units).hasSize(4);
        // 按 unitName 排序: extra, myapp, redis, sentinel
        assertThat(units.get(0).unitName()).isEqualTo("extra.service");
        assertThat(units.get(1).unitName()).isEqualTo("myapp.service");
        assertThat(units.get(2).unitName()).isEqualTo("redis.service");
        assertThat(units.get(3).unitName()).isEqualTo("sentinel.service");

        // extra 只在 list-unit-files: 状态字段全 null + fileState 补入 + description 留空
        assertThat(units.get(0).loadState()).isNull();
        assertThat(units.get(0).activeState()).isNull();
        assertThat(units.get(0).subState()).isNull();
        assertThat(units.get(0).unitFileState()).isEqualTo("disabled");
        assertThat(units.get(0).description()).isNull();

        // myapp 两条都有: list-units 状态 + list-unit-files fileState + description 透传
        assertThat(units.get(1).loadState()).isEqualTo("loaded");
        assertThat(units.get(1).activeState()).isEqualTo("active");
        assertThat(units.get(1).subState()).isEqualTo("running");
        assertThat(units.get(1).unitFileState()).isEqualTo("enabled");
        assertThat(units.get(1).description()).isEqualTo("My Application");

        // redis 两条都有: 状态字段 + fileState + description
        assertThat(units.get(2).loadState()).isEqualTo("loaded");
        assertThat(units.get(2).activeState()).isEqualTo("inactive");
        assertThat(units.get(2).subState()).isEqualTo("dead");
        assertThat(units.get(2).unitFileState()).isEqualTo("enabled");
        assertThat(units.get(2).description()).isEqualTo("Cache Service");

        // sentinel 只在 list-units: 状态字段来自 list-units, fileState=null
        // (这条分支之前是裸奔 — SystemdCommandsTest 守了解析器输出, 不守合并行为)
        assertThat(units.get(3).loadState()).isEqualTo("loaded");
        assertThat(units.get(3).activeState()).isEqualTo("active");
        assertThat(units.get(3).subState()).isEqualTo("running");
        assertThat(units.get(3).unitFileState()).isNull();
        assertThat(units.get(3).description()).isEqualTo("Sentinel Watchdog");
    }

    // ============== helpers ==============

    private String createService(SystemdServiceState initialState) {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);

        SystemdService entity = new SystemdService();
        entity.setHostId(host.getId());
        entity.setAccountId(account.getId());
        entity.setUnitName(UNIT);
        entity.setEntryMode(SystemdEntryMode.EXISTING);
        entity.setServiceState(initialState);
        SystemdService created = systemdService.create(entity, null);  // 不绑标签
        if (initialState != SystemdServiceState.UNKNOWN) {
            // fixture: Service.create 强制新记录为 UNKNOWN (真实状态只能来自探活),
            // 这里用 mapper 直改模拟"该服务已通过一次成功探活处于 initialState" —
            // 生产里的真实中间态, 省掉 statusSync 的 SSH 往返. op 行为测试不关心状态怎么来的.
            SystemdService raw = systemdServiceMapper.selectById(created.getId());
            raw.setServiceState(initialState);
            systemdServiceMapper.updateById(raw);
        }
        return created.getId();
    }

    private void overrideAccountToSudoPass(String serviceId) {
        SystemdService svc = systemdService.getById(serviceId);
        HostAccount account = accountMapper.selectById(svc.getAccountId());
        account.setAccountType(AccountType.SUDO_PASS);
        accountMapper.updateById(account);
    }

    private static SystemdStatusSyncConfig syncConfig(String serviceId) {
        SystemdStatusSyncConfig c = new SystemdStatusSyncConfig();
        c.setServiceId(serviceId);
        return c;
    }

    private static SystemdStartConfig startConfig(String serviceId) {
        SystemdStartConfig c = new SystemdStartConfig();
        c.setServiceId(serviceId);
        return c;
    }

    private static SystemdStopConfig stopConfig(String serviceId) {
        SystemdStopConfig c = new SystemdStopConfig();
        c.setServiceId(serviceId);
        return c;
    }

    private static SystemdRestartConfig restartConfig(String serviceId) {
        SystemdRestartConfig c = new SystemdRestartConfig();
        c.setServiceId(serviceId);
        return c;
    }

    private static String showActiveOutput() {
        return "LoadState=loaded\nActiveState=active\nSubState=running\n"
                + "MainPID=12345\nUnitFileState=enabled\nDescription=My Application\n";
    }

    private static String showInactiveOutput() {
        return "LoadState=loaded\nActiveState=inactive\nSubState=dead\n"
                + "MainPID=0\nUnitFileState=enabled\nDescription=My Application\n";
    }

    private static String showFailedOutput() {
        return "LoadState=loaded\nActiveState=failed\nSubState=failed\n"
                + "MainPID=0\nUnitFileState=enabled\nDescription=My Application\n";
    }

    private static String showNotFoundOutput() {
        return "LoadState=not-found\nActiveState=inactive\nSubState=dead\n"
                + "MainPID=0\nUnitFileState=\nDescription=\n";
    }

    private static void stubShowActive() {
        String cmd = SystemdCommands.buildShowCommand(UNIT);
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(cmd, showActiveOutput())
                .build());
    }

    private static void stubShowInactive() {
        String cmd = SystemdCommands.buildShowCommand(UNIT);
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(cmd, showInactiveOutput())
                .build());
    }

    private static void stubShowFailed() {
        String cmd = SystemdCommands.buildShowCommand(UNIT);
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(cmd, showFailedOutput())
                .build());
    }

    private static void stubShowNotFound() {
        String cmd = SystemdCommands.buildShowCommand(UNIT);
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(cmd, showNotFoundOutput())
                .build());
    }

    private static void stubShowFail() {
        stubShowFailForUnit(UNIT);
    }

    /** stub 任意 unit 的 show 命令失败 — controller 探活路径用. */
    private static void stubShowFailForUnit(String unit) {
        String cmd = SystemdCommands.buildShowCommand(unit);
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onFail(cmd, "systemctl: command not found", 127)
                .build());
    }

    /** stub 远端 systemctl 不存在 (list-units exit 127) — discoverUnits 失败语义用. */
    private static void stubListUnitsFail() {
        String cmd = SystemdCommands.buildListUnitsCommand();
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onFail(cmd, "systemctl: command not found", 127)
                .build());
    }

    /**
     * stub 两条 systemctl 枚举命令的"成功 + 自定义输出" — discoverUnits 成功路径用.
     * 两条命令都注册, 不走 defaultOutput.
     */
    private static void stubDiscoverUnits(String listUnitsOutput, String listUnitFilesOutput) {
        String listUnitsCmd = SystemdCommands.buildListUnitsCommand();
        String listUnitFilesCmd = SystemdCommands.buildListUnitFilesCommand();
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(listUnitsCmd, listUnitsOutput)
                .onOk(listUnitFilesCmd, listUnitFilesOutput)
                .build());
    }

    /**
     * stub 变更命令 (exit 0) + 后续 show 回查 (收敛态).
     * <p>
     * executeAction 先 exec action 命令, 成功后 pollConverged 调 show —
     * 两条命令都要注册, 否则第二轮找不到匹配走 defaultOutput.
     */
    private static void stubActionAndShow(String action, String showOutput) {
        String actionCmd = SystemdCommands.buildActionCommand(action, UNIT, true, false);
        String showCmd = SystemdCommands.buildShowCommand(UNIT);
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(actionCmd, "")
                .onOk(showCmd, showOutput)
                .build());
    }
}

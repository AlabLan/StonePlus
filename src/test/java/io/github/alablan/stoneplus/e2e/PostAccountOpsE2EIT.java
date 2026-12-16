package io.github.alablan.stoneplus.e2e;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.dto.account.QuickAccountCreateRequest;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.ops.collecthostinfo.HostCollectCommands;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 账号创建 / 改密 后自动触发的 op 任务 E2E (refactor v2 commit 6 rename + 扩写).
 * <p>
 * 原名 {@code CollectOnAccountCreatedFailureE2EIT}, 改名原因: 不只覆盖 collect 失败,
 * 还覆盖 create 全路径 (S6 fix) + 改密重查 expire (S5 fix) + helper 失败路径.
 * <p>
 * <b>覆盖矩阵</b>:
 * <ul>
 *   <li>SSH 不可达 → collect 失败 → host.status=FAILED (P-001 主路径)</li>
 *   <li>P-001 重试: FAILED host 显式单台采集翻回 VERIFIED (commit 4.5 行为契约)</li>
 *   <li>S6 修复: 普通 {@code accountService.create} 也 fan-out 3 类 op 任务
 *       (原先只 {@code quickCreate} 触发, 修后 2 个入口都走 helper)</li>
 *   <li>helper 失败路径: 即使 op service 内部抛异常, 上层 create/quickCreate 返回不受影响
 *       (helper 是同步 fan-out, 但 task service 是 INSERT-only 不会真失败; 此测验证正常路径不被打断)</li>
 *   <li>S5 修复: {@code updatePassword} 后 {@code password_expire_pending=true} + 异步重查 expire_time</li>
 * </ul>
 * <p>
 * 注意: 任务级别的精确行为 (3 类 task 入库) 由 {@link OpOrchestrationHelperIT} 单元验证;
 * 本测试聚焦"端到端: 服务调用 → 业务状态变化" (host.status / last_check_result / password_expire_time).
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
@TestPropertySource(properties = {
        // 本测试需要 Worker @Scheduled 自动 poll 跑 op 任务
        "stone-plus.task.worker.scheduler-enabled=true"
})
class PostAccountOpsE2EIT extends IntegrationTestBase {

    @Test
    @DisplayName("SSH 不可达 -> collectHostInfo 失败 -> host.status=FAILED (P-001 主路径)")
    void sshUnreachableFailsCollect() {
        // 准备: host 指向不存在的 SSH 端口 (1 通常未占用)
        Host host = new Host();
        host.setIp("127.0.0.1");
        host.setSshPort(1);  // 不可达
        io.github.alablan.stoneplus.host.service.HostDefaults.apply(
                host, io.github.alablan.stoneplus.host.entity.CreatedSource.MANUAL);
        host.setId(String.valueOf(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId()));
        hostMapper.insert(host);

        // 创建账号
        QuickAccountCreateRequest req = new QuickAccountCreateRequest(
                "127.0.0.1", "e2e_fail", sshdProps.getPassword() , AccountType.ROOT, null);
        accountService.quickCreate(req);
        // 覆盖 sshPort
        host.setSshPort(1);
        hostMapper.updateById(host);

        // 等: collect task 跑完
        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> {
                    Host h = hostMapper.selectByIp("127.0.0.1");
                    return h.getStatus() == HostStatus.FAILED;
                });

        Host after = hostMapper.selectByIp("127.0.0.1");
        assertThat(after.getStatus()).isEqualTo(HostStatus.FAILED);
        assertThat(after.getLastCollectError())
                .as("失败原因含 'connect' 或 'connection'")
                .containsAnyOf("connect", "connection", "Connection");
    }

    @Test
    @DisplayName("P-001 修复路径: FAILED host 直接重试 → 翻 VERIFIED")
    void retryFromFailedViaDefaultEndpoint() throws Exception {
        // 1. 创建 host 指向不可达端口 + 账号 -> 触发 helper 自动采集 -> 等 FAILED
        Host host = new Host();
        host.setIp("127.0.0.1");
        host.setSshPort(1);
        io.github.alablan.stoneplus.host.service.HostDefaults.apply(
                host, io.github.alablan.stoneplus.host.entity.CreatedSource.MANUAL);
        host.setId(String.valueOf(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId()));
        hostMapper.insert(host);
        QuickAccountCreateRequest req = new QuickAccountCreateRequest(
                "127.0.0.1", "e2e_retry", sshdProps.getPassword() , AccountType.ROOT, null);
        accountService.quickCreate(req);
        host.setSshPort(1);
        hostMapper.updateById(host);

        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> {
                    Host h = hostMapper.selectByIp("127.0.0.1");
                    return h.getStatus() == HostStatus.FAILED;
                });

        // 2. 把 host 改到 in-JVM sshd + 配 13 条全成功 canned
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on(HostCollectCommands.OS_RELEASE, CannedCommands.Output.ok(
                        "PRETTY_NAME=\"Ubuntu 22.04.3 LTS\"\nID=ubuntu\nVERSION_ID=\"22.04\"\n"))
                .on(HostCollectCommands.UNAME_R, CannedCommands.Output.ok("5.15.0-91-generic\n"))
                .on(HostCollectCommands.UNAME_M, CannedCommands.Output.ok("x86_64\n"))
                .on(HostCollectCommands.HOSTNAME, CannedCommands.Output.ok("test-host-01\n"))
                .on(HostCollectCommands.LSCPU, CannedCommands.Output.ok(
                        "Architecture:                    x86_64\n" +
                        "CPU(s):                          4\n" +
                        "Thread(s) per core:              1\n" +
                        "Core(s) per socket:              4\n" +
                        "Socket(s):                       1\n" +
                        "Model name:                      Intel(R) Xeon(R) CPU @ 2.60GHz\n"))
                .on(HostCollectCommands.FREE_M, CannedCommands.Output.ok(
                        "              total        used        free      shared  buff/cache   available\n" +
                        "Mem:           7913        1234        4567         123        2112        6321\n"))
                .on(HostCollectCommands.LSBLK, CannedCommands.Output.ok("1073741824\n5368709120\n21474836480\n"))
                .on(HostCollectCommands.SYSTEMD_DETECT_VIRT, CannedCommands.Output.ok("kvm\n"))
                .on(HostCollectCommands.DMIDECODE_MANUFACTURER, CannedCommands.Output.ok("Dell Inc.\n"))
                .on(HostCollectCommands.DMIDECODE_PRODUCT_NAME, CannedCommands.Output.ok("PowerEdge R740\n"))
                .on(HostCollectCommands.MACHINE_ID, CannedCommands.Output.ok("6c2a4e9c8d3a4b5c6d7e8f9a0b1c2d3e\n"))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());
        Host retryHost = hostMapper.selectByIp("127.0.0.1");
        retryHost.setSshPort(EmbeddedSshdExtension.port());
        hostMapper.updateById(retryHost);

        // 3. 显式单台采集对 FAILED 直接重试
        MvcResult result = mockMvc.perform(
                        post("/host/{id}/collect-info", retryHost.getId()))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);

        // 4. 等: status=VERIFIED, lastCollectError=null
        await().atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> {
                    Host h = hostMapper.selectByIp("127.0.0.1");
                    return h.getStatus() == HostStatus.VERIFIED;
                });
        Host after = hostMapper.selectByIp("127.0.0.1");
        assertThat(after.getStatus()).isEqualTo(HostStatus.VERIFIED);
        assertThat(after.getLastCollectError()).isNull();
        assertThat(after.getOsDistribution()).isEqualTo("ubuntu");
    }

    // ============== refactor v2 commit 6 新增 ==============

    @Test
    @DisplayName("S6 修复: 普通 accountService.create 也 fan-out op 任务 (DB 验 3 类 task 行)")
    void plainCreateAlsoFansOutOps() {
        // 准备: 预创建 host (UNVERIFIED)
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());

        // 走普通 create 路径 (非 quickCreate) — S6 修前此路径不发 op
        // 关键: 传 PLAIN password, 让 service 内部加密 (双重加密会导致 SSH auth 失败)
        HostAccount acc = new HostAccount();
        acc.setUsername("u_s6_create");
        acc.setPassword(sshdProps.getPassword());  // 明文, 走 service 内部加密
        acc.setAccountType(AccountType.ROOT);
        accountService.create(host.getId(), acc, null);

        // 验证: helper fan-out 3 类 task, 全部 trigger=account_created_auto
        // (不依赖 Worker 跑完 SSH, 直接验 DB 行; 端到端 SSH 行为由上面 2 个 sshUnreachableFailsCollect / retryFromFailed 测试覆盖)
        long checkSshCount = taskMapper.selectCount(Wrappers.<io.github.alablan.stoneplus.task.entity.Task>lambdaQuery()
                .eq(io.github.alablan.stoneplus.task.entity.Task::getOpName, "checkSsh")
                .eq(io.github.alablan.stoneplus.task.entity.Task::getTriggerReason, "account_created_auto"));
        long expireCount = taskMapper.selectCount(Wrappers.<io.github.alablan.stoneplus.task.entity.Task>lambdaQuery()
                .eq(io.github.alablan.stoneplus.task.entity.Task::getOpName, "getExpireTime")
                .eq(io.github.alablan.stoneplus.task.entity.Task::getTriggerReason, "account_created_auto"));
        long collectCount = taskMapper.selectCount(Wrappers.<io.github.alablan.stoneplus.task.entity.Task>lambdaQuery()
                .eq(io.github.alablan.stoneplus.task.entity.Task::getOpName, "collectHostInfo")
                .eq(io.github.alablan.stoneplus.task.entity.Task::getTriggerReason, "account_created_auto"));

        assertThat(checkSshCount).as("S6 修: accountService.create 应 fan-out 1 条 checkSsh task (account_created_auto)").isEqualTo(1);
        assertThat(expireCount).as("S6 修: accountService.create 应 fan-out 1 条 getExpireTime task (account_created_auto)").isEqualTo(1);
        assertThat(collectCount).as("S6 修: accountService.create UNVERIFIED host 应 fan-out 1 条 collectHostInfo task (account_created_auto)").isEqualTo(1);
    }

    @Test
    @DisplayName("S5 修复: updatePassword → password_expire_pending=true (立即同步标记)")
    void updatePasswordSetsPendingImmediately() {
        // 准备: 创建一个账号 (UNVERIFIED host 指向 in-JVM sshd)
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount acc =  createAccount("127.0.0.1", "u_s5_pwd", AccountType.ROOT);

        // 改密 — 内部顺序: updatePassword → setExpirePending(true) → helper.afterAccountChange(pwdChanged=true)
        accountService.updatePassword(acc.getId(), sshdProps.getPassword());

        // 立即验证: setExpirePending 是同步的 (不等 Worker)
        // helper 是 task service.submitManual = INSERT-only, 也是同步的
        HostAccount afterPwd = accountMapper.selectById(acc.getId());
        assertThat(afterPwd.getPasswordExpirePending())
                .as("S5 修: 改密后立即 password_expire_pending=true (helper.submitManual 同步)")
                .isTrue();

        // 验证 helper 提交了 1 条 PASSWORD_CHANGE_AUTO 的 getExpireTime task
        long pwdChangeTasks = taskMapper.selectCount(Wrappers.<io.github.alablan.stoneplus.task.entity.Task>lambdaQuery()
                .eq(io.github.alablan.stoneplus.task.entity.Task::getOpName, "getExpireTime")
                .eq(io.github.alablan.stoneplus.task.entity.Task::getTriggerReason, "password_change_auto"));
        assertThat(pwdChangeTasks)
                .as("S5 修: updatePassword 应只 fan-out 1 条 getExpireTime task (PASSWORD_CHANGE_AUTO), 不重跑 checkSsh")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("Helper fan-out 不阻塞 create 返回: 即使 SSH 跑超时, create 早已返回 200")
    void createReturnsQuicklyEvenWhenOpTasksWillEventuallyFail() {
        // host 指向不可达端口, helper 调的 collectHostInfo 会 SSH 超时失败
        Host host = new Host();
        host.setIp("127.0.0.1");
        host.setSshPort(1);  // 不可达
        io.github.alablan.stoneplus.host.service.HostDefaults.apply(
                host, io.github.alablan.stoneplus.host.entity.CreatedSource.MANUAL);
        host.setId(String.valueOf(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId()));
        hostMapper.insert(host);

        // 计时: create 调用应 < 2s (helper 是 task service.submitManual = INSERT, 不阻塞)
        long startMs = System.currentTimeMillis();
        HostAccount acc = new HostAccount();
        acc.setUsername("u_nonblocking");
        acc.setPassword(credentialService.encrypt(sshdProps.getPassword()));
        acc.setAccountType(AccountType.ROOT);
        HostAccount created = accountService.create(host.getId(), acc, null);
        long elapsed = System.currentTimeMillis() - startMs;

        // create 同步返回, 不等 SSH 完成
        assertThat(created.getId()).isNotNull();
        assertThat(elapsed).as("create 同步返回, 不应阻塞等 SSH").isLessThan(2000);
    }

    // 静音未使用警告
    @SuppressWarnings("unused")
    private void touchCheckResult() {
        CheckResult.SUCCESS.name();
        JsonUtils.fromJson("{}", Map.class);
    }
}

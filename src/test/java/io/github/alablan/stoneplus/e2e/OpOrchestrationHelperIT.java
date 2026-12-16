package io.github.alablan.stoneplus.e2e;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.service.OpOrchestrationHelper;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.task.entity.Task;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link OpOrchestrationHelper} 直接调用契约验证 (refactor v2 commit 6).
 * <p>
 * <b>设计</b>: 不依赖 Worker 实际跑 SSH — scheduler 关闭, 只验证 helper 调一次
 * {@code submitXxx} 在 task 表里插入正确的 op_name + trigger 字段. 端到端 (Worker + 业务结果)
 * 由 {@code PostAccountOpsE2EIT} 覆盖.
 * <p>
 * <b>覆盖矩阵</b>:
 * <table>
 *   <tr><th>调用</th><th>前置</th><th>预期 task 行</th></tr>
 *   <tr><td>{@code afterAccountChange(pwdChanged=false, UNVERIFIED)}</td><td>host UNVERIFIED</td><td>checkSsh + getExpireTime + collectHostInfo (3 条)</td></tr>
 *   <tr><td>{@code afterAccountChange(pwdChanged=false, VERIFIED)}</td><td>host VERIFIED</td><td>checkSsh + getExpireTime (2 条, 无 collect)</td></tr>
 *   <tr><td>{@code afterAccountChange(pwdChanged=true)}</td><td>改密路径</td><td>getExpireTime (1 条)</td></tr>
 *   <tr><td>{@code afterImport(1 host + 1 account)}</td><td>导入路径</td><td>checkSsh + getExpireTime + collectHostInfo (3 条)</td></tr>
 *   <tr><td>{@code afterImport(0 host + 1 account)}</td><td>导入纯覆盖</td><td>checkSsh + getExpireTime (2 条, 无 collect)</td></tr>
 *   <tr><td>{@code afterImport(1 host + 0 account)}</td><td>导入纯 host (空 table 行)</td><td>collectHostInfo (1 条)</td></tr>
 * </table>
 * <p>
 * 同时验证 attributes_json.trigger 字段写入正确 reason code (snake_case 字符串).
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
@TestPropertySource(properties = {
        // 关 scheduler, 只验证 task 行插入正确, 不让 Worker 抢跑
        "stone-plus.task.worker.scheduler-enabled=false"
})
class OpOrchestrationHelperIT extends IntegrationTestBase {

    @Autowired
    OpOrchestrationHelper helper;

    // ============== afterAccountChange: 新建 ==============

    @Test
    @DisplayName("afterAccountChange(pwdChanged=false, UNVERIFIED host) → 3 类 task: checkSsh + getExpireTime + collectHostInfo")
    void createAccount_unverifiedHost_fansOutThreeTasks() {
        Host host = createHost("127.0.0.1");
        host.setStatus(HostStatus.UNVERIFIED);
        hostMapper.updateById(host);
        HostAccount acc = createAccount("127.0.0.1", "u_create1", AccountType.ROOT);

        helper.afterAccountChange(acc.getId(), host.getId(), HostStatus.UNVERIFIED, false);

        List<Task> tasks = taskMapper.selectList(null);
        // 三类 (op_name 不同)
        assertThat(tasks).extracting(Task::getOpName)
                .containsExactlyInAnyOrder("checkSsh", "getExpireTime", "collectHostInfo");

        // 全部 trigger = account_created_auto
        assertThat(tasks).allSatisfy(t ->
                assertThat(t.getTriggerReason()).isEqualTo("account_created_auto"));

        // collectHostInfo 配置验证: overrideAccountId 走 config_json
        Task collect = findByOpName(tasks, "collectHostInfo");
        assertThat(collect.getConfigJson()).contains("\"accountId\":\"" + acc.getId() + "\"");
    }

    @Test
    @DisplayName("afterAccountChange(pwdChanged=false, VERIFIED host) → 2 类 task: 无 collect")
    void createAccount_verifiedHost_skipsCollect() {
        Host host = createHost("127.0.0.1");
        host.setStatus(HostStatus.VERIFIED);
        hostMapper.updateById(host);
        HostAccount acc = createAccount("127.0.0.1", "u_create2", AccountType.NORMAL);

        helper.afterAccountChange(acc.getId(), host.getId(), HostStatus.VERIFIED, false);

        List<Task> tasks = taskMapper.selectList(null);
        assertThat(tasks).extracting(Task::getOpName)
                .containsExactlyInAnyOrder("checkSsh", "getExpireTime");
        assertThat(tasks).allSatisfy(t ->
                assertThat(t.getTriggerReason()).isEqualTo("account_created_auto"));
    }

    @Test
    @DisplayName("afterAccountChange(pwdChanged=false, FAILED host) → 2 类 task: 无 collect (仅 UNVERIFIED 触发)")
    void createAccount_failedHost_skipsCollect() {
        Host host = createHost("127.0.0.1");
        host.setStatus(HostStatus.FAILED);
        hostMapper.updateById(host);
        HostAccount acc = createAccount("127.0.0.1", "u_create3", AccountType.ROOT);

        helper.afterAccountChange(acc.getId(), host.getId(), HostStatus.FAILED, false);

        List<Task> tasks = taskMapper.selectList(null);
        assertThat(tasks).extracting(Task::getOpName)
                .containsExactlyInAnyOrder("checkSsh", "getExpireTime");
    }

    // ============== afterAccountChange: 改密 ==============

    @Test
    @DisplayName("afterAccountChange(pwdChanged=true, 任何 host status) → 仅 1 类 task: getExpireTime")
    void passwordChange_onlyRechecksExpireTime() {
        Host host = createHost("127.0.0.1");
        host.setStatus(HostStatus.UNVERIFIED);
        hostMapper.updateById(host);
        HostAccount acc = createAccount("127.0.0.1", "u_pwd", AccountType.ROOT);

        helper.afterAccountChange(acc.getId(), host.getId(), HostStatus.UNVERIFIED, true);

        List<Task> tasks = taskMapper.selectList(null);
        // 修 S5: 改密只重查 expire_time, 不再 fan-out checkSsh / collect
        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0).getOpName()).isEqualTo("getExpireTime");
        assertThat(tasks.get(0).getTriggerReason()).isEqualTo("password_change_auto");
    }

    // ============== afterImport ==============

    @Test
    @DisplayName("afterImport(1 newHost + 1 account) → 3 类 task: import_auto_* 三种 trigger")
    void afterImport_newHostAndAccount_fansOutThreeTasks() {
        Host host = createHost("10.0.0.1");
        HostAccount acc = createAccount("10.0.0.1", "u_imp1", AccountType.ROOT);

        helper.afterImport(List.of(host.getId()), List.of(acc.getId()));

        List<Task> tasks = taskMapper.selectList(null);
        assertThat(tasks).extracting(Task::getOpName)
                .containsExactlyInAnyOrder("checkSsh", "getExpireTime", "collectHostInfo");

        // 每个 op 对应不同 trigger
        Map<String, String> opToTrigger = new java.util.HashMap<>();
        for (Task t : tasks) {
            opToTrigger.put(t.getOpName(), t.getTriggerReason());
        }
        assertThat(opToTrigger.get("checkSsh")).isEqualTo("import_auto_check_ssh");
        assertThat(opToTrigger.get("getExpireTime")).isEqualTo("import_auto_get_expire_time");
        assertThat(opToTrigger.get("collectHostInfo")).isEqualTo("import_auto_collect");
    }

    @Test
    @DisplayName("afterImport(0 newHost + 2 account) → 2 类 task: 无 collect (覆盖场景)")
    void afterImport_noNewHost_skipsCollect() {
        Host host = createHost("10.0.0.2");
        HostAccount a1 = createAccount("10.0.0.2", "u_imp_a1", AccountType.ROOT);
        HostAccount a2 = createAccount("10.0.0.2", "u_imp_a2", AccountType.NORMAL);

        helper.afterImport(List.of(), List.of(a1.getId(), a2.getId()));

        List<Task> tasks = taskMapper.selectList(null);
        assertThat(tasks).extracting(Task::getOpName)
                .containsExactlyInAnyOrder("checkSsh", "getExpireTime");
        // checkSsh config_json 含两个 accountIds
        Task check = findByOpName(tasks, "checkSsh");
        assertThat(check.getConfigJson()).contains(a1.getId()).contains(a2.getId());
    }

    @Test
    @DisplayName("afterImport(1 newHost + 0 account) → 1 类 task: 仅 collectHostInfo")
    void afterImport_noAccounts_onlyCollectHost() {
        Host host = createHost("10.0.0.3");

        helper.afterImport(List.of(host.getId()), List.of());

        List<Task> tasks = taskMapper.selectList(null);
        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0).getOpName()).isEqualTo("collectHostInfo");
        assertThat(tasks.get(0).getTriggerReason()).isEqualTo("import_auto_collect");
    }

    @Test
    @DisplayName("afterImport(0 host + 0 account) → 0 task: 空 fan-out 安全")
    void afterImport_empty_isNoOp() {
        long taskCountBefore = taskMapper.selectCount(null);

        helper.afterImport(List.of(), List.of());

        // 增量断言: "不新增 task" 才是本用例语义; 旧写法 (全表计数为 0) 会依赖库状态
        assertThat(taskMapper.selectCount(null))
                .as("空 fan-out 不应产生 task").isEqualTo(taskCountBefore);
    }

    // ============== 工具 ==============



    private Task findByOpName(List<Task> tasks, String opName) {
        return tasks.stream()
                .filter(t -> opName.equals(t.getOpName()))
                .findFirst().orElseThrow(
                        () -> new AssertionError("找不到 op=" + opName + " 的 task, 实际=" + tasks));
    }

    // 静音未使用警告
    @SuppressWarnings("unused")
    private void touchWrappers() {
        Wrappers.<Task>lambdaQuery();
    }
}

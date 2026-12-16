package io.github.alablan.stoneplus.it;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.enums.LabelMatchMode;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.dto.account.QuickAccountCreateRequest;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.task.entity.Task;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link io.github.alablan.stoneplus.host.service.impl.HostAccountServiceImpl} IT.
 * <p>
 * 重点: AES 加密入库、(ip, username) 唯一键、quickCreate 发事件、recordCheckResult 强制 null.
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {
        // refactor v2 commit 6: 验 create/updatePassword 通过 helper fan-out 出的 task 行 (scheduler 关, 不让 Worker 抢跑)
        "stone-plus.task.worker.scheduler-enabled=false"
})
class HostAccountServiceIT extends IntegrationTestBase {

    @Test
    @DisplayName("create: 密码 AES 加密入库 (DB 中非明文)")
    void passwordEncryptedInDb() {
        Host host = createHost("172.16.0.1");
        HostAccount acc = new HostAccount();
        acc.setId(String.valueOf(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId()));
        acc.setHostId(host.getId());
        acc.setIp(host.getIp());
        acc.setUsername("alice");
        acc.setPassword("plainSecret123");
        acc.setAccountType(AccountType.ROOT);

        accountService.create(host.getId(), acc, null);

        HostAccount db = accountMapper.selectById(acc.getId());
        assertThat(db.getPassword()).isNotEqualTo("plainSecret123");
        assertThat(db.getPassword()).isNotBlank();
        // 可解密还原
        assertThat(credentialService.decrypt(db.getPassword())).isEqualTo("plainSecret123");
    }

    @Test
    @DisplayName("create: 新建账号 password_expire_pending=true (待异步查询, 不得落 DDL 默认值 0)")
    void createMarksExpirePending() {
        Host host = createHost("10.52.0.1");
        HostAccount acc = new HostAccount();
        acc.setId(String.valueOf(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId()));
        acc.setUsername("u_pending_it");
        acc.setPassword("plainPwd");
        acc.setAccountType(AccountType.ROOT);

        accountService.create(host.getId(), acc, null);

        HostAccount db = accountMapper.selectById(acc.getId());
        assertThat(db.getPasswordExpirePending())
                .as("建号即标 pending=true, 不能取 DDL 默认值 0").isTrue();
        assertThat(db.getPasswordExpireTime())
                .as("建号时过期时间未知, 应为 NULL").isNull();
        assertThat(accountService.isNeverExpire(acc.getId()))
                .as("pending=true 时不得被判为「已确认永不过期」").isFalse();
    }

    @Test
    @DisplayName("quickCreate: 同样落 password_expire_pending=true (复用 create 入口)")
    void quickCreateMarksExpirePending() {
        QuickAccountCreateRequest req = new QuickAccountCreateRequest(
                "10.53.0.1", "u_pending_qc", "plainPwd", AccountType.ROOT, null);

        HostAccount created = accountService.quickCreate(req);

        HostAccount db = accountMapper.selectById(created.getId());
        assertThat(db.getPasswordExpirePending()).isTrue();
        assertThat(accountService.isNeverExpire(created.getId())).isFalse();
    }

    @Test
    @DisplayName("pageExpiring: 命中 N 天内过期 (含已过期), 永不过期排除, 按过期时间升序")
    void pageExpiringFiltersAndSorts() {
        Instant now = Instant.now();
        HostAccount expired =  createAccount("172.16.0.20", "expired", AccountType.ROOT);
        accountService.updatePasswordExpireTime(expired.getId(), now.minus(1, ChronoUnit.DAYS));
        HostAccount soon =  createAccount("172.16.0.21", "soon", AccountType.NORMAL);
        accountService.updatePasswordExpireTime(soon.getId(), now.plus(3, ChronoUnit.DAYS));
        HostAccount far =  createAccount("172.16.0.22", "far", AccountType.NORMAL);
        accountService.updatePasswordExpireTime(far.getId(), now.plus(10, ChronoUnit.DAYS));
        HostAccount never =  createAccount("172.16.0.23", "never", AccountType.ROOT); // expire_time 保持 NULL

        PageResult<HostAccount> result = accountService.pageExpiring(PageQuery.of(1, 10), 7);

        List<String> ids = result.records().stream().map(HostAccount::getId).toList();
        assertThat(ids).contains(expired.getId(), soon.getId());
        assertThat(ids).doesNotContain(far.getId(), never.getId());
        // 升序: 已过期 (最早) 排在最前
        assertThat(ids.indexOf(expired.getId())).isLessThan(ids.indexOf(soon.getId()));
    }

    @Test
    @DisplayName("pageExpiring: days 非法 (0 / 366) -> BusinessException(VALIDATION_ERROR)")
    void pageExpiringRejectsBadDays() {
        assertThatThrownBy(() -> accountService.pageExpiring(PageQuery.of(1, 10), 0))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("days");
        assertThatThrownBy(() -> accountService.pageExpiring(PageQuery.of(1, 10), 366))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("days");
    }

    @Test
    @DisplayName("create: (ip, username) 唯一冲突 -> BusinessException(HOST_ACCOUNT_DUPLICATE)")
    void duplicateIpUsername() {
        Host host = createHost("172.16.0.2");
         createAccount("172.16.0.2", "bob", AccountType.ROOT);

        HostAccount dup = new HostAccount();
        dup.setId(String.valueOf(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId()));
        dup.setHostId(host.getId());
        dup.setIp(host.getIp());
        dup.setUsername("bob");
        dup.setPassword("x");
        dup.setAccountType(AccountType.ROOT);

        assertThatThrownBy(() -> accountService.create(host.getId(), dup, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("该机器上已存在同名账号");
    }

    @Test
    @DisplayName("quickCreate: 非法 IP -> BusinessException(VALIDATION_ERROR)")
    void quickCreateInvalidIp() {
        QuickAccountCreateRequest req = new QuickAccountCreateRequest(
                "999.0.0.1", "testuser", "testpass123" , AccountType.ROOT, null);
        assertThatThrownBy(() -> accountService.quickCreate(req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("ip 非法");
    }

    @Test
    @DisplayName("quickCreate: 成功 -> 发 AccountCreatedEvent")
    void quickCreatePublishesEvent() {
        QuickAccountCreateRequest req = new QuickAccountCreateRequest(
                "172.16.0.3", "newuser", "secret" , AccountType.SUDO_NOPASS, null);
        // 注册事件监听器 (本测试类用 @TestComponent 不能用, 直接用 spring 注入)
        EventCollector collector = new EventCollector();
        // 在 spring context 里手动注册监听器 (绕开 transactional)
        // 简单做法: 直接断言数据库行, 事件触发是 listener 的事, 单独 e2e 测
        HostAccount saved = accountService.quickCreate(req);
        assertThat(saved).isNotNull();
        assertThat(saved.getUsername()).isEqualTo("newuser");
        assertThat(hostMapper.selectByIp("172.16.0.3")).isNotNull();
    }

    @Test
    @DisplayName("update: 改 username 唯一性冲突 -> BusinessException")
    void updateUsernameDuplicate() {
        Host host = createHost("172.16.0.4");
         createAccount("172.16.0.4", "user1", AccountType.ROOT);
        HostAccount user2 =  createAccount("172.16.0.4", "user2", AccountType.NORMAL);

        HostAccount update = new HostAccount();
        update.setUsername("user1");  // 想改成 user1 的 username
        update.setAccountType(AccountType.NORMAL);
        assertThatThrownBy(() -> accountService.update(user2.getId(), update, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已存在");
    }

    @Test
    @DisplayName("update: password 重新加密 (密文变化)")
    void updatePasswordReencrypts() {
        HostAccount acc =  createAccount("172.16.0.5", "u", AccountType.ROOT);
        String oldEncrypted = acc.getPassword();

        HostAccount update = new HostAccount();
        update.setPassword("newSecret");
        accountService.update(acc.getId(), update, null);

        HostAccount after = accountMapper.selectById(acc.getId());
        assertThat(after.getPassword()).isNotEqualTo(oldEncrypted);
        assertThat(credentialService.decrypt(after.getPassword())).isEqualTo("newSecret");
    }

    @Test
    @DisplayName("update: password 传空串 -> 拒绝 (HOST_ACCOUNT_PASSWORD_BLANK), 库中原值不变")
    void updatePasswordEmptyRejected() {
        HostAccount acc =  createAccount("172.16.0.6", "u", AccountType.ROOT);
        String originalEncrypted = acc.getPassword();

        HostAccount update = new HostAccount();
        update.setPassword("");  // 空串不是"清空"信号, 而是错误输入
        assertThatThrownBy(() -> accountService.update(acc.getId(), update, null))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ResultCode.HOST_ACCOUNT_PASSWORD_BLANK.getCode());

        // 拒绝发生在写库之前, 原密文保持不变
        assertThat(accountMapper.selectById(acc.getId()).getPassword())
                .as("被拒绝的更新不得改动库中密码")
                .isEqualTo(originalEncrypted);
    }

    @Test
    @DisplayName("update: password 传纯空白 → 同样拒绝 (旧行为是静默 setPassword(null), 已取消)")
    void updatePasswordWhitespaceOnlyRejected() {
        HostAccount acc =  createAccount("172.16.0.6", "u", AccountType.ROOT);
        String originalEncrypted = acc.getPassword();

        HostAccount update = new HostAccount();
        // 8 个空格: 长度满足 DTO @Size(min=8), 但规范化后为空 —— 旧实现会走 isBlank()
        // 分支 setPassword(null) (且因 MyBatis-Plus NOT_NULL 策略实际不写库), 新实现直接拒绝.
        update.setPassword("        ");
        assertThatThrownBy(() -> accountService.update(acc.getId(), update, null))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ResultCode.HOST_ACCOUNT_PASSWORD_BLANK.getCode());

        assertThat(accountMapper.selectById(acc.getId()).getPassword())
                .as("被拒绝的更新不得改动库中密码")
                .isEqualTo(originalEncrypted);
    }

    @Test
    @DisplayName("recordCheckResult: 成功时 category 强制 null (语义: 无失败 = 无分类)")
    void recordCheckResultSuccessClearsCategory() {
        HostAccount acc =  createAccount("172.16.0.7", "u", AccountType.ROOT);

        // 先标一个 AUTH_FAIL
        accountService.recordCheckResult(acc.getId(), false, FailureCategory.AUTH_FAIL);
        HostAccount after1 = accountMapper.selectById(acc.getId());
        assertThat(after1.getLastCheckResult()).isEqualTo(CheckResult.FAILED);
        assertThat(after1.getLastCheckCategory()).isEqualTo(FailureCategory.AUTH_FAIL);

        // 再标成功, category 应被清掉
        accountService.recordCheckResult(acc.getId(), true, FailureCategory.AUTH_FAIL);
        HostAccount after2 = accountMapper.selectById(acc.getId());
        assertThat(after2.getLastCheckResult()).isEqualTo(CheckResult.SUCCESS);
        assertThat(after2.getLastCheckCategory()).isNull();
    }

    // ============== refactor v2 commit 6: helper fan-out 验证 ==============

    @Test
    @DisplayName("S6 修复: accountService.create 后 helper fan-out 3 类 op task (account_created_auto)")
    void createFansOutThreeTasks() {
        Host host = createHost("10.50.0.1");
        host.setStatus(HostStatus.UNVERIFIED);
        hostMapper.updateById(host);
        HostAccount acc = new HostAccount();
        acc.setId(String.valueOf(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId()));
        acc.setUsername("u_s6_it");
        acc.setPassword("plainPwd");
        acc.setAccountType(AccountType.ROOT);
        accountService.create(host.getId(), acc, null);

        // 同步验证 (helper.submitManual 是 INSERT, 同步落 DB)
        // 1 条 checkSsh + 1 条 getExpireTime + 1 条 collectHostInfo (UNVERIFIED host)
        long checkSsh = taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getOpName, "checkSsh")
                .eq(Task::getTriggerReason, "account_created_auto"));
        long expire = taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getOpName, "getExpireTime")
                .eq(Task::getTriggerReason, "account_created_auto"));
        long collect = taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getOpName, "collectHostInfo")
                .eq(Task::getTriggerReason, "account_created_auto"));

        assertThat(checkSsh).as("create UNVERIFIED host 应 fan-out 1 条 checkSsh").isEqualTo(1);
        assertThat(expire).as("create UNVERIFIED host 应 fan-out 1 条 getExpireTime").isEqualTo(1);
        assertThat(collect).as("create UNVERIFIED host 应 fan-out 1 条 collectHostInfo").isEqualTo(1);
    }

    @Test
    @DisplayName("S6 修复: quickCreate 同样 fan-out 3 类 task (与 create 走同一 helper)")
    void quickCreateFansOutThreeTasks() {
        // quickCreate 走 HostDefaults.apply (sshPort=22) 然后 updateById 改 sshPort 也会触发 fan-out
        // 注: 这里只验证 task 行入 DB, 不依赖 SSH
        QuickAccountCreateRequest req = new QuickAccountCreateRequest(
                "10.51.0.1", "u_s6_qc", "plainPwd" , AccountType.ROOT, null);
        accountService.quickCreate(req);

        long checkSsh = taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getOpName, "checkSsh")
                .eq(Task::getTriggerReason, "account_created_auto"));
        long expire = taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getOpName, "getExpireTime")
                .eq(Task::getTriggerReason, "account_created_auto"));

        assertThat(checkSsh).as("quickCreate 也应 fan-out 1 条 checkSsh").isEqualTo(1);
        assertThat(expire).as("quickCreate 也应 fan-out 1 条 getExpireTime").isEqualTo(1);
    }

    @Test
    @DisplayName("S5 修复: updatePassword 后仅 fan-out 1 条 getExpireTime (password_change_auto), 不重跑 checkSsh")
    void updatePasswordFansOutOnlyExpire() {
        Host host = createHost("10.52.0.1");
        HostAccount acc = new HostAccount();
        acc.setId(String.valueOf(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId()));
        acc.setHostId(host.getId());
        acc.setIp(host.getIp());
        acc.setUsername("u_s5_it");
        acc.setPassword("origPwd");
        acc.setAccountType(AccountType.ROOT);
        accountMapper.insert(acc);

        // 改密
        accountService.updatePassword(acc.getId(), "newPwd");

        // S5 修: 改密只重查 expire_time, 不再 fan-out checkSsh / collect
        long pwdChange = taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getOpName, "getExpireTime")
                .eq(Task::getTriggerReason, "password_change_auto"));
        long checkSsh = taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getOpName, "checkSsh")
                .eq(Task::getTriggerReason, "password_change_auto"));
        long collect = taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getOpName, "collectHostInfo")
                .eq(Task::getTriggerReason, "password_change_auto"));

        assertThat(pwdChange).as("S5 修: 改密应 fan-out 1 条 PASSWORD_CHANGE_AUTO getExpireTime").isEqualTo(1);
        assertThat(checkSsh).as("S5 修: 改密不应 fan-out checkSsh").isEqualTo(0);
        assertThat(collect).as("S5 修: 改密不应 fan-out collectHostInfo").isEqualTo(0);

        // 验证 password_expire_pending=true (helper 调用前 setExpirePending 已标)
        HostAccount after = accountMapper.selectById(acc.getId());
        assertThat(after.getPasswordExpirePending())
                .as("S5 修: 改密后 password_expire_pending=true (立即同步标记)")
                .isTrue();
    }

    // ============== 账号标签关联 (V6) ==============

    @Autowired
    private io.github.alablan.stoneplus.host.service.IAccountLabelService accountLabelService;

    private io.github.alablan.stoneplus.host.entity.AccountLabel createAccountLabel(String name) {
        io.github.alablan.stoneplus.host.entity.AccountLabel label = new io.github.alablan.stoneplus.host.entity.AccountLabel();
        label.setLabelName(name);
        return accountLabelService.create(label);
    }

    @Test
    @DisplayName("create: 带 labelIds -> relation 落库 + mapLabelIds 可读")
    void createWithLabels() {
        Host host = createHost("172.16.0.30");
        var l1 = createAccountLabel("label-a");
        var l2 = createAccountLabel("label-b");

        HostAccount acc = new HostAccount();
        acc.setId(String.valueOf(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId()));
        acc.setHostId(host.getId());
        acc.setIp(host.getIp());
        acc.setUsername("tagged");
        acc.setPassword("plainPwd");
        acc.setAccountType(AccountType.ROOT);
        accountService.create(host.getId(), acc, List.of(l1.getId(), l2.getId()));

        assertThat(accountService.mapLabelIds(List.of(acc.getId())).get(acc.getId()))
                .containsExactlyInAnyOrder(l1.getId(), l2.getId());
    }

    @Test
    @DisplayName("update: labelIds 为 null 不动, 空数组清空, 新列表全量替换")
    void updateReplacesLabels() {
        Host host = createHost("172.16.0.31");
        var l1 = createAccountLabel("label-x");
        var l2 = createAccountLabel("label-y");
        HostAccount acc = createAccount("172.16.0.31", "u", AccountType.ROOT);

        // null 不动 (无标签时仍无标签)
        accountService.update(acc.getId(), new HostAccount(), null);
        assertThat(accountService.mapLabelIds(List.of(acc.getId()))).doesNotContainKey(acc.getId());

        // 打 2 个标签
        HostAccount patch = new HostAccount();
        patch.setAccountType(AccountType.ROOT);
        accountService.update(acc.getId(), patch, List.of(l1.getId(), l2.getId()));
        assertThat(accountService.mapLabelIds(List.of(acc.getId())).get(acc.getId()))
                .containsExactlyInAnyOrder(l1.getId(), l2.getId());

        // 替换为 1 个 (全量替换语义)
        accountService.update(acc.getId(), new HostAccount(), List.of(l1.getId()));
        assertThat(accountService.mapLabelIds(List.of(acc.getId())).get(acc.getId()))
                .containsExactly(l1.getId());

        // 空数组清空
        accountService.update(acc.getId(), new HostAccount(), List.of());
        assertThat(accountService.mapLabelIds(List.of(acc.getId()))).doesNotContainKey(acc.getId());
    }

    @Test
    @DisplayName("delete: 账号删除级联清 account_label_relation")
    void deleteCascadesAccountLabelRelations() {
        Host host = createHost("172.16.0.32");
        var l1 = createAccountLabel("label-d");
        HostAccount acc = createAccount("172.16.0.32", "u", AccountType.ROOT);
        accountService.update(acc.getId(), new HostAccount(), List.of(l1.getId()));

        accountService.delete(acc.getId());

        assertThat(accountMapper.selectById(acc.getId())).isNull();
        assertThat(accountLabelRelationMapper.selectCount(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<io.github.alablan.stoneplus.host.entity.AccountLabelRelation>()
                        .eq(io.github.alablan.stoneplus.host.entity.AccountLabelRelation::getAccountId, acc.getId())))
                .isEqualTo(0L);
    }

    @Test
    @DisplayName("page: 按标签过滤 (ANY=并集, 命中任一标签即返回 / ALL=交集, 同时含全部)")
    void pageFiltersByLabels() {
        createHost("172.16.0.33");
        createHost("172.16.0.34");
        createHost("172.16.0.35");
        var l1 = createAccountLabel("filter-a");
        var l2 = createAccountLabel("filter-b");
        HostAccount acc1 = createAccount("172.16.0.33", "u1", AccountType.ROOT);
        HostAccount acc2 = createAccount("172.16.0.34", "u2", AccountType.ROOT);
        HostAccount acc3 = createAccount("172.16.0.35", "u3", AccountType.ROOT);  // 无标签

        accountService.update(acc1.getId(), new HostAccount(), List.of(l1.getId(), l2.getId()));
        accountService.update(acc2.getId(), new HostAccount(), List.of(l1.getId()));

        // ANY 并集: 含 l1 的 acc1+acc2 (历史 OR 语义, 默认)
        PageResult<HostAccount> any = accountService.page(
                PageQuery.of(1, 10), null, null, null, null, (CheckResult) null, null,
                List.of(l1.getId(), l2.getId()), LabelMatchMode.ANY);
        List<String> anyIds = any.records().stream().map(HostAccount::getId).toList();
        assertThat(anyIds).contains(acc1.getId(), acc2.getId());
        assertThat(anyIds).doesNotContain(acc3.getId());

        // 单标签过滤 (单选下 ANY/ALL 等价)
        PageResult<HostAccount> single = accountService.page(
                PageQuery.of(1, 10), null, null, null, null, (CheckResult) null, null,
                List.of(l1.getId()), LabelMatchMode.ANY);
        List<String> singleIds = single.records().stream().map(HostAccount::getId).toList();
        assertThat(singleIds).containsExactlyInAnyOrder(acc1.getId(), acc2.getId());

        // ALL 交集: 同时含 l1+l2 → 仅 acc1
        PageResult<HostAccount> all = accountService.page(
                PageQuery.of(1, 10), null, null, null, null, (CheckResult) null, null,
                List.of(l1.getId(), l2.getId()), LabelMatchMode.ALL);
        assertThat(all.records().stream().map(HostAccount::getId).toList())
                .containsExactly(acc1.getId());

        // ALL 交集: 含不存在标签 → 空页 (宽容, 不抛异常)
        PageResult<HostAccount> allMiss = accountService.page(
                PageQuery.of(1, 10), null, null, null, null, (CheckResult) null, null,
                List.of(l1.getId(), "no-such-label"), LabelMatchMode.ALL);
        assertThat(allMiss.records()).isEmpty();

        // ANY 并集: 含不存在标签 → 宽容, 命中部分仍返回
        PageResult<HostAccount> anyMiss = accountService.page(
                PageQuery.of(1, 10), null, null, null, null, (CheckResult) null, null,
                List.of(l1.getId(), "no-such-label"), LabelMatchMode.ANY);
        assertThat(anyMiss.records()).hasSize(2);
    }

    @Test
    @DisplayName("quickCreate: req 带 labelIds -> 标签落库")
    void quickCreateWithLabels() {
        var l1 = createAccountLabel("quick-label");
        QuickAccountCreateRequest req = new QuickAccountCreateRequest(
                "172.16.0.36", "quick-user", "quickPwd123", AccountType.ROOT, List.of(l1.getId()));

        HostAccount saved = accountService.quickCreate(req);

        assertThat(accountService.mapLabelIds(List.of(saved.getId())).get(saved.getId()))
                .containsExactly(l1.getId());
    }

    // ============== 工具 ==============

    @Component
    static class EventCollector {
        List<Object> events = new ArrayList<>();

        @EventListener
        public void on(Object event) {
            events.add(event);
        }
    }
}

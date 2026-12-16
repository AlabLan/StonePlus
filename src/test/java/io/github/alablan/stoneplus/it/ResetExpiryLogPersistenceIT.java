package io.github.alablan.stoneplus.it;

import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.ResetExpiryLog;
import io.github.alablan.stoneplus.host.service.IResetExpiryLogService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * reset_expiry_log 数据层 round-trip + never 标记不变量.
 * <p>
 * 验证:
 * <ul>
 *   <li>{@code recordSuccess} 写库后能通过 {@code pageByAccount} 读出, 字段映射正确
 *       (含 after 回查值落库)</li>
 *   <li>{@code recordFailure} 写库后 category/message 正确, after 字段全 NULL/false</li>
 *   <li>never=true 时 expire_time 必须 NULL (不变量, before/after 双侧)</li>
 *   <li>分页 current/size 默认值与上限与 {@code IAccountHistoryService} 对齐</li>
 * </ul>
 *
 * @author Yanglf
 */
class ResetExpiryLogPersistenceIT extends IntegrationTestBase {

    @Autowired
    private IResetExpiryLogService resetExpiryLogService;

    @Test
    @DisplayName("recordSuccess_writesBeforeSnapshotAndStrategy: before_expire_time/strategy/result 正确落库")
    void recordSuccess_writesBeforeSnapshotAndStrategy() {
        HostAccount account = createAccount("10.0.0.1", "testuser", AccountType.NORMAL);
        Instant before = Instant.parse("2026-08-01T00:00:00Z");
        accountMapper.updatePasswordExpireTime(account.getId(), before, Instant.now());

        Instant after = Instant.parse("2026-09-13T00:00:00Z");
        resetExpiryLogService.recordSuccess(
                account.getId(), null, "CHAGE_D", before, false, after, false);

        PageResult<ResetExpiryLog> page = resetExpiryLogService.pageByAccount(account.getId(), 1, 20, null, null);
        assertThat(page.total()).isEqualTo(1);
        ResetExpiryLog log = page.records().get(0);
        assertThat(log.getResult()).isEqualTo(CheckResult.SUCCESS);
        assertThat(log.getStrategy()).isEqualTo("CHAGE_D");
        assertThat(log.getBeforeExpireTime()).isEqualTo(before);
        assertThat(log.getBeforeNeverExpire()).isFalse();
        // after 字段: 同连接 chage -l 回查值直接落库
        assertThat(log.getAfterExpireTime()).isEqualTo(after);
        assertThat(log.getAfterNeverExpire()).isFalse();
        assertThat(log.getCategory()).isNull();
        // create_time 由 AuditFillHandler 自动填, 必然非 NULL
        assertThat(log.getCreateTime()).isNotNull();
    }

    @Test
    @DisplayName("recordFailure_writesCategoryAndMessage: 失败路径下 category/message/result 正确")
    void recordFailure_writesCategoryAndMessage() {
        HostAccount account = createAccount("10.0.0.2", "failuser", AccountType.NORMAL);

        resetExpiryLogService.recordFailure(
                account.getId(), null, FailureCategory.AUTH_FAIL, "sudo 认证失败");

        PageResult<ResetExpiryLog> page = resetExpiryLogService.pageByAccount(account.getId(), 1, 20, null, null);
        assertThat(page.total()).isEqualTo(1);
        ResetExpiryLog log = page.records().get(0);
        assertThat(log.getResult()).isEqualTo(CheckResult.FAILED);
        assertThat(log.getCategory()).isEqualTo(FailureCategory.AUTH_FAIL);
        assertThat(log.getMessage()).isEqualTo("sudo 认证失败");
        assertThat(log.getStrategy()).isNull();
        assertThat(log.getAfterNeverExpire()).isFalse();
    }

    @Test
    @DisplayName("neverExpire_setsBeforeFlag: 永不过期账号 before_never_expire=true 且 before_expire_time=NULL")
    void neverExpire_setsBeforeFlag() {
        // 创建账号后 password_expire_time 默认 NULL, pending 默认 0
        HostAccount account = createAccount("10.0.0.3", "neveruser", AccountType.NORMAL);

        boolean neverExpire = accountService.isNeverExpire(account.getId());
        assertThat(neverExpire).as("NULL+pending=false 应判定为永不过期").isTrue();

        Instant beforeSnapshot = accountService.getPasswordExpireTimeSnapshot(account.getId());
        assertThat(beforeSnapshot).isNull();

        resetExpiryLogService.recordSuccess(
                account.getId(), null, "CHAGE_D", beforeSnapshot, true, null, true);

        PageResult<ResetExpiryLog> page = resetExpiryLogService.pageByAccount(account.getId(), 1, 20, null, null);
        ResetExpiryLog log = page.records().get(0);
        assertThat(log.getBeforeNeverExpire()).isTrue();
        // 不变量: never=true ⇒ before_expire_time 必须为 NULL
        assertThat(log.getBeforeExpireTime()).isNull();
        // after 侧同款不变量: after_never_expire=true ⇒ after_expire_time 必须为 NULL
        assertThat(log.getAfterNeverExpire()).isTrue();
        assertThat(log.getAfterExpireTime()).isNull();
    }

    @Test
    @DisplayName("pendingUnknown_isNotNeverExpire: pending=true 但 expire_time 为 NULL 时 不算永不过期")
    void pendingUnknown_isNotNeverExpire() {
        HostAccount account = createAccount("10.0.0.4", "pendinguser", AccountType.NORMAL);
        // 显式设 pending=true (模拟刚建账号还没查询)
        accountService.setExpirePending(account.getId(), true);

        boolean neverExpire = accountService.isNeverExpire(account.getId());
        assertThat(neverExpire).as("pending=true 时即便 expire_time=NULL 也不算永不过期").isFalse();

        resetExpiryLogService.recordSuccess(
                account.getId(), null, "CHAGE_D", null, false, null, false);

        PageResult<ResetExpiryLog> page = resetExpiryLogService.pageByAccount(account.getId(), 1, 20, null, null);
        ResetExpiryLog log = page.records().get(0);
        assertThat(log.getBeforeNeverExpire()).isFalse();
        assertThat(log.getBeforeExpireTime()).isNull();
    }

    @Test
    @DisplayName("pageByAccount_paramBounds: current<=0/size<=0/size>200 防御性规整")
    void pageByAccount_paramBounds() {
        HostAccount account = createAccount("10.0.0.5", "pageuser", AccountType.NORMAL);
        // 写 3 条
        resetExpiryLogService.recordSuccess(account.getId(), null, "CHAGE_D", null, false, null, false);
        resetExpiryLogService.recordFailure(account.getId(), null, FailureCategory.UNKNOWN, "m1");
        resetExpiryLogService.recordFailure(account.getId(), null, FailureCategory.UNKNOWN, "m2");

        // current<=0 → 1; size<=0 → 20
        PageResult<ResetExpiryLog> p1 = resetExpiryLogService.pageByAccount(account.getId(), -1, -1, null, null);
        assertThat(p1.current()).isEqualTo(1);
        assertThat(p1.size()).isEqualTo(20);
        assertThat(p1.total()).isEqualTo(3);

        // size>200 → 200
        PageResult<ResetExpiryLog> p2 = resetExpiryLogService.pageByAccount(account.getId(), 1, 999, null, null);
        assertThat(p2.size()).isEqualTo(200);
    }

    @Test
    @DisplayName("pageByAccount_paginatesAndOrdersDesc: 多页时按 create_time DESC 倒序, current=2 取后段")
    void pageByAccount_paginatesAndOrdersDesc() {
        HostAccount account = createAccount("10.0.0.6", "multipage", AccountType.NORMAL);
        // 写 25 条
        for (int i = 0; i < 25; i++) {
            resetExpiryLogService.recordSuccess(account.getId(), null, "CHAGE_D", null, false, null, false);
        }

        PageResult<ResetExpiryLog> p1 = resetExpiryLogService.pageByAccount(account.getId(), 1, 10, null, null);
        assertThat(p1.total()).isEqualTo(25);
        assertThat(p1.records()).hasSize(10);

        PageResult<ResetExpiryLog> p2 = resetExpiryLogService.pageByAccount(account.getId(), 2, 10, null, null);
        assertThat(p2.records()).hasSize(10);

        PageResult<ResetExpiryLog> p3 = resetExpiryLogService.pageByAccount(account.getId(), 3, 10, null, null);
        assertThat(p3.records()).hasSize(5);

        // 跨页 create_time 单调递减
        Instant lastOfP1 = p1.records().get(p1.records().size() - 1).getCreateTime();
        Instant firstOfP2 = p2.records().get(0).getCreateTime();
        assertThat(lastOfP1).isAfterOrEqualTo(firstOfP2);
    }
}
package io.github.alablan.stoneplus.host.service.impl;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.CheckType;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostAccountCheckLog;
import io.github.alablan.stoneplus.host.service.IAccountExpireTimeOutcomeService;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AccountExpireTimeOutcomeServiceImpl} 集成测试.
 * <p>
 * 验证 {@link IAccountExpireTimeOutcomeService#persist} 与 {@link IAccountExpireTimeOutcomeService#recordFailure}
 * 的副作用: {@code host_account.password_expire_*} + {@code host_account_check_log}.
 *
 * @author Yanglf
 */
class AccountExpireTimeOutcomeServiceImplIT extends IntegrationTestBase {

    @org.springframework.beans.factory.annotation.Autowired
    IAccountExpireTimeOutcomeService outcomeService;

    @org.springframework.beans.factory.annotation.Autowired
    IHostAccountService localAccountService;  // 用 local 引用避免与基类 accountService 重名冲突

    private HostAccount stubAccount() {
        return createAccount("10.0.0.1", "root", AccountType.ROOT);
    }

    @Test
    @DisplayName("persist(future, false) → password_expire_time 已更新 + pending=0 + check_log 行 EXPIRE_QUERY/SUCCESS/expire_time=值")
    void persist_futureDate_fullSideEffects() {
        HostAccount acc = stubAccount();
        Instant future = Instant.parse("2099-12-31T00:00:00Z");

        outcomeService.persist(acc, future, false);

        HostAccount after = accountMapper.selectById(acc.getId());
        assertThat(after.getPasswordExpireTime()).isEqualTo(future);
        assertThat(after.getPasswordExpirePending()).isFalse();

        java.util.List<HostAccountCheckLog> logs = checkLogMapper.selectList(
                Wrappers.<HostAccountCheckLog>lambdaQuery()
                        .eq(HostAccountCheckLog::getAccountId, acc.getId())
                        .eq(HostAccountCheckLog::getCheckType, CheckType.EXPIRE_QUERY));
        assertThat(logs).hasSize(1);
        assertThat(logs.get(0).getResult()).isEqualTo(CheckResult.SUCCESS);
        assertThat(logs.get(0).getCategory()).isNull();
        assertThat(logs.get(0).getExpireTime()).isEqualTo(future);
        assertThat(logs.get(0).getMessage()).isNull();
    }

    @Test
    @DisplayName("persist(null, true) → password_expire_time=NULL + pending=0 + check_log expire_time=NULL")
    void persist_never_nullExpireTime() {
        HostAccount acc = stubAccount();

        outcomeService.persist(acc, null, true);

        HostAccount after = accountMapper.selectById(acc.getId());
        assertThat(after.getPasswordExpireTime()).isNull();
        assertThat(after.getPasswordExpirePending()).isFalse();

        java.util.List<HostAccountCheckLog> logs = checkLogMapper.selectList(
                Wrappers.<HostAccountCheckLog>lambdaQuery()
                        .eq(HostAccountCheckLog::getAccountId, acc.getId()));
        assertThat(logs).hasSize(1);
        assertThat(logs.get(0).getExpireTime()).isNull();
        assertThat(logs.get(0).getResult()).isEqualTo(CheckResult.SUCCESS);
    }

    @Test
    @DisplayName("recordFailure → password_expire_time 不变 + pending 保持 + check_log 行 FAILED/category=cat/message=msg")
    void recordFailure_preservesOldExpireTime() {
        HostAccount acc = stubAccount();
        // 模拟"导入后待回填"场景: pending=true + 已有旧 expire_time
        localAccountService.setExpirePending(acc.getId(), true);
        Instant oldTime = Instant.parse("2030-01-01T00:00:00Z");
        localAccountService.updatePasswordExpireTime(acc.getId(), oldTime);

        HostAccount refreshed = accountMapper.selectById(acc.getId());
        assertThat(refreshed.getPasswordExpirePending()).isTrue();

        outcomeService.recordFailure(refreshed, "auth failed", FailureCategory.AUTH_FAIL);

        HostAccount after = accountMapper.selectById(acc.getId());
        // 失败路径不动 password_expire_time 和 pending
        assertThat(after.getPasswordExpireTime()).isEqualTo(oldTime);
        assertThat(after.getPasswordExpirePending()).isTrue();

        java.util.List<HostAccountCheckLog> logs = checkLogMapper.selectList(
                Wrappers.<HostAccountCheckLog>lambdaQuery()
                        .eq(HostAccountCheckLog::getAccountId, acc.getId())
                        .eq(HostAccountCheckLog::getCheckType, CheckType.EXPIRE_QUERY));
        assertThat(logs).hasSize(1);
        assertThat(logs.get(0).getResult()).isEqualTo(CheckResult.FAILED);
        assertThat(logs.get(0).getCategory()).isEqualTo(FailureCategory.AUTH_FAIL);
        assertThat(logs.get(0).getMessage()).isEqualTo("auth failed");
        // 失败时 expire_time 字段为 null (历史表语义: 失败时不填过期时间)
        assertThat(logs.get(0).getExpireTime()).isNull();
    }
}
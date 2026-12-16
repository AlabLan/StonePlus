package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.ops.FallbackChains;
import io.github.alablan.stoneplus.host.ops.FallbackChains.FallbackExecutor;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link FallbackChains} 单元测试 — 排序 / 过滤 / 截断语义.
 *
 * @author Yanglf
 */
class FallbackChainsTest {

    private static HostAccount account(String username, AccountType type, CheckResult check, String password) {
        HostAccount a = new HostAccount();
        a.setId("id-" + username);
        a.setUsername(username);
        a.setAccountType(type);
        a.setLastCheckResult(check);
        a.setPassword(password);
        return a;
    }

    @Test
    void successFirstThenPrivilegeDesc() {
        List<HostAccount> pool = List.of(
                account("sudoPass", AccountType.SUDO_PASS, CheckResult.SUCCESS, "p"),
                account("rootBad", AccountType.ROOT, CheckResult.FAILED, "p"),
                account("nopass", AccountType.SUDO_NOPASS, CheckResult.SUCCESS, "p"));
        List<FallbackExecutor> chain = FallbackChains.build(pool, Set.of("self"), true, 3);
        // SUCCESS 组内 privilege 降序: SUDO_NOPASS(80) > SUDO_PASS(60); FAILED 的 root 排后
        assertEquals("nopass", chain.get(0).username());
        assertEquals("sudoPass", chain.get(1).username());
        assertEquals("rootBad", chain.get(2).username());
    }

    @Test
    void noSuccessFallsBackToPrivilegeDesc() {
        List<HostAccount> pool = List.of(
                account("nopass", AccountType.SUDO_NOPASS, CheckResult.UNCHECKED, "p"),
                account("root", AccountType.ROOT, CheckResult.FAILED, "p"));
        List<FallbackExecutor> chain = FallbackChains.build(pool, Set.of(), true, 3);
        // 全部无 SUCCESS → 退化按 privilege 降序: ROOT(100) > SUDO_NOPASS(80)
        assertEquals("root", chain.get(0).username());
        assertEquals("nopass", chain.get(1).username());
    }

    @Test
    void excludesSelfAndNullType() {
        List<HostAccount> pool = List.of(
                account("self", AccountType.ROOT, CheckResult.SUCCESS, "p"),
                account("bad", null, CheckResult.SUCCESS, "p"),
                account("other", AccountType.SUDO_NOPASS, CheckResult.SUCCESS, "p"));
        List<FallbackExecutor> chain = FallbackChains.build(pool, Set.of("self"), true, 3);
        assertEquals(1, chain.size());
        assertEquals("other", chain.getFirst().username());
    }

    @Test
    void canSudoFilterKeepsNormalOut() {
        List<HostAccount> pool = List.of(
                account("normal", AccountType.NORMAL, CheckResult.SUCCESS, "p"),
                account("nopass", AccountType.SUDO_NOPASS, CheckResult.UNCHECKED, "p"));
        // requireCanSudo=true: NORMAL 被剔除
        List<FallbackExecutor> sudoPool = FallbackChains.build(pool, Set.of(), true, 3);
        assertEquals(1, sudoPool.size());
        assertEquals("nopass", sudoPool.getFirst().username());
        // requireCanSudo=false (collectHostInfo 采集池): NORMAL 保留且 SUCCESS 优先
        List<FallbackExecutor> fullPool = FallbackChains.build(pool, Set.of(), false, 3);
        assertEquals(2, fullPool.size());
        assertEquals("normal", fullPool.getFirst().username());
    }

    @Test
    void nullPasswordExcluded() {
        List<HostAccount> pool = List.of(
                account("noPwd", AccountType.ROOT, CheckResult.SUCCESS, null),
                account("blankPwd", AccountType.SUDO_NOPASS, CheckResult.SUCCESS, "  "),
                account("ok", AccountType.SUDO_PASS, CheckResult.UNCHECKED, "p"));
        List<FallbackExecutor> chain = FallbackChains.build(pool, Set.of(), true, 3);
        assertEquals(1, chain.size());
        assertEquals("ok", chain.getFirst().username());
    }

    @Test
    void capTruncates() {
        List<HostAccount> pool = List.of(
                account("a", AccountType.ROOT, CheckResult.SUCCESS, "p"),
                account("b", AccountType.SUDO_NOPASS, CheckResult.SUCCESS, "p"),
                account("c", AccountType.SUDO_PASS, CheckResult.SUCCESS, "p"));
        assertEquals(3, FallbackChains.build(pool, Set.of(), true, FallbackChains.DEFAULT_CAP).size());
        assertEquals(2, FallbackChains.build(pool, Set.of(), true, 2).size());
    }

    @Test
    void emptyPoolReturnsEmptyChain() {
        assertTrue(FallbackChains.build(List.of(), Set.of(), true, 3).isEmpty());
        assertTrue(FallbackChains.build(null, null, true, 3).isEmpty());
    }

    @Test
    void chainCarriesAccountIdAndType() {
        List<HostAccount> pool = List.of(account("root", AccountType.ROOT, CheckResult.SUCCESS, "p"));
        FallbackExecutor fe = FallbackChains.build(pool, Set.of(), true, 3).getFirst();
        assertEquals("id-root", fe.accountId());
        assertEquals(AccountType.ROOT, fe.accountType());
        assertEquals("root", fe.username());
    }
}

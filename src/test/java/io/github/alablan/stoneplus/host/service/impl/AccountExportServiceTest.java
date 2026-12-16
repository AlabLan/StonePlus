package io.github.alablan.stoneplus.host.service.impl;

import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.permission.constant.BuiltinRoles;
import io.github.alablan.stoneplus.host.controller.AccountController;
import io.github.alablan.stoneplus.host.controller.AccountExportController;
import io.github.alablan.stoneplus.host.entity.AccountExportScope;
import io.github.alablan.stoneplus.host.entity.AccountLabel;
import io.github.alablan.stoneplus.host.entity.AccountLabelRelation;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.AccountLabelRelationMapper;
import io.github.alablan.stoneplus.host.mapper.HostAccountCheckLogMapper;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.service.IAccountLabelService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.host.service.HostCredentialService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AccountExportService} 行装配契约 + {@link AccountExportController} 权限注解锁定.
 * <p>
 * 重点盯三类容易静默漂移的点:
 * <ul>
 *     <li>11 列顺序与 {@link AccountExportExcelTemplate#COLUMN_HEADERS} 一一对应
 *         (表头与数据是两份独立常量/装配逻辑, 错位不报错只串列);</li>
 *     <li>密码解密失败兜底 (单行 "解密失败", 不拖垮整个导出);</li>
 *     <li>过期时间三态 (时间 / 待查询 / 永不过期) 成对读 expireTime + pending;</li>
 *     <li>三种 scope 的行级差异: "校验结果"列按行取值, "失败类型/失败原因"仅 FAILED 行有值.</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class AccountExportServiceTest {

    @Mock
    private HostAccountMapper accountMapper;
    @Mock
    private HostAccountCheckLogMapper checkLogMapper;
    @Mock
    private AccountLabelRelationMapper labelRelationMapper;
    @Mock
    private IAccountLabelService accountLabelService;
    @Mock
    private IHostService hostService;
    @Mock
    private HostCredentialService credentialService;

    @InjectMocks
    private AccountExportService service;

    // ============== 权限契约 ==============

    @Test
    void controllerPermissionMatchesPlainPasswordQuery() throws NoSuchMethodException {
        // 换芯后契约 (@RequiresPermission, SPEC_PERMISSION_SYSTEM 附录 A):
        // 导出与明文密码查询同档 — v3 两点的种子授权都落在 SENSITIVE_DATA 卡
        RequiresPermission exportAnn = AccountExportController.class.getAnnotation(RequiresPermission.class);
        assertThat(exportAnn).isNotNull();
        assertThat(exportAnn.value()).isEqualTo("account:export");

        RequiresPermission plainPwdAnn = AccountController.class
                .getMethod("getPlainPasswordById", String.class)
                .getAnnotation(RequiresPermission.class);
        assertThat(plainPwdAnn).isNotNull();
        assertThat(plainPwdAnn.value()).isEqualTo("account:password:view");

        // v3 (2026-11-04): 涉敏两点专属 SENSITIVE_DATA 卡, 不预挂任何岗位角色 (连 FULL_OPERATOR 都不含)
        assertThat(BuiltinRoles.PRESET_GRANTS.get(BuiltinRoles.SENSITIVE_DATA))
                .contains(exportAnn.value(), plainPwdAnn.value());
        assertThat(BuiltinRoles.PRESET_GRANTS.get(BuiltinRoles.FULL_OPERATOR))
                .doesNotContain(exportAnn.value(), plainPwdAnn.value());
    }

    // ============== 行装配 ==============

    @Test
    void noFailedAccountsReturnsEmptyRows() {
        when(accountMapper.selectFailedAccounts()).thenReturn(List.of());

        List<List<String>> rows = service.loadRows("Asia/Shanghai", AccountExportScope.FAILED);

        assertThat(rows).isEmpty();
        verify(checkLogMapper, never()).selectLatestLoginCheckMessages(anyList());
    }

    @Test
    void rowAssemblesAllElevenColumnsInHeaderOrder() {
        HostAccount account = failedAccount("a-1", "192.168.1.10", "root");
        account.setPassword("cipher");
        account.setLastCheckCategory(FailureCategory.AUTH_FAIL);
        account.setLastCheckTime(Instant.parse("2026-07-19T03:00:00Z"));
        account.setPasswordExpireTime(Instant.parse("2026-08-19T00:00:00Z"));

        Host host = new Host();
        host.setId("h-1");
        host.setHostname("app-server-01");

        stubCommon(AccountExportScope.FAILED, account, host);
        when(credentialService.decrypt("cipher")).thenReturn("Plain@123");
        when(checkLogMapper.selectLatestLoginCheckMessages(List.of("a-1"))).thenReturn(
                List.of(Map.of("accountId", "a-1", "message", "Permission denied (publickey,password)")));
        when(labelRelationMapper.selectByAccountIds(List.of("a-1"))).thenReturn(List.of(
                relation("a-1", "l-1"), relation("a-1", "l-2")));
        when(accountLabelService.list()).thenReturn(List.of(label("l-1", "生产环境"), label("l-2", "核心机")));

        List<List<String>> rows = service.loadRows("Asia/Shanghai", AccountExportScope.FAILED);

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsExactly(
                "192.168.1.10",
                "app-server-01",
                "root",
                "Plain@123",
                "ROOT",
                "生产环境、核心机",
                "2026-07-19 11:00:00",   // UTC 03:00 → Asia/Shanghai
                "失败",
                "AUTH_FAIL",
                "Permission denied (publickey,password)",
                "2026-08-19 08:00:00"
        );
    }

    @Test
    void decryptFailureWritesPlaceholderInsteadOfFailingExport() {
        HostAccount broken = failedAccount("a-1", "192.168.1.10", "root");
        broken.setPassword("stale-cipher");
        broken.setLastCheckCategory(FailureCategory.AUTH_FAIL);

        HostAccount noPassword = failedAccount("a-2", "192.168.1.11", "deploy");
        noPassword.setPassword(null);
        noPassword.setLastCheckCategory(FailureCategory.NETWORK_ERROR);

        stubCommon(AccountExportScope.FAILED, List.of(broken, noPassword), List.of());
        when(credentialService.decrypt("stale-cipher")).thenReturn(null);  // AES key 换过的存量密文

        List<List<String>> rows = service.loadRows(null, AccountExportScope.FAILED);

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).get(3)).isEqualTo(AccountExportService.DECRYPT_FAILED_TEXT);
        assertThat(rows.get(1).get(3)).isEmpty();  // 无密文 ≠ 解密失败
    }

    @Test
    void expireTimeThreeStatesPairedWithPendingFlag() {
        HostAccount withTime = failedAccount("a-1", "192.168.1.10", "root");
        withTime.setPasswordExpireTime(Instant.parse("2026-08-19T00:00:00Z"));
        withTime.setPasswordExpirePending(true);   // 有值 + 待回查 → 仍展示值

        HostAccount pending = failedAccount("a-2", "192.168.1.11", "deploy");
        pending.setPasswordExpireTime(null);
        pending.setPasswordExpirePending(true);    // 无值 + 待查询

        HostAccount never = failedAccount("a-3", "192.168.1.12", "app");
        never.setPasswordExpireTime(null);
        never.setPasswordExpirePending(false);     // 无值 + 已确认 → 永不过期

        stubCommon(AccountExportScope.FAILED, List.of(withTime, pending, never), List.of());

        List<List<String>> rows = service.loadRows("UTC", AccountExportScope.FAILED);

        assertThat(rows.get(0).get(10)).isEqualTo("2026-08-19 00:00:00");
        assertThat(rows.get(1).get(10)).isEqualTo("待查询");
        assertThat(rows.get(2).get(10)).isEqualTo("永不过期");
    }

    @Test
    void orphanAccountAndUnresolvedTimezoneDoNotBreakExport() {
        HostAccount orphan = failedAccount("a-1", "192.168.1.10", "root");
        orphan.setHostId("ghost-host");            // host 已删的孤儿账号
        orphan.setLastCheckCategory(null);         // FAILED 但分类缺失 (防御位)

        stubCommon(AccountExportScope.FAILED, List.of(orphan), List.of());    // hostId 查不到 host → hostMap 无命中

        List<List<String>> rows = service.loadRows("Not/AZone", AccountExportScope.FAILED);  // 非法时区回退 UTC

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get(1)).isEmpty();
        assertThat(rows.get(0).get(8)).isEmpty();
    }

    @Test
    void latestCheckMessageDeduplicatesSameSecondRows() {
        HostAccount account = failedAccount("a-1", "192.168.1.10", "root");
        account.setLastCheckCategory(FailureCategory.AUTH_FAIL);

        stubCommon(AccountExportScope.FAILED, account, null);
        // 同一秒两条历史 (极端并发): join 会返回两行, putIfAbsent 取先到一条
        when(checkLogMapper.selectLatestLoginCheckMessages(List.of("a-1"))).thenReturn(List.of(
                Map.of("accountId", "a-1", "message", "first"),
                Map.of("accountId", "a-1", "message", "second")));

        List<List<String>> rows = service.loadRows("UTC", AccountExportScope.FAILED);

        assertThat(rows.get(0).get(9)).isEqualTo("first");
    }

    // ============== scope 差异 ==============

    @Test
    void successScopeWritesSuccessLabelAndBlankFailureColumns() {
        HostAccount account = successAccount("a-1", "192.168.1.10", "root");
        account.setPassword("cipher");
        account.setLastCheckTime(Instant.parse("2026-07-19T03:00:00Z"));

        stubCommon(AccountExportScope.SUCCESS, List.of(account), List.of());
        when(credentialService.decrypt("cipher")).thenReturn("Plain@123");
        // 成功账号也有最近 LOGIN_CHECK message ("登录成功"类文案) — 但不得进"失败原因"列
        when(checkLogMapper.selectLatestLoginCheckMessages(List.of("a-1"))).thenReturn(
                List.of(Map.of("accountId", "a-1", "message", "登录成功")));

        List<List<String>> rows = service.loadRows("UTC", AccountExportScope.SUCCESS);

        assertThat(rows.get(0).get(7)).isEqualTo("成功");   // 校验结果
        assertThat(rows.get(0).get(8)).isEmpty();           // 失败类型
        assertThat(rows.get(0).get(9)).isEmpty();           // 失败原因 (成功行留空)
    }

    @Test
    void allScopeLabelsEachRowByItsOwnCheckResult() {
        HostAccount success = successAccount("a-1", "192.168.1.10", "root");
        HostAccount failed = failedAccount("a-2", "192.168.1.11", "deploy");
        failed.setLastCheckCategory(FailureCategory.AUTH_FAIL);
        HostAccount unchecked = uncheckedAccount("a-3", "192.168.1.12", "app");

        stubCommon(AccountExportScope.ALL, List.of(success, failed, unchecked), List.of());
        when(checkLogMapper.selectLatestLoginCheckMessages(anyList())).thenReturn(
                List.of(Map.of("accountId", "a-2", "message", "Permission denied")));

        List<List<String>> rows = service.loadRows("UTC", AccountExportScope.ALL);

        assertThat(rows).hasSize(3);
        // 成功行: 校验结果=成功, 失败两列留空
        assertThat(rows.get(0).get(7)).isEqualTo("成功");
        assertThat(rows.get(0).get(9)).isEmpty();
        // 失败行: 失败类型/失败原因照常填充
        assertThat(rows.get(1).get(7)).isEqualTo("失败");
        assertThat(rows.get(1).get(8)).isEqualTo("AUTH_FAIL");
        assertThat(rows.get(1).get(9)).isEqualTo("Permission denied");
        // 未校验行 (last_check_result = NULL)
        assertThat(rows.get(2).get(7)).isEqualTo("未校验");
        assertThat(rows.get(2).get(9)).isEmpty();
    }

    // ============== 造数辅助 ==============

    private HostAccount baseAccount(String id, String ip, String username) {
        HostAccount account = new HostAccount();
        account.setId(id);
        account.setHostId("h-1");
        account.setIp(ip);
        account.setUsername(username);
        account.setAccountType(AccountType.ROOT);
        return account;
    }

    private HostAccount failedAccount(String id, String ip, String username) {
        HostAccount account = baseAccount(id, ip, username);
        account.setLastCheckResult(CheckResult.FAILED);
        return account;
    }

    private HostAccount successAccount(String id, String ip, String username) {
        HostAccount account = baseAccount(id, ip, username);
        account.setLastCheckResult(CheckResult.SUCCESS);
        return account;
    }

    private HostAccount uncheckedAccount(String id, String ip, String username) {
        // lastCheckResult 保持 null = 从未校验 (DB 业务态 UNCHECKED)
        return baseAccount(id, ip, username);
    }

    private void stubCommon(AccountExportScope scope, HostAccount account, Host host) {
        stubCommon(scope, List.of(account), host == null ? List.of() : List.of(host));
    }

    private void stubCommon(AccountExportScope scope, List<HostAccount> accounts, List<Host> hosts) {
        switch (scope) {
            case FAILED -> when(accountMapper.selectFailedAccounts()).thenReturn(accounts);
            case SUCCESS -> when(accountMapper.selectSuccessAccounts()).thenReturn(accounts);
            case ALL -> when(accountMapper.selectAllAccounts()).thenReturn(accounts);
        }
        lenient().when(hostService.listByIds(anyList())).thenReturn(hosts);
        lenient().when(checkLogMapper.selectLatestLoginCheckMessages(anyList())).thenReturn(List.of());
        lenient().when(labelRelationMapper.selectByAccountIds(anyList())).thenReturn(List.of());
        lenient().when(accountLabelService.list()).thenReturn(List.of());
    }

    private AccountLabelRelation relation(String accountId, String labelId) {
        AccountLabelRelation rel = new AccountLabelRelation();
        rel.setAccountId(accountId);
        rel.setLabelId(labelId);
        return rel;
    }

    private AccountLabel label(String id, String name) {
        AccountLabel label = new AccountLabel();
        label.setId(id);
        label.setLabelName(name);
        return label;
    }
}

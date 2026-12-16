package io.github.alablan.stoneplus.host.ops.resetexpiry;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.ops.AbstractAccountTargetResolver;
import io.github.alablan.stoneplus.host.ops.FallbackChains;
import io.github.alablan.stoneplus.host.ops.FallbackChains.FallbackExecutor;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryConfig.TargetInfo;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * resetExpiry 目标解析器 — 身份分层解析.
 * <p>
 * 与 checkSsh/getExpireTime 的单身份模式不同, resetExpiry 需根据目标账号类型决定操作方式:
 * <ul>
 *   <li>ROOT / SUDO_NOPASS / SUDO_PASS → 默认自己给自己延期 (chage -d 无自锁风险);
 *       目标自身密码错误时退化为其他 canSudo 账号代操作</li>
 *   <li>NORMAL → 找同 host 下 canSudo 账号代为操作</li>
 * </ul>
 * <p>
 * <strong>executor 选择统一算法 (可连接性优先, 权限其次)</strong>:
 * 候选 = 同 host 全部 canSudo 账号 (含目标自身); 优先选最近一次 checkSsh 成功
 * ({@code lastCheckResult == SUCCESS}) 的账号, 池内按 {@code privilege} 降序; 无 SUCCESS
 * 时退化按 privilege 降序 (至少尝试一次). 修复动机: 旧算法无条件按 privilege 降序,
 * root 密码错误时即使 sudo_pass 密码正确也选 root → SSH 失败 → 操作失败.
 * <p>
 * 解析结果写入 config 的 {@code targetInfoByOperatorKey} 和 {@code noOperatorIdentityKeys},
 * Task 执行时直接读取, 不再查 DB.
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class ResetExpiryTargetResolver extends AbstractAccountTargetResolver<ResetExpiryConfig> {

    // 兜底端口用基类的 DEFAULT_SSH_PORT (它指向 HostDefaults.DEFAULT_SSH_PORT 这个唯一真相源);
    // 本类此前自带一份 private static final 22 —— 与基类同名字段构成"字段遮蔽", 且是第三份真相

    public ResetExpiryTargetResolver(IHostService hostService, IHostAccountService accountService) {
        super(hostService, accountService);
    }

    @Override
    public List<HostIdentity> resolve(ResetExpiryConfig config) {
        // 1) 三态解析拿到 target accounts (同基类逻辑)
        List<HostAccount> targets = resolveTargetAccounts(config);

        // 2) 按 hostId 分组
        Map<String, List<HostAccount>> byHost = new LinkedHashMap<>();
        for (HostAccount target : targets) {
            byHost.computeIfAbsent(target.getHostId(), k -> new ArrayList<>()).add(target);
        }

        // 3) 对每个 target, 按 accountType 决定 executor
        List<HostIdentity> result = new ArrayList<>(targets.size());
        Map<String, TargetInfo> targetInfoMap = new LinkedHashMap<>(targets.size(), 1.0f);
        Set<String> noExecutorKeys = new HashSet<>();
        // accountIdByIdentityKey: 复用基类字段, 供 ItemWriter 使用
        Map<String, String> accountIdByKey = new LinkedHashMap<>(targets.size(), 1.0f);

        for (var entry : byHost.entrySet()) {
            String hostId = entry.getKey();
            List<HostAccount> targetsOnHost = entry.getValue();

            // 查同 host 下所有账号 (用于挑选 executor — canSudo 账号池)
            List<HostAccount> allAccountsOnHost = accountService.listByHostId(hostId);

            for (HostAccount target : targetsOnHost) {
                // 统一选 executor: 候选 = 同 host 全部 canSudo 账号 (含目标自身),
                // 可连接性优先 (SUCCESS), 权限其次 — 算法合并进 FallbackChains,
                // cap=1 取首元素即原 pickBestExecutor 的"最优账号"
                List<FallbackExecutor> ranked = FallbackChains.build(
                        allAccountsOnHost, null, true, 1);
                FallbackExecutor best = ranked.isEmpty() ? null : ranked.getFirst();

                // 构建 identity (用 executor 的身份建立 SSH 连接)
                var host = hostService.getByIp(target.getIp());
                int port = (host != null && host.getSshPort() != null) ? host.getSshPort() : DEFAULT_SSH_PORT;

                HostIdentity identity;
                if (best == null) {
                    // 无特权账号 → 仍返回 identity (用 target 自身), 标记为快速失败
                    identity = new HostIdentity(target.getIp(), target.getUsername(), port);
                    noExecutorKeys.add(identity.toString());
                } else {
                    identity = new HostIdentity(target.getIp(), best.username(), port);
                }

                // 降级候选链: 排除目标自己 + 主 executor (主尝试已用过), 同主机 canSudo, cap 3
                // (目标自身可能就是主 executor, 用 HashSet 去重防 Set.of 重复元素抛错)
                List<FallbackExecutor> fallbackChain = List.of();
                if (best != null) {
                    Set<String> excludeUsernames = new HashSet<>();
                    excludeUsernames.add(target.getUsername());
                    excludeUsernames.add(best.username());
                    fallbackChain = FallbackChains.build(
                            allAccountsOnHost, excludeUsernames, true, FallbackChains.DEFAULT_CAP);
                }

                result.add(identity);
                targetInfoMap.put(identity.toString(), new TargetInfo(
                        target.getId(),
                        target.getUsername(),
                        target.getHostId(),
                        best != null ? best.accountType() : null,
                        best != null ? best.accountId() : null,
                        fallbackChain
                ));
                accountIdByKey.put(identity.toString(), target.getId());
            }
        }

        config.setTargetInfoByOperatorKey(targetInfoMap);
        config.setNoOperatorIdentityKeys(noExecutorKeys);
        config.setAccountIdByIdentityKey(accountIdByKey);
        log.debug("[resetExpiry] 解析完成: targets={}, noExecutor={}", result.size(), noExecutorKeys.size());
        return result;
    }

    /**
     * 三态解析目标账号 (复用基类逻辑的简化版).
     * <p>
     * 与基类 {@code resolve} 不同, 这里只拿 accounts 列表, 不直接构建 identity
     * (因为 resetExpiry 的 identity 由 operator 决定, 不是 target 自身).
     */
    private List<HostAccount> resolveTargetAccounts(ResetExpiryConfig config) {
        // 1) accountIds 模式
        if (config.getAccountIds() != null && !config.getAccountIds().isEmpty()) {
            return accountService.listByIds(config.getAccountIds());
        }
        // 2) identities 模式 (内部单元测试) — 此模式不适用于 resetExpiry 的分层逻辑, 返回空
        if (config.getIdentities() != null && !config.getIdentities().isEmpty()) {
            log.warn("[resetExpiry] identities 模式不支持分层解析, 请改用 accountIds 模式");
            return List.of();
        }
        // 3) 全集模式
        HostStatus filter = config.getHostStatusFilter();
        if (filter == null) {
            return accountService.listAllEnabled();
        }
        return accountService.listAllCheckable(filter);
    }

    @Override
    protected String opName() {
        return "resetExpiry";
    }

    @Override
    protected HostStatus defaultStatusFilter() {
        return null; // 默认不过滤 (全集)
    }
}

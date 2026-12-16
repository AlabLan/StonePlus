package io.github.alablan.stoneplus.host.ops.changepassword;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.ops.AbstractAccountTargetResolver;
import io.github.alablan.stoneplus.host.ops.FallbackChains;
import io.github.alablan.stoneplus.host.ops.FallbackChains.FallbackExecutor;
import io.github.alablan.stoneplus.host.ops.changepassword.ChangePasswordConfig.TargetInfo;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.ResolvedTarget;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * changePassword 目标解析器 — 为「每个被改密的账号」产出一个独立 {@link ResolvedTarget}.
 *
 * <h2>与 resetExpiry 的两处关键差异</h2>
 * <ol>
 *   <li><b>override {@code resolveTargets} 而非 {@code resolve}</b> (P0-1): 产出
 *       {@code ResolvedTarget(executorIdentity, targetId=accountId)}. 同主机多账号会落到同一个
 *       executor 身份 ⇒ identity 重复但 targetId 不同, Pipeline 不去重, 一个都不会漏.
 *       resetExpiry 走的是 identity 键 (它幂等, 碰撞后果轻); 改密绝不能沿用那个模型.</li>
 *   <li><b>顺带快照"改密前"状态</b>: 老密码密文 + 老过期时间. 这两样只能在<b>还没动任何密码</b>
 *       的时刻取 —— resolve 恰好是那个时刻, 且此时账号实体已在手 (零额外查询).
 *       让 ResultHandler / ItemWriter 事后去读 host_account 会拿到"改密后"的值 (平台密文
 *       在 ResultHandler 里刚被覆盖), 老密码就永久丢了.</li>
 * </ol>
 * 所以本类只提供 {@code resolveTargets}: 接口要求的 {@code resolve} 在本 op <b>语义不成立</b>
 * (identity 是执行账号而非目标账号), 已由 {@link #resolve} 显式抛错兜住 —— 给一个"看起来能用、
 * 实际会改错账号"的返回值比直接失败更糟.
 *
 * <h2>executor 选主 (D12, 与 resetExpiry 同一份算法)</h2>
 * {@code FallbackChains.build(同主机全部账号, excludeUsernames=null, requireCanSudo=true, cap=1)}
 * —— 可连接性优先 ({@code lastCheckResult==SUCCESS} 成组在前), 组内 privilege 降序.
 * <b>目标自身可入链</b>: SUDO_PASS 账号给自己改密时 {@code sudo -S} 用旧密码认证仍然有效,
 * 没有任何自锁风险 (chpasswd 只写 shadow, 不改 sudoer 凭据).
 * <p>
 * 刻意<b>不</b>采用 {@code AccountType.canOperateOn} 的"非 ROOT 不能改自己"规则 —— 那是全项目
 * 无调用方的 dead code, 而 resetExpiry 的实际行为 (目标可自操作) 才是既定口径.
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class ChangePasswordTargetResolver extends AbstractAccountTargetResolver<ChangePasswordConfig> {

    public ChangePasswordTargetResolver(IHostService hostService, IHostAccountService accountService) {
        super(hostService, accountService);
    }

    /**
     * 本 op 的 {@code resolve} <b>语义不成立</b>, 显式抛错
     * (与 {@link ChangePasswordOperation#createTask(HostIdentity, ChangePasswordConfig)} 同一处置).
     * <p>
     * 旧签名的契约是"一个目标账号配一个 identity, 用目标自己的身份连上去"; 而改密的 identity 是
     * <b>执行账号</b> (executor) 的身份, 同主机多目标会共用同一个 executor ⇒ 一个 identity 对应
     * 多个目标账号. 返回 identity 列表只会诱导调用方以为"A 的 identity ⇒ 改 A 的密码",
     * 从而把密码设到错误的账号上.
     * <p>
     * Pipeline 实际走 {@link #resolveTargets} (targetId=accountId, 精确到账号); 本方法当前没有
     * 生产调用方, 抛错是为了"将来有人在别处调它"能当场暴露, 而不是静默拿到语义错误的结果.
     */
    @Override
    public List<HostIdentity> resolve(ChangePasswordConfig config) {
        throw new UnsupportedOperationException(
                "changePassword 必须经 resolveTargets 解析: 本 op 的 identity 是执行账号而非目标账号, "
                        + "同主机多目标共用同一 identity, 按 identity 列表无法唯一确定要改谁的密码");
    }

    @Override
    public List<ResolvedTarget> resolveTargets(ChangePasswordConfig config) {
        List<HostAccount> targets = resolveTargetAccounts(config);
        if (targets.isEmpty()) {
            config.setTargetInfoByAccountId(Map.of());
            config.setNoOperatorAccountIds(Set.of());
            log.warn("[changePassword] 没有解析到任何目标账号");
            return List.of();
        }

        List<ResolvedTarget> resolved = new ArrayList<>(targets.size());
        Map<String, TargetInfo> targetInfoMap = new LinkedHashMap<>(targets.size(), 1.0f);
        Set<String> noOperator = new HashSet<>();
        // 同主机账号池只查一次 (批量选主 + 降级链共用)
        Map<String, List<HostAccount>> accountsByHost = new HashMap<>();

        for (HostAccount target : targets) {
            List<HostAccount> allOnHost = accountsByHost.computeIfAbsent(
                    target.getHostId(), accountService::listByHostId);

            // 选主: 同主机全部 canSudo 账号 (含目标自身), SUCCESS 优先, 组内 privilege 降序
            List<FallbackExecutor> ranked = FallbackChains.build(allOnHost, null, true, 1);
            FallbackExecutor best = ranked.isEmpty() ? null : ranked.getFirst();

            var host = hostService.getByIp(target.getIp());
            int port = (host != null && host.getSshPort() != null) ? host.getSshPort() : DEFAULT_SSH_PORT;

            HostIdentity identity;
            if (best == null) {
                // 无特权账号 → 仍产出一个目标 (不可静默丢弃: 用户必须看到"这台机器上没人能改密"),
                // 标记快速失败, Task 直接返回 NO_PRIVILEGED_ACCOUNT, 不建连
                identity = new HostIdentity(target.getIp(), target.getUsername(), port);
                noOperator.add(target.getId());
            } else {
                identity = new HostIdentity(target.getIp(), best.username(), port);
            }

            // 降级链: 同主机 canSudo, 排除主 executor (主尝试已用过). 不排除目标自身 ——
            // 目标若也是 canSudo 账号, 它本来就是合法候选 (改密无自锁风险).
            List<FallbackExecutor> fallbackChain = List.of();
            if (best != null) {
                Set<String> exclude = new HashSet<>();
                exclude.add(best.username());
                fallbackChain = FallbackChains.build(
                        allOnHost, exclude, true, FallbackChains.DEFAULT_CAP);
            }

            resolved.add(new ResolvedTarget(identity, target.getId()));
            targetInfoMap.put(target.getId(), new TargetInfo(
                    target.getUsername(),
                    best != null ? best.accountType() : null,
                    best != null ? best.accountId() : null,
                    fallbackChain,
                    target.getPassword(),
                    target.getPasswordExpireTime(),
                    isNeverExpire(target)
            ));
        }

        config.setTargetInfoByAccountId(targetInfoMap);
        config.setNoOperatorAccountIds(noOperator);
        log.debug("[changePassword] 解析完成: targets={}, noOperator={}", resolved.size(), noOperator.size());
        return resolved;
    }

    /**
     * "已确认永不过期" 判据 —— 与 {@code IHostAccountService#isNeverExpire} 同一口径:
     * {@code expire_time == NULL && pending == false}.
     * <p>
     * 就地判而不是调 service, 是因为目标账号实体已经在手 (resolve 用 listByIds / listByHostId 拉的
     * 就是全字段), 再逐账号回查一次是纯浪费; 口径只有一行, 用本方法收口避免散落.
     */
    public static boolean isNeverExpire(HostAccount a) {
        return a.getPasswordExpireTime() == null
                && !Boolean.TRUE.equals(a.getPasswordExpirePending());
    }

    /**
     * 三态解析目标账号 (与 resetExpiry 的简化版同构).
     * <p>
     * 与基类不同之处: 这里只拿 accounts 列表, 不直接构建 identity —— 改密的 identity 由
     * executor 决定, 不是目标自身.
     */
    private List<HostAccount> resolveTargetAccounts(ChangePasswordConfig config) {
        // 1) accountIds 模式 (单台 / 批量向导 / E4 从失败任务发起, 走的都是这条)
        if (config.getAccountIds() != null && !config.getAccountIds().isEmpty()) {
            return accountService.listByIds(config.getAccountIds());
        }
        // 2) identities 模式 (内部单元测试) — 该模式无 accountId, 密码表无从索引, 不适用
        if (config.getIdentities() != null && !config.getIdentities().isEmpty()) {
            log.warn("[changePassword] identities 模式不支持: 改密的密码与身份必须按 accountId 索引");
            return List.of();
        }
        // 3) 全集模式 (本 op 无 /all 端点, 保留解析能力供 resolve 预检与单元测试使用)
        HostStatus filter = config.getHostStatusFilter();
        if (filter == null) {
            return accountService.listAllEnabled();
        }
        return accountService.listAllCheckable(filter);
    }

    @Override
    protected String opName() {
        return "changePassword";
    }

    @Override
    protected HostStatus defaultStatusFilter() {
        return null;
    }

    /**
     * 供 resolve 预检 (Controller 侧) 复用的"无特权账号"判定 —— 与选主算法同一份规则
     * (即 {@link FallbackChains#build} 在 {@code requireCanSudo=true} 下的过滤条件).
     * <p>
     * 判据逐条对齐 FallbackChains: username 非空 → accountType 非空 → canSudo → password 非空.
     * 两处若漂移, 就会出现"预检说有人能改密, 实际选不出 executor"这种最难解释的不一致.
     */
    public static boolean hasPrivilegedExecutor(List<HostAccount> allAccountsOnHost) {
        for (HostAccount a : allAccountsOnHost) {
            if (a == null || a.getUsername() == null) continue;
            AccountType type = a.getAccountType();
            if (type == null || !type.isCanSudo()) continue;
            if (a.getPassword() == null || a.getPassword().isBlank()) continue;
            return true;
        }
        return false;
    }
}

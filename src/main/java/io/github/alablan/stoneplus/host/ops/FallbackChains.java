package io.github.alablan.stoneplus.host.ops;

import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.HostAccount;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 凭据降级候选链构建器 — 三个账号 op (getExpireTime / collectHostInfo / resetExpiry) 共享.
 * <p>
 * 输入同主机账号列表 + 排除项, 输出有序候选链 ({@link FallbackExecutor}, 不含密码):
 * <ol>
 *   <li>过滤: 排除指定用户名 (目标自己 / 已尝试的主 executor); 排除 accountType == null;
 *       可选要求 canSudo; 排除 password 为空的账号 (没有凭据, 试了必失败)</li>
 *   <li>排序: {@code lastCheckResult == SUCCESS} 优先, 池内 privilege 降序 —
 *       即原 {@code HostCollectionTargetResolver.pickBestAccount} 与
 *       {@code ResetExpiryTargetResolver.pickBestExecutor} 的同源算法
 *       (两份复制粘贴合并为此处一份)</li>
 *   <li>截断: cap (默认 3 — 收益递减, 控 fail2ban 风险与最坏耗时)</li>
 * </ol>
 * <p>
 * 选主复用: 取 {@code build(..., cap=1)} 的首元素即为原"最优账号" —
 * 两个 Resolver 的选主逻辑由此统一.
 * <p>
 * 明文密码不进链 (record 只含 username / accountType / accountId); Task 执行时
 * 密码经 Pipeline 的 CredentialProvider 现取现用.
 *
 * @author Yanglf
 */
public final class FallbackChains {

    /** 默认链长上限 — 收益递减; 控 fail2ban 风险与最坏耗时 (SPEC §11) */
    public static final int DEFAULT_CAP = 3;

    private FallbackChains() {}

    /**
     * 降级候选 (无密码) — 可直接序列化进 config JSON.
     *
     * @param username   SSH 登录用户名
     * @param accountType 账号类型 (决定命令前缀: ROOT 直接执行 / SUDO_NOPASS sudo / SUDO_PASS sudo -S)
     * @param accountId  账号 ID (审计回填用, 可为 null)
     */
    public record FallbackExecutor(String username, io.github.alablan.stoneplus.host.entity.AccountType accountType,
                                   String accountId) {
    }

    /**
     * 构建有序降级候选链.
     *
     * @param allOnHost      同主机全部账号 (非 null; 可为空列表 → 返回空链)
     * @param excludeUsernames 排除的用户名集合 (目标自己 / 已尝试账号); null = 不排除
     * @param requireCanSudo true = 只保留 canSudo 账号 (getExpireTime / resetExpiry 的特权代查池);
     *                       false = 全部账号 (collectHostInfo 的采集命令免 sudo, NORMAL 也有效)
     * @param cap            链长上限 (≤0 视为不截断)
     * @return 有序候选链 (可能为空)
     */
    public static List<FallbackExecutor> build(List<HostAccount> allOnHost,
                                               Set<String> excludeUsernames,
                                               boolean requireCanSudo,
                                               int cap) {
        if (allOnHost == null || allOnHost.isEmpty()) {
            return List.of();
        }
        // 1. 过滤 (流式, 不修改入参)
        List<HostAccount> pool = new ArrayList<>();
        for (HostAccount a : allOnHost) {
            if (a == null || a.getUsername() == null) continue;
            if (excludeUsernames != null && excludeUsernames.contains(a.getUsername())) continue;
            if (a.getAccountType() == null) continue;
            if (requireCanSudo && !a.getAccountType().isCanSudo()) continue;
            if (a.getPassword() == null || a.getPassword().isBlank()) continue;  // 无凭据必失败
            pool.add(a);
        }
        if (pool.isEmpty()) {
            return List.of();
        }
        // 2. 排序: SUCCESS 优先 (两组各自 privilege 降序), SUCCESS 组在前
        List<HostAccount> healthy = new ArrayList<>();
        List<HostAccount> rest = new ArrayList<>();
        for (HostAccount a : pool) {
            (a.getLastCheckResult() == CheckResult.SUCCESS ? healthy : rest).add(a);
        }
        Comparator<HostAccount> byPrivilegeDesc =
                Comparator.comparingInt((HostAccount a) -> a.getAccountType().getPrivilege()).reversed();
        healthy.sort(byPrivilegeDesc);
        rest.sort(byPrivilegeDesc);
        List<HostAccount> ordered = new ArrayList<>(healthy.size() + rest.size());
        ordered.addAll(healthy);
        ordered.addAll(rest);
        // 3. 截断
        if (cap > 0 && ordered.size() > cap) {
            ordered = ordered.subList(0, cap);
        }
        List<FallbackExecutor> chain = new ArrayList<>(ordered.size());
        for (HostAccount a : ordered) {
            chain.add(new FallbackExecutor(a.getUsername(), a.getAccountType(), a.getId()));
        }
        return List.copyOf(chain);
    }
}

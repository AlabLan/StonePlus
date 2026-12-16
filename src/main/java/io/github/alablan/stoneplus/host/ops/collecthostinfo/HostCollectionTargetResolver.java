package io.github.alablan.stoneplus.host.ops.collecthostinfo;

import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.ops.FallbackChains;
import io.github.alablan.stoneplus.host.ops.FallbackChains.FallbackExecutor;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.TargetResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * collectHostInfo 目标解析 - 业务侧 {@link TargetResolver}.
 * <p>
 * 解析逻辑:
 * <ol>
 *   <li>解析待采集 host 列表: 显式 {@code hostIds} → 查 DB; 默认 → 委托
 *       {@code IHostService.listAllNeedingCollection(includeVerified)}</li>
 *   <li>排除 {@link HostStatus#DISABLED} (唯一保留的硬过滤)</li>
 *   <li>每台 host 选一个账号: {@code overrideActive=true} 时按 config.accountId, 否则按 privilege 降序</li>
 * </ol>
 * <p>
 * 设计考量: 主机目标集合由 service 层做一次 SQL 过滤后返回, 避免 Resolver 直接拼 host 表 SQL 分散业务规则.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HostCollectionTargetResolver implements TargetResolver<CollectHostInfoConfig> {

    private final IHostService hostService;
    private final IHostAccountService accountService;

    @Override
    public List<HostIdentity> resolve(CollectHostInfoConfig config) {
        // 1. 解析待采集 host 列表 (单一入口)
        List<Host> hosts = resolveTargetHosts(config);
        if (hosts.isEmpty()) {
            return List.of();
        }

        // 2. 排除 DISABLED (唯一保留的过滤)
        hosts = hosts.stream()
                .filter(h -> h.getStatus() != HostStatus.DISABLED)
                .toList();

        // 3. 每台选一个账号, 生成 HostIdentity + 凭据降级链 (listByHostId 每主机只查一次,
        //    选主与填链共用同一份账号列表)
        boolean overrideActive = config.getAccountId() != null
                && config.getHostIds() != null
                && config.getHostIds().size() == 1;
        List<HostIdentity> identities = new ArrayList<>(hosts.size());
        Map<String, List<FallbackExecutor>> chains = new LinkedHashMap<>(hosts.size(), 1.0f);
        for (Host host : hosts) {
            List<HostAccount> accounts = accountService.listByHostId(host.getId());
            pickIdentity(host, accounts, config, overrideActive).ifPresent(identity -> {
                identities.add(identity);
                // 降级池 = 同主机其他全部账号 (采集命令免 sudo, NORMAL 也有效), cap 3
                List<FallbackExecutor> chain = FallbackChains.build(
                        accounts, Set.of(identity.user()), false, FallbackChains.DEFAULT_CAP);
                if (!chain.isEmpty()) {
                    chains.put(identity.toString(), chain);
                }
            });
        }
        config.setFallbacksByIdentityKey(chains.isEmpty() ? null : chains);
        return identities;
    }

    /**
     * 解析 config 给出待采集的 host 列表 (不含账号选择).
     * <p>
     * 单一入口: 显式指定走 {@link IHostService#getById(String)}, 默认"需要采集"走
     * {@link IHostService#listAllNeedingCollection(boolean)} —
     * "什么 host 该被采集"由 HostService 集中判定.
     */
    private List<Host> resolveTargetHosts(CollectHostInfoConfig config) {
        if (config.getHostIds() != null && !config.getHostIds().isEmpty()) {
            List<Host> out = new ArrayList<>(config.getHostIds().size());
            for (String hid : config.getHostIds()) {
                try {
                    out.add(hostService.getById(hid));
                } catch (Exception e) {
                    log.warn("[collectHostInfo] 主机不存在或已删除: {}", hid);
                }
            }
            return out;
        }
        return hostService.listAllNeedingCollection(config.isIncludeVerified());
    }

    /** 为单台 host 选账号并生成 HostIdentity; 无可用账号返回 empty (accounts 由调用方查出, 防重复查询) */
    private Optional<HostIdentity> pickIdentity(Host host, List<HostAccount> accounts,
                                                CollectHostInfoConfig config, boolean overrideActive) {
        if (accounts == null || accounts.isEmpty()) {
            log.warn("[collectHostInfo] host={} 无任何纳管账号, 跳过", host.getIp());
            return Optional.empty();
        }
        HostAccount picked;
        if (overrideActive) {
            picked = accounts.stream()
                    .filter(a -> config.getAccountId().equals(a.getId()))
                    .findFirst()
                    .orElse(null);
            if (picked == null) {
                log.warn("[collectHostInfo] host={} 指定账号 {} 不存在, 跳过",
                        host.getIp(), config.getAccountId());
                return Optional.empty();
            }
        } else {
            // 自动选账号: SUCCESS 优先 + privilege 降序 (原 pickBestAccount 同源算法,
            // 2026-09-11 合并进 FallbackChains — cap=1 取首元素即最优账号)
            List<FallbackExecutor> ranked = FallbackChains.build(accounts, null, false, 1);
            if (ranked.isEmpty()) {
                log.warn("[collectHostInfo] host={} 全部账号无凭据, 跳过", host.getIp());
                return Optional.empty();
            }
            HostAccount best = accounts.stream()
                    .filter(a -> a.getUsername().equals(ranked.getFirst().username()))
                    .findFirst()
                    .orElse(null);
            if (best == null) {
                return Optional.empty();
            }
            picked = best;
        }
        int port = host.getSshPort() == null ? 22 : host.getSshPort();
        return Optional.of(new HostIdentity(host.getIp(), picked.getUsername(), port));
    }
}
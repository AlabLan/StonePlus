package io.github.alablan.stoneplus.host.ops.getexpiretime;

import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.ops.AbstractAccountTargetResolver;
import io.github.alablan.stoneplus.host.ops.FallbackChains;
import io.github.alablan.stoneplus.host.ops.FallbackChains.FallbackExecutor;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * getExpireTime 目标解析 - 继承 {@link AbstractAccountTargetResolver} 公共三态逻辑.
 * <p>
 * 凭据降级填链 (2026-09-11): resolve 完成后, 对每个目标补充"同主机其他 canSudo 账号"
 * 有序候选链 (写 {@code config.fallbacksByIdentityKey}) — 目标账号自身密码坏时由特权账号
 * 代查 {@code chage -l <target>} (非 root 只能查自己, 见 SPEC §1.1, 降级池只能含特权账号).
 * identities 模式 (内部单测) 不填 → 链空 → 单尝试.
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class AccountExpireTimeTargetResolver extends AbstractAccountTargetResolver<GetExpireTimeConfig> {

    public AccountExpireTimeTargetResolver(IHostService hostService, IHostAccountService accountService) {
        super(hostService, accountService);
    }

    @Override
    public List<HostIdentity> resolve(GetExpireTimeConfig config) {
        List<HostIdentity> identities = super.resolve(config);
        fillFallbackChains(config, identities);
        return identities;
    }

    /**
     * 按目标 ip 分组填降级链 (每主机一次 {@code listByIp}, 防 N+1).
     * <p>
     * 目标账号集合重新推导 (与基类三态一致): accountIds 模式 listByIds / 全集模式
     * listAllEnabled / listAllCheckable. identities 模式跳过 (内部单测, 链空 = 单尝试).
     */
    private void fillFallbackChains(GetExpireTimeConfig config, List<HostIdentity> identities) {
        // identities 模式 (三态之一): 无 DB 实体, 不填链
        if (config.getIdentities() != null && !config.getIdentities().isEmpty()) {
            return;
        }
        List<HostAccount> targets;
        if (config.getAccountIds() != null && !config.getAccountIds().isEmpty()) {
            targets = accountService.listByIds(config.getAccountIds());
        } else if (config.getHostStatusFilter() != null) {
            targets = accountService.listAllCheckable(config.getHostStatusFilter());
        } else {
            targets = accountService.listAllEnabled();
        }
        if (targets.isEmpty()) {
            return;
        }
        // (ip, user) → port, 来自已解析 identities (防 key 不一致)
        Map<String, Integer> portByKey = new LinkedHashMap<>(identities.size(), 1.0f);
        for (HostIdentity id : identities) {
            portByKey.putIfAbsent(id.ip() + "\u0000" + id.user(), id.port());
        }
        // 按 ip 分组目标, 每主机一次 listByIp
        Map<String, List<HostAccount>> targetsByIp = new LinkedHashMap<>();
        for (HostAccount t : targets) {
            targetsByIp.computeIfAbsent(t.getIp(), k -> new java.util.ArrayList<>()).add(t);
        }
        Map<String, List<FallbackExecutor>> chains = new LinkedHashMap<>(targets.size(), 1.0f);
        for (Map.Entry<String, List<HostAccount>> entry : targetsByIp.entrySet()) {
            String ip = entry.getKey();
            List<HostAccount> allOnHost = accountService.listByIp(ip);
            for (HostAccount target : entry.getValue()) {
                Integer port = portByKey.get(ip + "\u0000" + target.getUsername());
                if (port == null) {
                    continue;  // 不在解析结果里的账号 (理论不发生), 防御性跳过
                }
                List<FallbackExecutor> chain = FallbackChains.build(
                        allOnHost, Set.of(target.getUsername()), true, FallbackChains.DEFAULT_CAP);
                if (!chain.isEmpty()) {
                    chains.put(new HostIdentity(ip, target.getUsername(), port).toString(), chain);
                }
            }
        }
        config.setFallbacksByIdentityKey(chains.isEmpty() ? null : chains);
        log.debug("[getExpireTime] 降级链填充完成: {} 个目标带链 (池=同主机 canSudo, cap={})",
                chains.size(), FallbackChains.DEFAULT_CAP);
    }

    @Override
    protected String opName() {
        return "getExpireTime";
    }

    @Override
    protected HostStatus defaultStatusFilter() {
        // 当前三态逻辑已统一, 此方法仅作占位, Resolver 不再调用.
        return null;
    }
}

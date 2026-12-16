package io.github.alablan.stoneplus.host.ops;

import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.service.HostDefaults;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.TargetResolver;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 账号维度三态解析公共逻辑基类.
 * <p>
 * 子类只需提供默认 hostStatusFilter 值 (通过 {@link #defaultStatusFilter()}).
 * 三态解析:
 * <ol>
 *   <li>{@code config.accountIds} 非空 → listByIds 展开 + 填 accountIdByIdentityKey</li>
 *   <li>{@code config.identities} (父类) 非空 → 直接返回 (内部单元测试)</li>
 *   <li>都不传 → 默认全集, 按 hostStatusFilter 过滤</li>
 * </ol>
 *
 * @param <C> AccountSshConfig 子类
 * @author Yanglf
 */
@Slf4j
public abstract class AbstractAccountTargetResolver<C extends AccountSshConfig>
        implements TargetResolver<C> {

    /**
     * 主机未配 {@code ssh_port} 时的兜底端口 —— 指向 {@link HostDefaults#DEFAULT_SSH_PORT} 这个
     * 项目唯一的真相源, 而不是在这里再写一个 {@code 22}.
     * <p>
     * {@code protected} 而非 private: 子类 Resolver 需要同一份默认值, 否则每个子类都得自己再写
     * 一遍 {@code 22} (改密与重置过期两个 Resolver 此前就是这么干的, 还构成了字段遮蔽).
     */
    protected static final int DEFAULT_SSH_PORT = HostDefaults.DEFAULT_SSH_PORT;

    protected final IHostService hostService;
    protected final IHostAccountService accountService;

    protected AbstractAccountTargetResolver(IHostService hostService, IHostAccountService accountService) {
        this.hostService = hostService;
        this.accountService = accountService;
    }

    @Override
    public List<HostIdentity> resolve(C config) {
        // 1) accountIds 模式: listByIds 展开 + 顺手填 accountIdByIdentityKey
        if (config.getAccountIds() != null && !config.getAccountIds().isEmpty()) {
            List<HostAccount> accounts = accountService.listByIds(config.getAccountIds());
            Map<String, String> idByKey = new LinkedHashMap<>(accounts.size(), 1.0f);
            List<HostIdentity> result = new ArrayList<>(accounts.size());
            for (HostAccount a : accounts) {
                var host = hostService.getByIp(a.getIp());
                int port = host.getSshPort() == null ? DEFAULT_SSH_PORT : host.getSshPort();
                HostIdentity id = new HostIdentity(a.getIp(), a.getUsername(), port);
                result.add(id);
                idByKey.put(id.toString(), a.getId());
            }
            config.setAccountIdByIdentityKey(idByKey);
            log.debug("[{}] accountIds 模式: 展开 {} 条", opName(), result.size());
            return result;
        }
        // 2) identities 模式: 内部单元测试直接传 HostIdentity 列表
        if (config.getIdentities() != null && !config.getIdentities().isEmpty()) {
            return config.getIdentities();
        }
        // 3) 默认: 全集, 按 hostStatusFilter 过滤
        HostStatus filter = config.getHostStatusFilter();
        List<HostAccount> accounts = expandAllEnabled(filter);
        return accounts.stream()
                .map(a -> {
                    var host = hostService.getByIp(a.getIp());
                    int port = host.getSshPort() == null ? DEFAULT_SSH_PORT : host.getSshPort();
                    return new HostIdentity(a.getIp(), a.getUsername(), port);
                })
                .toList();
    }

    /**
     * 全集模式: 无 filter → listAllEnabled; 有 filter → listAllCheckable(filter).
     */
    private List<HostAccount> expandAllEnabled(HostStatus filter) {
        if (filter == null) {
            return accountService.listAllEnabled();
        }
        return accountService.listAllCheckable(filter);
    }

    /** 子类提供 op 名称 (日志用) */
    protected abstract String opName();

    /** 子类提供默认过滤条件 (预留, 当前三态逻辑已统一) */
    protected abstract HostStatus defaultStatusFilter();
}

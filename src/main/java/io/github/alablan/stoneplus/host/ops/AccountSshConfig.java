package io.github.alablan.stoneplus.host.ops;

import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;
import java.util.Map;

/**
 * 账号维度 SSH op 的公共配置基类.
 * <p>
 * checkSsh / getExpireTime / 未来的 resetExpire 等共用.
 * 三态解析契约:
 * <ol>
 *   <li>{@link #accountIds} 非空 → 按 id 列表展开</li>
 *   <li>{@code identities} (父类) 非空 → 直接返回 (内部单元测试)</li>
 *   <li>都不传 → 默认全集, 可选 {@link #hostStatusFilter} 过滤</li>
 * </ol>
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
public abstract class AccountSshConfig extends SshOperationConfig {

    /**
     * 业务标识映射: key = identity.toString() (user@ip:port), value = accountId.
     * <p>
     * createTask 时 HashMap O(1) 查, 避免每个 target 多查一次 DB.
     * 可为 null (内部单元测试场景), createTask 会安全 fall back 到 null targetId.
     */
    private Map<String, String> accountIdByIdentityKey;

    /**
     * 显式账号 ID 列表 (优先于 identities). null/empty = 不走此模式.
     * <p>
     * Resolver 收到后调 {@code accountService.listByIds(accountIds)} 展开.
     */
    private List<String> accountIds;

    /**
     * 全集模式下的 host.status 单值过滤. null = op 内置默认值
     * (默认 UNVERIFIED+VERIFIED+FAILED, 排除 DISABLED).
     */
    private HostStatus hostStatusFilter;
}

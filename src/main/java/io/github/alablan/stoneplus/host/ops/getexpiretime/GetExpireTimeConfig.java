package io.github.alablan.stoneplus.host.ops.getexpiretime;

import io.github.alablan.stoneplus.host.ops.AccountSshConfig;
import io.github.alablan.stoneplus.host.ops.FallbackChains.FallbackExecutor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.util.List;
import java.util.Map;

/**
 * getExpireTime Operation 配置.
 * <p>
 * 继承 {@link AccountSshConfig} 公共基类, 三态解析契约见基类 javadoc.
 * <p>
 * 凭据降级: {@link #fallbacksByIdentityKey} 由 Resolver 在 resolve 阶段填充
 * (key = 目标 identity.toString(), value = 同主机 canSudo 有序候选链, 不含密码),
 * {@code createTask} 取出构建 {@code CredentialFallbackTask} 备用链 —
 * 目标账号自身登录失败时由特权账号代查 {@code chage -l}.
 *
 * @author Yanglf
 */
@Data
@NoArgsConstructor
@EqualsAndHashCode(callSuper = true)
public class GetExpireTimeConfig extends AccountSshConfig {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 凭据降级候选链: key = 目标 identity.toString() (user@ip:port),
     * value = 同主机其他 canSudo 账号有序列表 (SUCCESS 优先 + privilege 降序, cap 3, 无密码).
     * <p>
     * Resolver 填充 (identities 模式不填 = 单尝试); null/缺失 = 该目标无降级.
     */
    private Map<String, List<FallbackExecutor>> fallbacksByIdentityKey;
}

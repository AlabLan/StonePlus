package io.github.alablan.stoneplus.host.ops.resetexpiry;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.ops.AccountSshConfig;
import io.github.alablan.stoneplus.host.ops.FallbackChains.FallbackExecutor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * resetExpiry Operation 配置.
 * <p>
 * 继承 {@link AccountSshConfig} 公共基类, 额外持有身份分层解析结果:
 * <ul>
 *   <li>{@link #targetInfoByOperatorKey} — 每个 executor identity 对应的目标信息</li>
 *   <li>{@link #noOperatorIdentityKeys} — 无特权账号的 identity key 集合 (快速失败用)</li>
 * </ul>
 * <p>
 * 命名约定 (target / executor / operator 三角色):
 * <ul>
 *   <li><b>target</b> — 被延期的账号 (business target)</li>
 *   <li><b>executor</b> — SSH 上去执行命令的账号 (SSH executor), 可能是 target 自己或同 host 特权账号</li>
 *   <li><b>operator</b> — 操作人 (将来 RBAC 落地后是登录用户;DEMO 阶段恒为 {@code system});仅用于 {@code task.operator} 列, 不在本表混用</li>
 * </ul>
 * <p>
 * 由 {@link ResetExpiryTargetResolver} 在 resolve 阶段填充, Task 执行时读取.
 *
 * @author Yanglf
 */
@Data
@NoArgsConstructor
@EqualsAndHashCode(callSuper = true)
public class ResetExpiryConfig extends AccountSshConfig {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 操作目标映射: key = executorIdentity.toString() (user@ip:port), value = target 信息.
     * <p>
     * TargetResolver 填充, Task 执行时读取.
     * 对于 ROOT/SUDO 账号自身延期: key = 自身 identity, targetUsername = 自身 username.
     * 对于 NORMAL 账号由特权账号代操作: key = executor identity, targetUsername = NORMAL 的 username.
     */
    private Map<String, TargetInfo> targetInfoByOperatorKey;

    /**
     * 无 executor 的 identity key 集合.
     * <p>
     * 当目标主机无任何特权账号 (ROOT/SUDO_NOPASS/SUDO_PASS) 时, 该 identity 被标记为快速失败.
     * Task 层检查此集合, 命中则直接返回 FAILED (NO_PRIVILEGED_ACCOUNT), 不建立 SSH 连接.
     */
    private Set<String> noOperatorIdentityKeys;

    /**
     * 目标信息 record — 描述"谁被操作, 由谁操作".
     *
     * @param targetAccountId   目标账号 ID (业务主键, 用于 item 表 target_id)
     * @param targetUsername    目标账号用户名 (chage -d 的参数)
     * @param targetHostId      目标账号所属主机 ID
     * @param executorType      执行账号类型 (决定命令前缀: ROOT/SUDO_NOPASS/SUDO_PASS); null 表示无 executor
     * @param executorAccountId 执行账号 ID (用于日志和 result_data)
     * @param fallbackExecutors 凭据降级候选链 (2026-09-11, 同主机其他 canSudo 账号, 排除目标自己
     *                          与主 executor, SUCCESS 优先 + privilege 降序, cap 3, 无密码);
     *                          null/empty = 无降级
     */
    public record TargetInfo(
            String targetAccountId,
            String targetUsername,
            String targetHostId,
            AccountType executorType,
            String executorAccountId,
            List<FallbackExecutor> fallbackExecutors
    ) {
        /** 兼容旧 5 参构造 (无降级链) */
        public TargetInfo(String targetAccountId, String targetUsername, String targetHostId,
                          AccountType executorType, String executorAccountId) {
            this(targetAccountId, targetUsername, targetHostId, executorType, executorAccountId, null);
        }
    }
}
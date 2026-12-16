package io.github.alablan.stoneplus.host.ops.collecthostinfo;

import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.ops.FallbackChains.FallbackExecutor;
import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.util.List;
import java.util.Map;

/**
 * 主机资产信息采集 Operation 配置.
 * <p>
 * 调用模式 ({@link HostCollectionTargetResolver} 统一处理):
 * <ul>
 *     <li>{@code hostIds=[X], accountId=null}                       → 单台, 自动选账号</li>
 *     <li>{@code hostIds=[X], accountId="Y"}                       → 单台, 指定账号</li>
 *     <li>{@code hostIds=[X,Y,Z], accountId=null}                  → 批量指定, 自动选账号</li>
 *     <li>{@code hostIds=null/[], hostStatusFilter=null}           → 全量待采集 (默认 UNVERIFIED+FAILED, 排除 DISABLED)</li>
 *     <li>{@code hostIds=null/[], hostStatusFilter=VERIFIED}       → 全量采集, 扩展含已 VERIFIED 主机</li>
 *     <li>{@code hostIds=null/[], hostStatusFilter=其他值}          → 与 null 等价 (走默认 UNVERIFIED+FAILED)</li>
 * </ul>
 * <p>
 * {@code accountId} 仅在 {@code hostIds.size() == 1} 时生效; 批量模式下被忽略 (自动按
 * {@link io.github.alablan.stoneplus.host.entity.AccountType#getPrivilege()} 降序选).
 * <p>
 * <b>字段优先级</b> (Resolver 决策): 显式 {@code hostStatusFilter == VERIFIED} 时启用"含 VERIFIED"
 * 全集; 其他取值与 null 等价. {@code includeVerified} 仅保留以兼容历史 controller URL, 业务新代码
 * 请使用 {@code hostStatusFilter}.
 *
 * @author Yanglf
 */
@Data
@NoArgsConstructor
@EqualsAndHashCode(callSuper = true)
public class CollectHostInfoConfig extends SshOperationConfig {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 显式指定的主机 ID 列表; null 或空 = 由 Operation 查询"需要采集"的主机 */
    private List<String> hostIds;

    /** 单台覆盖时指定的账号 ID; 仅 hostIds.size() == 1 时生效 */
    private String accountId;

    /**
     * @deprecated 仅用于历史 controller URL 兼容, 业务新代码请使用 {@link #hostStatusFilter}.
     * 是否包含已 VERIFIED 的主机 (默认 false); 仅在 hostIds 为空的全量模式下生效.
     * <p>
     * 等价于 {@code hostStatusFilter == VERIFIED}.
     */
    @Deprecated
    private boolean includeVerified;

    /**
     * 全量模式下的 host.status 单值过滤. null = 由 Resolver 走默认 (UNVERIFIED+FAILED);
     * <p>
     * 当前仅识别 {@link HostStatus#VERIFIED} (开启"含 VERIFIED"全集); 其他取值与 null 等价.
     * <p>
     * 仅在 {@code hostIds == null/empty} 时生效; 显式 hostIds 模式下忽略.
     */
    private HostStatus hostStatusFilter;

    /**
     * 凭据降级候选链 (2026-09-11): key = 主选 identity.toString() (user@ip:port),
     * value = 同主机其他全部账号有序列表 (含 NORMAL — 采集命令免 sudo, SUCCESS 优先 +
     * privilege 降序, cap 3, 无密码). Resolver 填充, createTask 取出构建备用链 —
     * 主选账号登录失败时换同主机其他账号重试采集.
     */
    private Map<String, List<FallbackExecutor>> fallbacksByIdentityKey;
}
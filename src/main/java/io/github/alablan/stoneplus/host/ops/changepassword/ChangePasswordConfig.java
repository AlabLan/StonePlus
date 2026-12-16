package io.github.alablan.stoneplus.host.ops.changepassword;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.ops.AccountSshConfig;
import io.github.alablan.stoneplus.host.ops.FallbackChains.FallbackExecutor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * changePassword Operation 配置 (SPEC_CHANGE_PASSWORD §1.3 / §2).
 *
 * <h2>为什么一切都按 accountId 索引（P0-1）</h2>
 * 批量改密时同主机多目标会选中<b>同一个</b> executor (FallbackChains cap=1 取首元素), 于是
 * {@code identityKey = user@ip:port} 必然碰撞 —— 按 identity 索引会漏改其中一些账号, 更糟的是
 * 把 A 的新密码设到 B 身上还报"成功". resetExpiry 用 identityKey 不炸是因为它<b>幂等</b>
 * (延期同一台机器的日期, 重复无害); 改密不满足这个前提.
 * <p>
 * 因此: TargetResolver 产出 {@code ResolvedTarget(identity, targetId=accountId)}
 * (Pipeline 明确不去重, 正是该 SPI 的设计场景), 密码表 / 身份表 / 快速失败集合全部按 accountId.
 *
 * <h2>明文生命周期（SPEC §1.4）</h2>
 * 提交时前端明文 → 服务端 {@code encrypt} → 本 config 里只有 <b>AES 密文</b>
 * ({@link #newPasswordCipherByAccountId}); 明文只在 {@code createTask} 解密后于内存中传给 Task,
 * 不回写 config、不进 resultData、不进任何日志.
 * <p>
 * {@link #toString} 显式排除两个密码/身份映射 —— config 会被 Jackson 序列化进
 * {@code task.config_json}, 也可能被日志打印; 密文虽非明文, 但没有理由让它出现在日志里.
 *
 * @author Yanglf
 */
@Data
@NoArgsConstructor
@EqualsAndHashCode(callSuper = true)
@ToString(exclude = {"newPasswordCipherByAccountId", "targetInfoByAccountId"})
public class ChangePasswordConfig extends AccountSshConfig {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 每个目标账号要设置的新密码 (AES 密文).
     * <p>
     * key = accountId, value = {@code CryptoUtils} AES 密文 (与 {@code host_account.password} 同 key).
     * 提交侧填写; Task 执行时解密为明文喂 chpasswd stdin; 日志表落库时原样作为
     * {@code new_password_cipher} (失败行也写 —— 假失败时这是唯一能找回新密码的地方).
     */
    private Map<String, String> newPasswordCipherByAccountId;

    /**
     * 每个目标账号的执行身份 + 改密前快照. key = accountId.
     * <p>
     * 由 {@link ChangePasswordTargetResolver} 在 resolve 阶段填 (此时还没动任何密码, 因此
     * 老密文 / 老过期时间是准确的"改密前"值).
     */
    private Map<String, TargetInfo> targetInfoByAccountId;

    /**
     * 无可用特权账号的 accountId 集合 (快速失败).
     * <p>
     * 命中者其 Task 直接返回 FAILED (NO_PRIVILEGED_ACCOUNT), <b>不建 SSH 连接</b> ——
     * 与 resetExpiry 同款: 主机上没有能 sudo 的账号时, 连上去也只是白烧 10s 建连超时.
     */
    private Set<String> noOperatorAccountIds;

    /**
     * 单目标执行上下文.
     * <p>
     * <b>目标身份不在这里</b>: 它是 {@code ResolvedTarget.targetId} (accountId), 由 Pipeline
     * 逐目标传入. 同一份数据存两遍就会出现"哪个字段说了算"的问题 —— 此前本 record 里确实
     * 躺着两个恒不被读取的字段 (与 targetId 重复的 accountId、全流程零引用的 hostId), 已删.
     *
     * @param targetUsername    目标账号用户名 (chpasswd stdin 的 {@code user:} 部分)
     * @param executorType      执行账号类型 (决定命令前缀: ROOT / SUDO_NOPASS / SUDO_PASS); null = 无 executor
     * @param executorAccountId 执行账号 ID (审计 / resultData)
     * @param fallbackExecutors 凭据降级候选链 (同主机其他 canSudo 账号, 排除主 executor;
     *                          SUCCESS 优先 + privilege 降序, cap 3, 不含密码); null/empty = 无降级
     * @param oldPasswordCipher 改密前平台持有的密码 AES 密文快照 (写日志用; null = 当时无密文)
     * @param beforeExpireTime  改密前过期时间 (UTC; null 见 beforeNeverExpire)
     * @param beforeNeverExpire 改密前是否已确认永不过期
     */
    public record TargetInfo(
            String targetUsername,
            AccountType executorType,
            String executorAccountId,
            List<FallbackExecutor> fallbackExecutors,
            String oldPasswordCipher,
            Instant beforeExpireTime,
            boolean beforeNeverExpire
    ) {
    }

    // ============== 便捷取值 ==============

    /**
     * 取某账号"本次要设置的新密码"密文 (null = 该账号不在此 config / 密文缺失).
     * <p>
     * 收口在 config 自身的数据上, 而不是各写一份: ResultHandler (写回 host_account) 与
     * LogWriter (写日志表) 都要取它, 此前两处各有一个逐字相同的 private static helper.
     */
    public String newPasswordCipherOf(String accountId) {
        if (accountId == null || newPasswordCipherByAccountId == null) return null;
        return newPasswordCipherByAccountId.get(accountId);
    }
}

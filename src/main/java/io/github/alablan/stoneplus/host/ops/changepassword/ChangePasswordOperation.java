package io.github.alablan.stoneplus.host.ops.changepassword;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.ops.FallbackChains.FallbackExecutor;
import io.github.alablan.stoneplus.host.ops.changepassword.ChangePasswordConfig.TargetInfo;
import io.github.alablan.stoneplus.host.ops.getexpiretime.ChageOutputParser;
import io.github.alablan.stoneplus.host.ops.getexpiretime.HostTimezoneProbe;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryCommands;
import io.github.alablan.stoneplus.host.service.HostCredentialService;
import io.github.alablan.stoneplus.ssh.core.AbstractSshTask;
import io.github.alablan.stoneplus.ssh.core.CredentialFallbackTask;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.OperationSummary;
import io.github.alablan.stoneplus.ssh.core.ResolvedTarget;
import io.github.alablan.stoneplus.ssh.core.ResultHandler;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.SshOperation;
import io.github.alablan.stoneplus.ssh.core.SshTask;
import io.github.alablan.stoneplus.ssh.core.TargetResolver;
import io.github.alablan.stoneplus.ssh.core.TaskItemWriter;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import io.github.alablan.stoneplus.support.RemoteFailureKeywords;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * changePassword SSH Operation — 修改一批账号的<b>主机侧</b>密码 (SPEC_CHANGE_PASSWORD).
 *
 * <h2>与 resetExpiry 的本质差异</h2>
 * resetExpiry 不动密码 (只改 {@code /etc/shadow} 的 last_change), 重复执行无害;
 * 改密会让 {@code host_account} 里的存量密文<b>立即作废</b> —— <b>凭据漂移是第一风险</b>,
 * 整个设计围绕它展开:
 * <ul>
 *   <li>命令串固定三个字面量, 密码只走 stdin ⇒ commandLog 结构上不可能出现密码</li>
 *   <li>成功判定不用"exit 0 就信", 而是<b>同连接证据链</b> (L0 exit → L1 shadow 指纹 → L2 chage 佐证)</li>
 *   <li>密码按 accountId 索引 (P0-1), 不按 identity —— 同主机多目标会选到同一个 executor</li>
 *   <li>失败行也写新密码密文 (假失败时那是唯一能找回新密码的地方)</li>
 * </ul>
 *
 * <h2>为什么不做"重连认证"来验证 (D2 v2 重定)</h2>
 * 重连是唯一与 Pipeline 模型冲突的做法: 改密后新密码尚未落库, 而 Pipeline 建连密码的唯一来源是
 * {@code credentialProvider.provide()} ⇒ 要重连就得给 Pipeline 开"用 config 里的密码登录"的口子,
 * 破坏 SPI 语义. 而且重连对 <b>nologin / 禁密码认证 / PermitRootLogin no</b> 的主机天然失败
 * (那与改密成功与否无关), 还会给 fail2ban 送人头. L1 证据链在<b>已持有的特权连接内</b>完成,
 * 零框架外连接、零认证尝试, 对上述主机同样有效.
 *
 * <h2>证据阶梯 (SPEC §1.2)</h2>
 * <pre>
 * exit 0 ∧ 指纹变化            → SUCCESS (强证据, hashChanged=true)
 * exit 0 ∧ 指纹不可得          → SUCCESS (弱证据, hashFingerprint=unavailable)
 * exit 0 ∧ 指纹未变化          → STATE_UNKNOWN (矛盾态, 极罕见: 窗口内并发写 shadow)
 * exit ≠ 0                     → FAILED (sudo 认证错 → AUTH_FAIL / BAD PASSWORD → 主机策略 / 其余 COMMAND_FAILED)
 * </pre>
 * 指纹命令在远端管道内完成脱敏 ({@code cut -d: -f2 | sha256sum | cut -c1-16}), 只有 16 位摘要过网 ——
 * 裸 {@code getent shadow} 的输出是可离线爆破的密码等价物, 绝不允许落 commandLog.
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class ChangePasswordOperation implements SshOperation<ChangePasswordConfig, OperationSummary> {

    private final ChangePasswordTargetResolver targetResolver;
    private final ChangePasswordResultHandler resultHandler;
    private final ChangePasswordLogWriter logWriter;
    private final HostCredentialService credentialService;

    public ChangePasswordOperation(ChangePasswordTargetResolver targetResolver,
                                   ChangePasswordResultHandler resultHandler,
                                   ChangePasswordLogWriter logWriter,
                                   HostCredentialService credentialService) {
        this.targetResolver = targetResolver;
        this.resultHandler = resultHandler;
        this.logWriter = logWriter;
        this.credentialService = credentialService;
    }

    @Override
    public String name() {
        return "changePassword";
    }

    @Override
    public String description() {
        return "修改 SSH 账号的主机侧密码 (chpasswd + shadow 指纹校验)";
    }

    /** 改密是变更类操作: 不可达主机整组快速失败, 不在建连超时上空等 (与 resetExpiry 一致). */
    @Override
    public boolean tcpPrecheck() {
        return true;
    }

    /**
     * 单目标现实最坏耗时 (凭据降级后): 主尝试 ≈ 连接 10s + 认证 10s + 指纹前后 2 条 + chpasswd 1 条
     * + chage 回查 1 条 (各 15s 上限, 实际本地操作毫秒级) ≈ 50s; 4 次尝试最坏 ≈200s,
     * 取 180s 作安全网预算 (非运行时强制, 与 resetExpiry 同口径).
     */
    @Override
    public long perItemBudgetMillis() {
        return 180_000;
    }

    /**
     * 改密任务<b>禁止重试</b> (SPEC D11).
     * <p>
     * {@code TaskServiceImpl.retry} 原样复制 {@code config_json}, 而改密的 config 里带着当次要设置的
     * 新密码 —— 重试等于<b>把旧密码再设一遍</b>: 用户以为在"重试失败的那次", 实际把后来手工改成的
     * 密码又回滚了. 由 task 层经 {@code SshOperationRegistry} 反查本方法拦截, 业务侧不需要硬编码 op 名.
     */
    @Override
    public boolean retryable() {
        return false;
    }

    @Override
    public Class<ChangePasswordConfig> configType() {
        return ChangePasswordConfig.class;
    }

    @Override
    public Class<OperationSummary> summaryType() {
        return OperationSummary.class;
    }

    @Override
    public TargetResolver<ChangePasswordConfig> targetResolver() {
        return targetResolver;
    }

    @Override
    public ResultHandler<ChangePasswordConfig> resultHandler() {
        return resultHandler;
    }

    @SuppressWarnings("unchecked")
    @Override
    public TaskItemWriter<ChangePasswordConfig> itemWriter() {
        // 本 op 的 per-op item 表就是 change_password_log (单表多源, task_id 可空)
        return (TaskItemWriter<ChangePasswordConfig>) (TaskItemWriter<?>) logWriter;
    }

    /**
     * 旧签名 (无 accountId) 在本 op <b>不成立</b>, 显式抛错.
     * <p>
     * 改密的一切都按 accountId 索引 —— 密码表 / 执行身份 / 老密文快照全在
     * {@code config.*ByAccountId} 上, 而 identity 在同主机多目标时必然碰撞 (批量改密时同主机
     * 多个账号会选中同一个 executor). 靠 identity 反查只能"猜一个账号", 猜错的后果是
     * <b>把 A 的密码设到 B 身上还报成功</b>.
     * <p>
     * 与其做一个语义必然有歧义的兼容分支, 不如让这条路径直接炸出来 —— Pipeline 走的是
     * {@link #createTask(ResolvedTarget, ChangePasswordConfig)} (targetId 精确),
     * 调用方要构造任务就传 {@code new ResolvedTarget(identity, accountId)}.
     */
    @Override
    public SshTask createTask(HostIdentity identity, ChangePasswordConfig config) {
        throw new UnsupportedOperationException(
                "changePassword 必须经 ResolvedTarget(identity, accountId) 构造任务: "
                        + "密码与执行身份按 accountId 索引, 同主机多目标时 identity 会碰撞, "
                        + "identity-only 路径无法唯一确定要改谁的密码 (identity=" + identity + ")");
    }

    /**
     * 主路径: Pipeline 传 {@code ResolvedTarget(identity, targetId=accountId)}.
     * <p>
     * {@code targetId} 是 accountId 的单一来源 —— 密码、执行身份、老密文快照全部按它取,
     * 因此同主机多个账号 (identity 相同) 也能各改各的密码 (SPEC §1.3 P0-1 的修复).
     */
    @Override
    public SshTask createTask(ResolvedTarget target, ChangePasswordConfig config) {
        return buildTask(target.identity(), target.targetId(), config);
    }

    /**
     * 组装单个执行任务.
     * <p>
     * 这里把明文从密文解出来 (config 里只有 AES 密文): 明文只在内存里活到 Task 执行完, 不回写
     * config、不进 data、不进日志 (SPEC §1.4).
     */
    private SshTask buildTask(HostIdentity identity, String accountId, ChangePasswordConfig config) {
        String cipher = null;
        if (config != null && config.getNewPasswordCipherByAccountId() != null) {
            cipher = config.getNewPasswordCipherByAccountId().get(accountId);
        }
        String newPassword = cipher == null ? null : credentialService.decrypt(cipher);

        TargetInfo targetInfo = null;
        if (config != null && config.getTargetInfoByAccountId() != null) {
            targetInfo = config.getTargetInfoByAccountId().get(accountId);
        }
        boolean noOperator = config != null && config.getNoOperatorAccountIds() != null
                && config.getNoOperatorAccountIds().contains(accountId);

        // 主尝试的 sudo 密码: SUDO_PASS 直接用于 sudo -S; SUDO_NOPASS 也预取 ——
        // 喂法翻转② (登记免密但远端实际要密码) 的重试需要它 (见 execChpasswdAdaptive);
        // 降级尝试的 sudo 密码由 Pipeline 的 loginPassword 提供 (见 executeAs)
        String executorPassword = null;
        if (targetInfo != null && targetInfo.executorType() != AccountType.ROOT) {
            executorPassword = credentialService.getDecryptedPassword(identity.ip(), identity.user());
        }

        return new ChangePasswordTask(identity, accountId, targetInfo, noOperator,
                newPassword, executorPassword);
    }

    // ==================================================================================
    // inner Task
    // ==================================================================================

    /**
     * changePassword 单台任务 — 证据链执行 + 凭据降级.
     * <p>
     * 暴露 public 便于单元测试直接构造 (绕过 Operation 的 credentialService 调用).
     * <p>
     * <b>明文边界</b>: {@code newPassword} / {@code executorPassword} 是明文, 只作为字段活到
     * 本次执行结束; 不进 TaskResult.data, 不进任何日志, CommandRecord 里也不会有 (stdin 不被记录).
     */
    public static class ChangePasswordTask extends AbstractSshTask implements CredentialFallbackTask {

        /** 结果 data 的 key: 影子文件指纹是否确认发生变化 */
        static final String DATA_HASH_CHANGED = "hashChanged";
        /** 结果 data 的 key: 指纹可得性 (available / unavailable) */
        static final String DATA_HASH_FINGERPRINT = "hashFingerprint";
        /** 结果 data 的 key: 过期时间回查是否成功 (决定 pending 三态) */
        static final String DATA_EXPIRE_VERIFIED = "expireVerified";
        /** 结果 data 的 key: 回查到的过期时间 (never 路径下不存在) */
        static final String DATA_EXPIRE_TIME = "expireTime";
        /** 结果 data 的 key: 回查确认永不过期 */
        static final String DATA_NEVER_EXPIRE = "neverExpire";
        /** 结果 data 的 key: 使用方式 (日志表 strategy 列) */
        static final String DATA_STRATEGY = "strategy";
        /** 结果 data 的 key: 目标账号用户名 (日志表 username 列 —— 谁被改, 不是谁去改) */
        static final String DATA_TARGET_USERNAME = "targetUsername";
        /** 结果 data 的 key: 实际执行账号 ID (凭据降级后为准; 日志表 executor_account_id) */
        static final String DATA_EXECUTOR_ACCOUNT_ID = "executorAccountId";
        /** 结果 data 的 key: 实际执行账号类型 (日志表 executor_type) */
        static final String DATA_EXECUTOR_TYPE = "executorType";

        /** 主机侧策略字面量 —— 与日志表兜底方共用一份, 见 {@link ChangePasswordCommands} */
        private static final String STRATEGY = ChangePasswordCommands.STRATEGY_CHPASSWD;

        private final HostIdentity identity;
        private final String accountId;
        private final TargetInfo targetInfo;
        private final boolean noOperator;
        /** 明文新密码 (仅内存; null = 未配置 / 密文解不开) */
        private final String newPassword;
        /** 明文 sudo 密码 (仅 SUDO_PASS 且主尝试用; null 时降级链走 Pipeline 传入的 loginPassword) */
        private final String executorPassword;

        public ChangePasswordTask(HostIdentity identity, String accountId, TargetInfo targetInfo,
                                  boolean noOperator, String newPassword, String executorPassword) {
            this.identity = identity;
            this.accountId = accountId;
            this.targetInfo = targetInfo;
            this.noOperator = noOperator;
            this.newPassword = newPassword;
            this.executorPassword = executorPassword;
        }

        @Override
        public HostIdentity identity() {
            return identity;
        }

        @Override
        public String targetId() {
            return accountId;
        }

        @Override
        public List<HostIdentity> fallbackIdentities() {
            List<FallbackExecutor> chain = targetInfo != null ? targetInfo.fallbackExecutors() : null;
            if (chain == null || chain.isEmpty()) {
                return List.of();
            }
            // 同主机候选: ip/port 复用主身份, 仅换 user
            List<HostIdentity> ids = new ArrayList<>(chain.size());
            for (FallbackExecutor fe : chain) {
                ids.add(new HostIdentity(identity.ip(), fe.username(), identity.port()));
            }
            return ids;
        }

        /** 降级尝试: sudo 密码 = Pipeline 现取的该候选账号登录密码 (同一 DB 来源). */
        @Override
        public TaskResult executeAs(SshConnection connection, HostIdentity loginAs, String loginPassword) {
            if (noOperator || targetInfo == null) {
                // 快速失败 / 缺 TargetInfo 的任务无降级链 (fallbackIdentities 为空), 走不到这里; 防御性兜底
                return doExecute(connection);
            }
            FallbackExecutor fe = findFallback(loginAs.user());
            if (fe == null || fe.accountType() == null) {
                return TaskResult.fail(identity, "降级候选不在链内: " + loginAs,
                        FailureCategory.UNKNOWN, accountId);
            }
            return runChain(connection, fe.accountType(), loginPassword,
                    fe.accountId(), fe.accountType().name());
        }

        private FallbackExecutor findFallback(String username) {
            List<FallbackExecutor> chain = targetInfo != null ? targetInfo.fallbackExecutors() : null;
            if (chain == null) return null;
            for (FallbackExecutor fe : chain) {
                if (fe.username().equals(username)) return fe;
            }
            return null;
        }

        @Override
        protected TaskResult doExecute(SshConnection connection) {
            // 快速失败 ①: 主机上没有可用特权账号 (Resolver 已判定) —— 不建连更不该建连
            if (noOperator) {
                String msg = String.format(
                        "主机 %s 无可用特权账号 (ROOT/SUDO_NOPASS/SUDO_PASS), 无法执行 chpasswd", identity.ip());
                return TaskResult.fail(identity, msg, FailureCategory.NO_PRIVILEGED_ACCOUNT, accountId);
            }
            if (targetInfo == null) {
                return TaskResult.fail(identity, "TargetInfo 缺失, 无法执行 changePassword",
                        FailureCategory.UNKNOWN, accountId);
            }
            // 快速失败 ②: 新密码不可得 (config 漏填 / 密文在当前 AES key 下解不开).
            // 这必须失败而不是"随便设一个": 解不开通常意味着 AES key 变过 (见 CryptoUtils 注释).
            if (newPassword == null || newPassword.isBlank()) {
                return TaskResult.fail(identity,
                        "新密码不可用: config 未配置该账号的密码, 或密文无法解密 (AES key 可能已变更)",
                        FailureCategory.UNKNOWN, accountId);
            }
            AccountType opType = targetInfo.executorType();
            if (opType == null) {
                return TaskResult.fail(identity, "执行账号类型缺失, 无法确定 sudo 前缀",
                        FailureCategory.UNKNOWN, accountId);
            }
            // 快速失败 ③: SUDO_PASS 执行账号自己的密码取不到 -> sudo 必失败, 提前给出可读原因
            if (opType == AccountType.SUDO_PASS && (executorPassword == null || executorPassword.isBlank())) {
                return TaskResult.fail(identity,
                        "执行账号 " + identity.user() + " 的密码不可用 (未配置或无法解密), 无法完成 sudo 认证",
                        FailureCategory.AUTH_FAIL, accountId);
            }
            return runChain(connection, opType, executorPassword,
                    targetInfo.executorAccountId(), opType.name());
        }

        /**
         * 证据链公共路径 (主尝试与降级尝试共用).
         *
         * @param connection        已建连 (以 executor 身份登录) 的 SSH 连接
         * @param opType            执行账号类型 (决定 sudo 前缀)
         * @param sudoPassword      该执行账号的明文 sudo 密码 (仅 SUDO_PASS 使用; 其余忽略)
         * @param executorAccountId 实际执行账号 ID (审计)
         * @param executorTypeName  实际执行账号类型名 (审计)
         */
        private TaskResult runChain(SshConnection connection, AccountType opType, String sudoPassword,
                                    String executorAccountId, String executorTypeName) {
            String targetUser = targetInfo.targetUsername();

            // ---------- L1 before: 读 shadow 指纹 ----------
            String fpBefore = readFingerprint(connection, targetUser, opType, sudoPassword);

            // ---------- L0: 写 (命令串固定, 密码走 stdin; 失败签名触发喂法翻转, 见 execChpasswdAdaptive) ----------
            ChpasswdOutcome outcome;
            try {
                outcome = execChpasswdAdaptive(connection, opType, sudoPassword, targetUser, newPassword);
            } catch (Exception e) {
                log.warn("[changePassword] chpasswd exec 异常 -> {}", identity, e);
                return TaskResult.fail(identity, "chpasswd 执行异常: " + e.getMessage(),
                        FailureCategory.classifyFromThrowable(e), accountId);
            }
            SshConnection.CommandResult w = outcome.result();

            if (!w.isSuccess()) {
                // sudo 认证错: 登录成功但 sudo 密码不对/需其它认证 -> 不再浪费后续尝试
                if (RemoteFailureKeywords.isSudoAuthFailure(w.stderr())) {
                    return TaskResult.fail(identity,
                            "sudo 认证失败: exit=" + w.exitCode() + " stderr=" + w.stderr(),
                            FailureCategory.AUTH_FAIL, accountId);
                }
                // 主机侧密码策略更严 (平台下限不等于 PAM 策略): 文案必须点明, 否则用户会反复重试同一个值
                if (RemoteFailureKeywords.isChpasswdPolicyRejection(w.stderr())) {
                    return TaskResult.fail(identity,
                            "新密码不满足主机密码复杂度策略 (远端 PAM 拒绝): " + firstLine(w.stderr()),
                            FailureCategory.COMMAND_FAILED, accountId);
                }
                FailureCategory cat = FailureCategory.classifyCommandOutput(w.stdout(), w.stderr());
                if (cat == FailureCategory.UNKNOWN) {
                    cat = FailureCategory.COMMAND_FAILED;
                }
                return TaskResult.fail(identity,
                        "chpasswd 失败 (exit=" + w.exitCode() + "): " + firstLine(w.stderr()), cat, accountId);
            }

            // 翻转② (登记免密但远端实际要密码) 成功 ⇒ 后续探针必须按 SUDO_PASS 发, 否则指纹/回查全废;
            // 翻转① (实际免密) 后 declared 的 -S 探针依然可用 (sudo 不碰 stdin, 子命令不读 stdin), 不调整
            AccountType probeType = outcome.flippedToSudoPass() ? AccountType.SUDO_PASS : opType;

            // ---------- L1 after: 再读一次指纹 ----------
            String fpAfter = readFingerprint(connection, targetUser, probeType, sudoPassword);

            // ---------- L2: chage -l 回查 (顺带给出改密后的过期时间) ----------
            Map<String, Object> data = new HashMap<>(8, 1.0f);
            data.put(DATA_STRATEGY, STRATEGY);
            // 三个 key 一律走常量: LogWriter 按同名 key 回读, 任何一处写成裸字面量都会让它
            // 静默退化到 resolve 阶段选定的"主 executor" —— 有兜底所以不报错, 是最难查的一类错
            data.put(DATA_TARGET_USERNAME, targetUser);
            if (executorAccountId != null) {
                data.put(DATA_EXECUTOR_ACCOUNT_ID, executorAccountId);
            }
            if (executorTypeName != null) {
                data.put(DATA_EXECUTOR_TYPE, executorTypeName);
            }
            data.putAll(queryAfterExpireTime(connection, targetUser, probeType, sudoPassword));

            if (fpBefore != null && fpAfter != null) {
                boolean changed = !fpBefore.equals(fpAfter);
                data.put(DATA_HASH_CHANGED, changed);
                data.put(DATA_HASH_FINGERPRINT, "available");
                if (!changed) {
                    // 矛盾态: exit 0 但 shadow 没变. 按用户行隔离的指纹, 不可能被同批其它账号污染
                    // (A 的写入只动 A 的行) —— 剩下能解释的只有"窗口内并发写 shadow"这类天文概率事件.
                    return TaskResult.fail(identity,
                            "chpasswd 报成功但 /etc/shadow 指纹未变化 (可能存在并发写入): 平台无法确认新密码已生效, "
                                    + "请人工核实该账号当前密码后再决定是否重试",
                            data, FailureCategory.STATE_UNKNOWN, accountId);
                }
                log.info("[changePassword] 改密成功 (指纹确认): {} user={}", identity, targetUser);
                return TaskResult.success(identity, data, accountId);
            }

            // 指纹不可得 (getent/sha256sum 缺失或执行失败): 降级为弱证据成功.
            // 不伪造指纹、不硬判失败 —— 命令 exit 0 是唯一可得证据, 把它标成弱证据交给日志表
            // (verified=0) 与运维, 比编一个判定诚实.
            data.put(DATA_HASH_CHANGED, false);
            data.put(DATA_HASH_FINGERPRINT, "unavailable");
            log.warn("[changePassword] shadow 指纹不可得, 按弱证据判成功: {} user={}", identity, targetUser);
            return TaskResult.success(identity, data, accountId);
        }

        /**
         * chpasswd 写入 —— sudo 喂法自适应 (与 resetExpiry Strategy 2 的同名逻辑同构, 两边需同步改动).
         * <p>
         * declared 模式先试; 失败且命中「登记类型与远端实际不符」的签名时翻转喂法重试一次 (不循环):
         * <ol>
         *   <li>SUDO_PASS 两行喂法 + {@code missing new password} → sudo 没消费密码行 = 远端实际免密
         *       (NOPASSWD 账号级或单命令白名单; deployer 类机器实证: sudo -l 显示 NOPASSWD: ALL
         *       但 {@code sudo -n -v} 仍要求认证, 唯有按命令实测才可靠) → {@code sudo -n} + 单行 stdin</li>
         *   <li>SUDO_NOPASS 单行喂法 + {@code a password is required} / {@code no tty present} →
         *       远端实际要密码 → {@code sudo -S} + 两行 stdin (需 executor 密码, 缺失则不重试)</li>
         * </ol>
         * 重试安全性: 两种签名都发生在 shadow 未被写入之前 (chpasswd 自身 changes ignored /
         * sudo 拒绝执行), 至多一次有效写入; 与 sudo 认证失败签名互斥 (密码错时 chpasswd 根本不执行).
         * 命令串仍然不含密码 (密码只走 stdin), commandLog 无泄露面变化.
         */
        private ChpasswdOutcome execChpasswdAdaptive(SshConnection connection, AccountType opType,
                                                     String sudoPassword, String targetUser,
                                                     String newPassword) {
            String cmd = ChangePasswordCommands.buildChpasswdCommand(opType);
            String stdin = opType == AccountType.SUDO_PASS
                    ? ChangePasswordCommands.buildSudoPassChpasswdInput(sudoPassword, targetUser, newPassword)
                    : ChangePasswordCommands.buildChpasswdInput(targetUser, newPassword);
            SshConnection.CommandResult w = connection.exec(cmd, stdin, ChangePasswordCommands.CHPASSWD_TIMEOUT_MS);
            if (w.isSuccess()) {
                return new ChpasswdOutcome(w, false);
            }
            // 翻转①: declared SUDO_PASS 但 sudo 没消费密码行 (远端实际免密)
            if (opType == AccountType.SUDO_PASS
                    && RemoteFailureKeywords.isChpasswdStdinMisaligned(w.stderr())) {
                log.warn("[changePassword] sudo 喂法翻转 (实际免密): {} declared=SUDO_PASS -> sudo -n 单行重试", identity);
                return new ChpasswdOutcome(connection.exec(ResetExpiryCommands.CHPASSWD_SUDO_NOPASS_STRICT,
                        ChangePasswordCommands.buildChpasswdInput(targetUser, newPassword),
                        ChangePasswordCommands.CHPASSWD_TIMEOUT_MS), false);
            }
            // 翻转②: declared SUDO_NOPASS 但远端实际要密码
            if (opType == AccountType.SUDO_NOPASS && sudoPassword != null && !sudoPassword.isBlank()
                    && (RemoteFailureKeywords.isPasswordRequired(w.stderr())
                        || RemoteFailureKeywords.isRequireTty(w.stderr()))) {
                log.warn("[changePassword] sudo 喂法翻转 (实际要密码): {} declared=SUDO_NOPASS -> sudo -S 两行重试", identity);
                return new ChpasswdOutcome(connection.exec(ChangePasswordCommands.CHPASSWD_SUDO_PASS,
                        ChangePasswordCommands.buildSudoPassChpasswdInput(sudoPassword, targetUser, newPassword),
                        ChangePasswordCommands.CHPASSWD_TIMEOUT_MS), true);
            }
            return new ChpasswdOutcome(w, false);
        }

        /** chpasswd 写入结果 + 是否翻转成了 SUDO_PASS 喂法 (决定后续探针的生效模式) */
        private record ChpasswdOutcome(SshConnection.CommandResult result, boolean flippedToSudoPass) {}

        /**
         * 读 shadow 指纹 (16 位摘要) —— 任何失败都返回 null (指纹不可得), 绝不抛异常污染任务结果.
         * <p>
         * 指纹命令在远端管道内完成脱敏, stdout 只有 16 个 hex 字符, 因此它可以安全地进 commandLog.
         */
        private String readFingerprint(SshConnection connection, String targetUser,
                                       AccountType opType, String sudoPassword) {
            try {
                String cmd = ChangePasswordCommands.buildShadowFingerprintCommand(targetUser, opType);
                String stdin = opType == AccountType.SUDO_PASS
                        ? ChangePasswordCommands.buildSudoInput(sudoPassword) : null;
                SshConnection.CommandResult r =
                        connection.exec(cmd, stdin, ChangePasswordCommands.PROBE_TIMEOUT_MS);
                if (!r.isSuccess()) {
                    log.debug("[changePassword] 指纹命令失败, 按不可得处理: {} exit={}", identity, r.exitCode());
                    return null;
                }
                return ChangePasswordCommands.parseShadowFingerprint(r.stdout());
            } catch (Exception e) {
                log.debug("[changePassword] 指纹命令异常, 按不可得处理: {} {}", identity, e.getMessage());
                return null;
            }
        }

        /**
         * 同连接回查 {@code chage -l <user>}: 顺带采回改密后的过期时间, 并标记"过期时间是否已确认".
         * <p>
         * 回查成功 → {@code expireVerified=true} + {@code expireTime} / {@code neverExpire}
         * ⇒ ResultHandler 写 expire_time 并清 pending (过期三态成对置位).
         * 回查失败 → {@code expireVerified=false}, <b>不动</b> expire_time, 只置 pending=true.
         * <p>
         * 与 resetExpiry 的差异: resetExpiry 成功后 fan-out 一条 getExpireTime 任务重查, 因为它那条连接
         * 是专为 chage 建的、回查要另起一条任务链; 改密此刻<b>特权连接已在手</b>, 就地回查省掉整条任务链.
         */
        private Map<String, Object> queryAfterExpireTime(SshConnection connection, String targetUser,
                                                         AccountType opType, String sudoPassword) {
            try {
                ZoneId hostZone = HostTimezoneProbe.detect(connection);
                String cmd = ChangePasswordCommands.buildChageListCommand(targetUser, opType);
                String stdin = opType == AccountType.SUDO_PASS
                        ? ChangePasswordCommands.buildSudoInput(sudoPassword) : null;
                SshConnection.CommandResult r =
                        connection.exec(cmd, stdin, ChangePasswordCommands.PROBE_TIMEOUT_MS);
                if (!r.isSuccess()) {
                    log.warn("[changePassword] chage -l 回查失败, 过期时间不改: {} cmd={} stderr={}",
                            identity, cmd, r.stderr());
                    return Map.of(DATA_EXPIRE_VERIFIED, false);
                }
                ChageOutputParser.ParseResult pr = ChageOutputParser.parse(r.stdout(), hostZone);
                if (!pr.success()) {
                    log.warn("[changePassword] chage -l 回查解析失败, 过期时间不改: {} reason={}",
                            identity, pr.failureReason());
                    return Map.of(DATA_EXPIRE_VERIFIED, false);
                }
                Map<String, Object> out = new HashMap<>(3, 1.0f);
                out.put(DATA_EXPIRE_VERIFIED, true);
                out.put(DATA_NEVER_EXPIRE, pr.neverExpire());
                if (pr.expireTime() != null) {
                    out.put(DATA_EXPIRE_TIME, pr.expireTime());
                }
                return out;
            } catch (Exception e) {
                log.warn("[changePassword] chage -l 回查异常, 过期时间不改: {} {}", identity, e.getMessage());
                return Map.of(DATA_EXPIRE_VERIFIED, false);
            }
        }

        /** stderr / stdout 首行 (失败文案里放整段会撑爆 500 字符的 message 列). */
        private static String firstLine(String text) {
            if (text == null) return "";
            String trimmed = text.strip();
            int nl = trimmed.indexOf('\n');
            String first = nl < 0 ? trimmed : trimmed.substring(0, nl);
            return first.length() > 300 ? first.substring(0, 300) : first;
        }
    }
}

package io.github.alablan.stoneplus.host.ops.resetexpiry;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.ops.AccountCheckItemWriter;
import io.github.alablan.stoneplus.host.ops.FallbackChains.FallbackExecutor;
import io.github.alablan.stoneplus.host.ops.getexpiretime.ChageOutputParser;
import io.github.alablan.stoneplus.host.ops.getexpiretime.HostTimezoneProbe;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryConfig.TargetInfo;
import io.github.alablan.stoneplus.host.service.HostCredentialService;
import io.github.alablan.stoneplus.ssh.core.AbstractSshTask;
import io.github.alablan.stoneplus.ssh.core.CredentialFallbackTask;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.OperationSummary;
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
import java.util.Set;

/**
 * resetExpiry SSH Operation — 重置账号密码过期时间.
 * <p>
 * 核心命令: {@code chage -d $(date +%Y-%m-%d) <user>} — 直接修改 /etc/shadow 的 last_change 字段,
 * 不修改密码本身, 不触发 PAM 策略, 不受 min_days 限制.
 * <p>
 * 策略链 (v1 实现前两级):
 * <ol>
 *   <li>Strategy 1: chage -d (主策略, 非交互 exec)</li>
 *   <li>Strategy 2: chpasswd 重设 (备用, chage 不可用时)</li>
 * </ol>
 * <p>
 * 身份模型:
 * <ul>
 *   <li>ROOT → 直接执行, 无 sudo 前缀</li>
 *   <li>SUDO_NOPASS → sudo 前缀, 无需密码</li>
 *   <li>SUDO_PASS → sudo -S 前缀, stdin 喂密码</li>
 *   <li>NORMAL → 由同 host 特权账号代操作 (双身份)</li>
 * </ul>
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class ResetExpiryOperation implements SshOperation<ResetExpiryConfig, OperationSummary> {

    private final ResetExpiryTargetResolver targetResolver;
    private final ResetExpiryResultHandler resultHandler;
    private final AccountCheckItemWriter accountCheckItemWriter;
    private final HostCredentialService credentialService;

    public ResetExpiryOperation(ResetExpiryTargetResolver targetResolver,
                                ResetExpiryResultHandler resultHandler,
                                AccountCheckItemWriter accountCheckItemWriter,
                                HostCredentialService credentialService) {
        this.targetResolver = targetResolver;
        this.resultHandler = resultHandler;
        this.accountCheckItemWriter = accountCheckItemWriter;
        this.credentialService = credentialService;
    }

    @Override
    public String name() {
        return "resetExpiry";
    }

    @Override
    public String description() {
        return "重置账号密码过期时间 (Linux: chage -d)";
    }

    /** 账号批量 op 启用 TCP 预检: 不可达主机整组快速失败 (变更类操作尤其不该在不可达主机上空等). */
    @Override
    public boolean tcpPrecheck() {
        return true;
    }

    /**
     * 单目标现实最坏耗时 (凭据降级后): 主尝试 65s (JSch 连接 10s + 认证读 10s +
     * 三条命令串行 45s, 见 {@link ResetExpiryCommands}); AUTH_FAIL 建连失败秒级是常态,
     * 最坏 = 4 次尝试全 65s ≈ 260s, 取 180s 作安全网预算 (非运行时强制).
     * 供提交侧派生 timeout_sec (deriveTimeoutSec 自动随本值放大).
     */
    @Override
    public long perItemBudgetMillis() {
        return 180_000;
    }

    @Override
    public Class<ResetExpiryConfig> configType() {
        return ResetExpiryConfig.class;
    }

    @Override
    public Class<OperationSummary> summaryType() {
        return OperationSummary.class;
    }

    @Override
    public TargetResolver<ResetExpiryConfig> targetResolver() {
        return targetResolver;
    }

    @Override
    public ResultHandler<ResetExpiryConfig> resultHandler() {
        return resultHandler;
    }

    @SuppressWarnings("unchecked")
    @Override
    public TaskItemWriter<ResetExpiryConfig> itemWriter() {
        // AccountCheckItemWriter 接受 AccountSshConfig, ResetExpiryConfig 是其子类, 运行时安全
        return (TaskItemWriter<ResetExpiryConfig>) (TaskItemWriter<?>) accountCheckItemWriter;
    }

    @Override
    public SshTask createTask(HostIdentity identity, ResetExpiryConfig config) {
        // 从 config 中获取目标信息和快速失败标记
        Map<String, TargetInfo> targetInfoMap = config != null ? config.getTargetInfoByOperatorKey() : null;
        Set<String> noOperatorKeys = config != null ? config.getNoOperatorIdentityKeys() : null;

        TargetInfo targetInfo = targetInfoMap != null ? targetInfoMap.get(identity.toString()) : null;
        boolean noOperator = noOperatorKeys != null && noOperatorKeys.contains(identity.toString());

        // 获取 executor 密码: SUDO_PASS 用于 sudo -S stdin; SUDO_NOPASS 也预取 ——
        // Strategy 2 的喂法翻转② (登记免密但远端实际要密码) 重试需要它 (见 execChpasswdAdaptive)
        String executorPassword = null;
        if (targetInfo != null && targetInfo.executorType() != AccountType.ROOT) {
            executorPassword = credentialService.getDecryptedPassword(identity.ip(), identity.user());
        }

        // 获取目标账号密码 (用于 Strategy 2 chpasswd 备用)
        String targetPassword = null;
        if (targetInfo != null && targetInfo.targetAccountId() != null) {
            // 目标账号密码: 通过 target 的 ip + username 查
            // 注意: 对于自操作场景 (ROOT/SUDO), target == executor, 密码相同
            targetPassword = credentialService.getDecryptedPassword(identity.ip(), targetInfo.targetUsername());
        }

        return new ResetExpiryTask(identity, targetInfo, noOperator, executorPassword, targetPassword);
    }

    // ============== inner Task ==============

    /**
     * resetExpiry 单台任务 — 策略链执行.
     * <p>
     * 快速失败: 无特权账号时直接返回 FAILED (NO_PRIVILEGED_ACCOUNT), 不建立 SSH 连接.
     * <p>
     * Strategy 1: chage -d (主策略)
     * Strategy 2: chpasswd 重设 (备用, chage 不可用时)
     * <p>
     * <b>凭据降级 (2026-09-11)</b>: 实现 {@link CredentialFallbackTask} — 主 executor
     * 凭据类失败后, 以 {@link TargetInfo#fallbackExecutors()} 候选身份重试同一策略链
     * (root 直接执行 / sudo 免密 / sudo -S 喂 Pipeline 现取的登录密码).
     * 降级成功时 resultData 的 executorAccountId / executorType 更新为实际使用的账号.
     * <p>
     * 暴露 public 以便单元测试直接构造 (绕过 Operation.createTask 的 credentialService 调用);
     * 5 参构造器行为与扩展前逐字一致.
     */
    public static class ResetExpiryTask extends AbstractSshTask implements CredentialFallbackTask {

        private final HostIdentity identity;
        private final TargetInfo targetInfo;
        private final boolean noOperator;
        private final String executorPassword;
        private final String targetPassword;

        public ResetExpiryTask(HostIdentity identity, TargetInfo targetInfo, boolean noOperator,
                        String executorPassword, String targetPassword) {
            this.identity = identity;
            this.targetInfo = targetInfo;
            this.noOperator = noOperator;
            this.executorPassword = executorPassword;
            this.targetPassword = targetPassword;
        }

        @Override
        public HostIdentity identity() {
            return identity;
        }

        @Override
        public String targetId() {
            return targetInfo != null ? targetInfo.targetAccountId() : null;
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

        @Override
        public TaskResult executeAs(SshConnection connection, HostIdentity loginAs, String loginPassword) {
            // 快速失败 / TargetInfo 校验与主尝试一致 (noOperator 时链也为空, 此处防御性兜底)
            if (noOperator) {
                String msg = String.format("主机 %s 无可用特权账号 (ROOT/SUDO_NOPASS/SUDO_PASS), 无法执行 chage -d",
                        identity.ip());
                return TaskResult.fail(identity, msg, FailureCategory.NO_PRIVILEGED_ACCOUNT, targetId());
            }
            if (targetInfo == null) {
                return TaskResult.fail(identity, "TargetInfo 缺失, 无法执行 resetExpiry",
                        FailureCategory.UNKNOWN, targetId());
            }
            FallbackExecutor fe = findFallback(loginAs.user());
            if (fe == null || fe.accountType() == null) {
                return TaskResult.fail(identity, "降级候选不在链内: " + loginAs,
                        FailureCategory.UNKNOWN, targetId());
            }
            // sudo 密码 = 登录密码 (同一 DB 来源), 由 Pipeline 按候选身份现取
            return runStrategyChain(connection, fe.accountType(), loginPassword,
                    fe.accountId(), fe.accountType().name());
        }

        /** 按用户名在候选链中查找 (链元素唯一按 username) */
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
            // 快速失败: 无特权账号
            if (noOperator) {
                String msg = String.format("主机 %s 无可用特权账号 (ROOT/SUDO_NOPASS/SUDO_PASS), 无法执行 chage -d",
                        identity.ip());
                return TaskResult.fail(identity, msg, FailureCategory.NO_PRIVILEGED_ACCOUNT, targetId());
            }

            if (targetInfo == null) {
                return TaskResult.fail(identity, "TargetInfo 缺失, 无法执行 resetExpiry",
                        FailureCategory.UNKNOWN, targetId());
            }

            AccountType opType = targetInfo.executorType();
            // SUDO_PASS: 传 stdin 首行 (密码 + 换行); 其余类型传裸密码 (可为 null) ——
            // Strategy 2 的喂法翻转② (实际要密码) 重试要用它, runStrategyChain 内部按类型自行取用
            String sudoInputOrPassword = opType == AccountType.SUDO_PASS
                    ? (executorPassword + "\n") : executorPassword;
            // executorType 理论非 null (Resolver 保证), 但手写/不一致 config 下可能为 null —
            // 旧代码用 == 比较 null 安全, 这里 typeName 同样 null 安全化, 保持行为一致不 NPE
            return runStrategyChain(connection, opType, sudoInputOrPassword,
                    targetInfo.executorAccountId(), opType != null ? opType.name() : null);
        }

        /**
         * 策略链公共路径 (主尝试与降级尝试共用).
         *
         * @param connection        已建连 (以 executor 身份登录) 的 SSH 连接
         * @param opType            executor 账号类型 (决定命令前缀)
         * @param sudoInputOrPassword SUDO_PASS 时为 stdin 首行 (sudo 密码 + "\n"); 其他类型为裸密码 (可为 null,
         *                            供 Strategy 2 的喂法翻转② 重试取用)
         * @param executorAccountId 实际 executor 账号 ID (resultData 审计)
         * @param executorTypeName  实际 executor 类型名 (resultData 审计)
         */
        private TaskResult runStrategyChain(SshConnection connection, AccountType opType,
                                            String sudoInputOrPassword, String executorAccountId,
                                            String executorTypeName) {
            String targetUser = targetInfo.targetUsername();
            boolean isRoot = opType == AccountType.ROOT;
            boolean isSudoPass = opType == AccountType.SUDO_PASS;
            // 主尝试传入的已是带换行的 stdin; 降级传入的是裸密码, 此处统一补换行
            String sudoInput = isSudoPass
                    ? (sudoInputOrPassword.endsWith("\n") ? sudoInputOrPassword : sudoInputOrPassword + "\n")
                    : null;

            // ============== Strategy 1: chage -d ==============
            String chageCmd = ResetExpiryCommands.buildChageCommand(targetUser, isRoot, isSudoPass);
            SshConnection.CommandResult r1;
            try {
                r1 = connection.exec(chageCmd, sudoInput, ResetExpiryCommands.CHAGE_TIMEOUT_MS);
            } catch (Exception e) {
                log.warn("[resetExpiry] chage exec 异常 -> {} cmd={}", identity, chageCmd, e);
                FailureCategory cat = FailureCategory.classifyFromThrowable(e);
                return TaskResult.fail(identity, e.getMessage(), cat, targetId());
            }

            if (r1.isSuccess()) {
                // 成功后同一连接回查 chage -l, 把最新过期时间带进 data (回查失败不回填, 不 fail)
                return TaskResult.success(identity,
                        buildResultData("CHAGE_D", connection, opType, executorAccountId, executorTypeName,
                                stripNewline(sudoInput)),
                        targetId());
            }

            // chage 失败: 判断是否为 sudo 认证失败 (不降级到 chpasswd, 因为密码错了 chpasswd 也会失败)
            if (RemoteFailureKeywords.isSudoAuthFailure(r1.stderr())) {
                String reason = "sudo 认证失败: exit=" + r1.exitCode() + " stderr=" + r1.stderr();
                return TaskResult.fail(identity, reason, FailureCategory.AUTH_FAIL, targetId());
            }

            log.debug("[resetExpiry] chage -d 失败, 尝试 chpasswd 备用 -> {} exit={} stderr={}",
                    identity, r1.exitCode(), r1.stderr());

            // ============== Strategy 2: chpasswd 重设 (备用, sudo 喂法自适应) ==============
            if (targetPassword == null || targetPassword.isBlank()) {
                // 无目标密码, 无法执行 chpasswd
                String reason = "chage -d 失败 (exit=" + r1.exitCode() + "), 且无目标账号密码无法执行 chpasswd 备用策略";
                return TaskResult.fail(identity, reason, FailureCategory.COMMAND_FAILED, targetId());
            }

            ChpasswdOutcome chpasswd;
            try {
                chpasswd = execChpasswdAdaptive(connection, opType,
                        stripNewline(sudoInputOrPassword), targetUser, targetPassword);
            } catch (Exception e) {
                log.warn("[resetExpiry] chpasswd exec 异常 -> {}", identity, e);
                FailureCategory cat = FailureCategory.classifyFromThrowable(e);
                return TaskResult.fail(identity, "chage 失败后 chpasswd 也异常: " + e.getMessage(), cat, targetId());
            }
            SshConnection.CommandResult r2 = chpasswd.result();

            if (r2.isSuccess() && !RemoteFailureKeywords.isChpasswdFailure(r2.stderr())) {
                // 翻转② (登记免密但远端实际要密码) 成功后, chage -l 回查必须按 SUDO_PASS 发
                // (喂同一份 sudo 密码) —— 否则免密形式回查在要密码主机上 no tty 失败, after 永远回填不了;
                // 翻转① (实际免密) 后 declared 的 -S 回查依然可用 (sudo 不碰 stdin, 子命令不读 stdin), 不调整
                AccountType probeType = chpasswd.flippedToSudoPass() ? AccountType.SUDO_PASS : opType;
                // 成功后同一连接回查 chage -l, 把最新过期时间带进 data (回查失败不回填, 不 fail)
                return TaskResult.success(identity,
                        buildResultData("CHPASSWD", connection, probeType, executorAccountId, executorTypeName,
                                stripNewline(sudoInputOrPassword)),
                        targetId());
            }

            // 全部失败
            String lastError = "chage -d 失败 (exit=" + r1.exitCode() + "); chpasswd 也失败 (exit="
                    + r2.exitCode() + " stderr=" + r2.stderr() + ")";
            FailureCategory finalCat = RemoteFailureKeywords.isSudoAuthFailure(r2.stderr())
                    ? FailureCategory.AUTH_FAIL : FailureCategory.COMMAND_FAILED;
            return TaskResult.fail(identity, lastError, finalCat, targetId());
        }

        /**
         * chpasswd 写入 —— sudo 喂法自适应 (与 changePassword 的同名逻辑同构, 两边需同步改动).
         * <p>
         * declared 模式先试; 失败且命中「登记类型与远端实际不符」的签名时翻转喂法重试一次 (不循环):
         * <ol>
         *   <li>SUDO_PASS 两行喂法 + {@code missing new password} → sudo 没消费密码行 = 远端实际免密
         *       (NOPASSWD 账号级或单命令白名单) → {@code sudo -n} + 单行 stdin</li>
         *   <li>SUDO_NOPASS 单行喂法 + {@code a password is required} / {@code no tty present} →
         *       远端实际要密码 → {@code sudo -S} + 两行 stdin (需 executor 密码, 缺失则不重试)</li>
         * </ol>
         * 重试安全性: 两种签名都发生在 shadow 未被写入之前 (chpasswd 自身 changes ignored /
         * sudo 拒绝执行), 至多一次有效写入; 与 sudo 认证失败签名互斥 (密码错时 chpasswd 根本不执行).
         *
         * @param sudoPassword   executor 的裸 sudo 密码 (无换行, 可为 null — 仅翻转②需要)
         * @param targetUser     目标账号用户名
         * @param targetPassword 要重设的目标密码
         */
        private ChpasswdOutcome execChpasswdAdaptive(SshConnection connection, AccountType opType,
                                                     String sudoPassword, String targetUser,
                                                     String targetPassword) {
            boolean isRoot = opType == AccountType.ROOT;
            boolean isSudoPass = opType == AccountType.SUDO_PASS;
            String cmd = ResetExpiryCommands.buildChpasswdCommand(targetUser, targetPassword, isRoot, isSudoPass);
            String stdin = isSudoPass
                    ? ResetExpiryCommands.buildSudoPassChpasswdInput(sudoPassword, targetUser, targetPassword)
                    : null;
            SshConnection.CommandResult r2 = connection.exec(cmd, stdin, ResetExpiryCommands.CHPASSWD_TIMEOUT_MS);
            if (r2.isSuccess()) {
                return new ChpasswdOutcome(r2, false);
            }
            // 翻转①: declared SUDO_PASS 但 sudo 没消费密码行 (远端实际免密)
            if (isSudoPass && RemoteFailureKeywords.isChpasswdStdinMisaligned(r2.stderr())) {
                log.warn("[resetExpiry] sudo 喂法翻转 (实际免密): {} declared=SUDO_PASS -> sudo -n 单行重试", identity);
                return new ChpasswdOutcome(connection.exec(ResetExpiryCommands.CHPASSWD_SUDO_NOPASS_STRICT,
                        ResetExpiryCommands.buildStdinChpasswdInput(targetUser, targetPassword),
                        ResetExpiryCommands.CHPASSWD_TIMEOUT_MS), false);
            }
            // 翻转②: declared SUDO_NOPASS 但远端实际要密码
            if (opType == AccountType.SUDO_NOPASS && sudoPassword != null && !sudoPassword.isBlank()
                    && (RemoteFailureKeywords.isPasswordRequired(r2.stderr())
                        || RemoteFailureKeywords.isRequireTty(r2.stderr()))) {
                log.warn("[resetExpiry] sudo 喂法翻转 (实际要密码): {} declared=SUDO_NOPASS -> sudo -S 两行重试", identity);
                return new ChpasswdOutcome(connection.exec(ResetExpiryCommands.CHPASSWD_SUDO_PASS,
                        ResetExpiryCommands.buildSudoPassChpasswdInput(sudoPassword, targetUser, targetPassword),
                        ResetExpiryCommands.CHPASSWD_TIMEOUT_MS), true);
            }
            return new ChpasswdOutcome(r2, false);
        }

        /** chpasswd 写入结果 + 是否翻转成了 SUDO_PASS 喂法 (决定回查探针的生效模式) */
        private record ChpasswdOutcome(SshConnection.CommandResult result, boolean flippedToSudoPass) {}

        /**
         * 构建成功时的 result_data map.
         * <p>
         * 在策略命令成功后, 用<em>同一连接</em>回查一次 {@code chage -l <user>}
         * (与 chage -d 相同的 sudo 上下文), 把最新过期时间放进 data:
         * <ul>
         *   <li>{@code expireTime} - Instant, UTC 00:00:00 (never 时无此 key)</li>
         *   <li>{@code neverExpire} - Boolean</li>
         * </ul>
         * 回查失败 / 解析失败 / 探测时区失败: 仅 warn, 不 fail 任务 (延期本身已成功),
         * data 不带 after 键 — ResultHandler 侧 after 字段留空, 由 fan-out getExpireTime
         * 写入的 EXPIRE_QUERY 日志兜底可见.
         */
        private Map<String, Object> buildResultData(String strategy, SshConnection connection,
                                                    AccountType opType, String executorAccountId,
                                                    String executorTypeName, String sudoPassword) {
            Map<String, Object> data = new HashMap<>(6, 1.0f);
            data.put("strategy", strategy);
            data.put("targetUsername", targetInfo.targetUsername());
            if (executorAccountId != null) {
                data.put("executorAccountId", executorAccountId);
            }
            if (executorTypeName != null) {
                data.put("executorType", executorTypeName);
            }
            data.putAll(queryAfterExpireTime(connection, opType, sudoPassword));
            return data;
        }

        /** 去掉 stdin 尾部换行, 得到裸 sudo 密码 (回查 chage -l 复用); null 安全 */
        private static String stripNewline(String sudoInput) {
            if (sudoInput == null) return null;
            return sudoInput.endsWith("\n") ? sudoInput.substring(0, sudoInput.length() - 1) : sudoInput;
        }

        /**
         * 同一连接回查最新过期时间 (chage -l + 主机时区换算 UTC).
         * <p>
         * 任何失败都返回空 map (after 不回填), 绝不抛异常污染任务结果.
         * {@code sudoPassword} 为本次尝试实际使用的 sudo 密码 (裸密码, 无换行) —
         * 主尝试来自 createTask 现取, 降级尝试来自 Pipeline 传入的 loginPassword,
         * 保证回查与写操作同一 sudo 上下文.
         */
        private Map<String, Object> queryAfterExpireTime(SshConnection connection, AccountType opType,
                                                         String sudoPassword) {
            try {
                ZoneId hostZone = HostTimezoneProbe.detect(connection);
                boolean isRoot = opType == AccountType.ROOT;
                boolean isSudoPass = opType == AccountType.SUDO_PASS;
                // chage -l 沿用 chage -d 的 sudo 上下文: SUDO_PASS 需要喂同一份 sudo 密码
                String listSudoInput = isSudoPass ? (sudoPassword + "\n") : null;
                String cmd = ResetExpiryCommands.buildChageListCommand(
                        targetInfo.targetUsername(), isRoot, isSudoPass);
                SshConnection.CommandResult r = connection.exec(cmd, listSudoInput, ResetExpiryCommands.CHAGE_TIMEOUT_MS);
                if (!r.isSuccess()) {
                    log.warn("[resetExpiry] chage -l 回查失败, after 不回填: {} cmd={} stderr={}",
                            identity, cmd, r.stderr());
                    return Map.of();
                }
                ChageOutputParser.ParseResult pr = ChageOutputParser.parse(r.stdout(), hostZone);
                if (!pr.success()) {
                    log.warn("[resetExpiry] chage -l 回查解析失败, after 不回填: {} reason={}",
                            identity, pr.failureReason());
                    return Map.of();
                }
                Map<String, Object> after = new HashMap<>(2, 1.0f);
                after.put("neverExpire", pr.neverExpire());
                if (pr.expireTime() != null) {
                    after.put("expireTime", pr.expireTime());
                }
                log.debug("[resetExpiry] chage -l 回查成功: {} expireTime={} neverExpire={}",
                        identity, pr.expireTime(), pr.neverExpire());
                return after;
            } catch (Exception e) {
                log.warn("[resetExpiry] chage -l 回查异常, after 不回填: {} {}", identity, e.getMessage());
                return Map.of();
            }
        }
    }
}

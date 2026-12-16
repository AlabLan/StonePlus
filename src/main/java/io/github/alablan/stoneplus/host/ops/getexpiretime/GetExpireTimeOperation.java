package io.github.alablan.stoneplus.host.ops.getexpiretime;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.ops.AccountCheckItemWriter;
import io.github.alablan.stoneplus.host.ops.FallbackChains.FallbackExecutor;
import io.github.alablan.stoneplus.host.ops.getexpiretime.ChageOutputParser.ParseResult;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryCommands;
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
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * getExpireTime SSH Operation - 查询账号密码过期时间.
 * <p>
 * 命令: {@code chage -l <user>} (Linux 用户的密码老化信息).
 * <p>
 * 结果数据约定 (data map):
 * <ul>
 *   <li>{@code expireTime} - {@link java.time.Instant}, UTC 00:00:00; never 时为 null</li>
 *   <li>{@code neverExpire} - {@link Boolean}, 永不过期时为 true</li>
 * </ul>
 * <p>
 * 成功/失败约定:
 * <ul>
 *   <li>success = 拿到真实 expire_time (包括过去日期 — "已过期"由前端比较 expire_time &lt; now() 展示)</li>
 *   <li>fail = SSH 命令本身失败 (用户不存在 / chage 未安装等) 或 parser 解析失败</li>
 *   <li>failure 分类: SSH 异常走 {@link FailureCategory#classifyFromThrowable}, parser 失败走 {@link FailureCategory#UNKNOWN}</li>
 * </ul>
 * <p>
 * 复用 checkSsh 模式: Resolver / ResultHandler 由外部 {@code @Component} 提供, Operation 仅持有引用.
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class GetExpireTimeOperation implements SshOperation<GetExpireTimeConfig, OperationSummary> {

    /**
     * chage 命令模板 - 单参数用户名, 避免 shell 注入.
     * <p>
     * {@code LC_ALL=C} 前缀把远端输出锁成英文: 主机 LANG=zh_CN.UTF-8 时 chage 会输出
     * 「密码过期时间：…」(标签中文 + <b>全角冒号</b>) 与「从不」, 与解析器默认期望的
     * 英文形态不同. {@link ChageOutputParser} 已兼容中文 (兜底), 这里锁 locale 是<b>根治</b> —
     * 让远端输出形态与本机期望一致, 也不怕将来遇到第三种语言.
     */
    static final String CHAGE_COMMAND_TEMPLATE = "LC_ALL=C chage -l %s";

    /** chage 命令执行超时 (ms) — chage 读取本地文件, 应远低于此 */
    static final long CHAGE_TIMEOUT_MS = 10_000L;

    private final AccountExpireTimeTargetResolver targetResolver;
    private final GetExpireTimeResultHandler resultHandler;
    private final AccountCheckItemWriter accountCheckItemWriter;

    public GetExpireTimeOperation(AccountExpireTimeTargetResolver targetResolver,
                                  GetExpireTimeResultHandler resultHandler,
                                  AccountCheckItemWriter accountCheckItemWriter) {
        this.targetResolver = targetResolver;
        this.resultHandler = resultHandler;
        this.accountCheckItemWriter = accountCheckItemWriter;
    }

    @Override
    public String name() {
        return "getExpireTime";
    }

    @Override
    public String description() {
        return "查询账号密码过期时间 (Linux: chage -l <user>)";
    }

    /** 账号批量 op 启用 TCP 预检: 不可达主机整组快速失败, 不烧 JSch 10s 连接超时. */
    @Override
    public boolean tcpPrecheck() {
        return true;
    }

    /**
     * 单目标预算 60s (凭据降级后): 主尝试 ~25s (建连 20s + tz probe + chage) +
     * 最多 3 次备用尝试 (AUTH_FAIL 建连失败秒级; sudo 代查 + tz probe ~25s).
     * 供提交侧派生 timeout_sec (deriveTimeoutSec 自动随本值放大).
     */
    @Override
    public long perItemBudgetMillis() {
        return 60_000;
    }

    @Override
    public Class<GetExpireTimeConfig> configType() {
        return GetExpireTimeConfig.class;
    }

    @Override
    public Class<OperationSummary> summaryType() {
        return OperationSummary.class;
    }

    @Override
    public TargetResolver<GetExpireTimeConfig> targetResolver() {
        return targetResolver;
    }

    @Override
    public ResultHandler<GetExpireTimeConfig> resultHandler() {
        return resultHandler;
    }

    @SuppressWarnings("unchecked")
    @Override
    public TaskItemWriter<GetExpireTimeConfig> itemWriter() {
        return (TaskItemWriter<GetExpireTimeConfig>) (TaskItemWriter<?>) accountCheckItemWriter;
    }

    @Override
    public SshTask createTask(HostIdentity identity, GetExpireTimeConfig config) {
        // 从 config.accountIdByIdentityKey 零成本查 accountId (HashMap O(1)),
        // 由 AccountOperationServiceImpl.buildConfigForExpireAccounts 在提交 task 前填好
        String accountId = null;
        if (config != null && config.getAccountIdByIdentityKey() != null) {
            accountId = config.getAccountIdByIdentityKey().get(identity.toString());
        }
        // 凭据降级候选链 (Resolver 填充): 同主机其他 canSudo 账号, 同主机 → ip/port 复用主身份
        List<FallbackExecutor> fallbacks = null;
        if (config != null && config.getFallbacksByIdentityKey() != null) {
            fallbacks = config.getFallbacksByIdentityKey().get(identity.toString());
        }
        return new GetExpireTimeTask(identity, accountId, fallbacks);
    }

    // ============== inner Task ==============

    /**
     * getExpireTime 单任务 - 先探测主机时区, 再 exec("chage -l <user>") → parse → TaskResult.
     * <p>
     * 时区用于将 chage 输出的当地日期零点换算为正确的 UTC 时刻存储.
     * 探测失败不阻断主流程, 退化为 UTC 零点.
     * <p>
     * <b>凭据降级 (2026-09-11)</b>: 实现 {@link CredentialFallbackTask}, 主身份
     * (目标账号自己) 凭据类失败后, 以同主机 canSudo 候选身份代查
     * {@code chage -l <targetUsername>} (非 root 只能查自己 → 必须特权代查, SPEC §1.1).
     * 查询目标恒为 {@code targetUsername} (主身份的用户名), 不随登录身份变化.
     * <p>
     * 暴露 package-private 以便单元测试直接构造 (绕过 Operation.createTask);
     * 2 参构造器保持兼容 (无降级链 = 单尝试).
     */
    static class GetExpireTimeTask extends AbstractSshTask implements CredentialFallbackTask {

        private final HostIdentity identity;
        private final String accountId;
        /** chage 查询目标用户名 — 恒为业务 identity 的 user (不随降级登录身份变化) */
        private final String targetUsername;
        /** 同主机 canSudo 候选链 (无密码); null/empty = 无降级 */
        private final List<FallbackExecutor> fallbacks;

        GetExpireTimeTask(HostIdentity identity, String accountId) {
            this(identity, accountId, null);
        }

        GetExpireTimeTask(HostIdentity identity, String accountId, List<FallbackExecutor> fallbacks) {
            this.identity = identity;
            this.accountId = accountId;
            this.targetUsername = identity.user();
            this.fallbacks = fallbacks;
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
            if (fallbacks == null || fallbacks.isEmpty()) {
                return List.of();
            }
            // 同主机候选: ip/port 复用主身份, 仅换 user
            List<HostIdentity> ids = new ArrayList<>(fallbacks.size());
            for (FallbackExecutor fe : fallbacks) {
                ids.add(new HostIdentity(identity.ip(), fe.username(), identity.port()));
            }
            return ids;
        }

        @Override
        public TaskResult executeAs(SshConnection connection, HostIdentity loginAs, String loginPassword) {
            FallbackExecutor fe = findFallback(loginAs.user());
            if (fe == null || fe.accountType() == null) {
                return TaskResult.fail(identity, "降级候选不在链内: " + loginAs,
                        FailureCategory.UNKNOWN, accountId);
            }
            AccountType type = fe.accountType();
            boolean isRoot = type == AccountType.ROOT;
            boolean isSudoPass = type == AccountType.SUDO_PASS;
            String cmd = ResetExpiryCommands.buildChageListCommand(targetUsername, isRoot, isSudoPass);
            String input = isSudoPass ? (loginPassword + "\n") : null;
            Map<String, Object> extra = new HashMap<>(2, 1.0f);
            extra.put("queriedVia", loginAs.user());
            extra.put("selfAuthFailed", Boolean.TRUE);
            return runChageQuery(connection, cmd, input, extra);
        }

        /** 按用户名在候选链中查找 (链元素唯一按 username) */
        private FallbackExecutor findFallback(String username) {
            if (fallbacks == null) return null;
            for (FallbackExecutor fe : fallbacks) {
                if (fe.username().equals(username)) return fe;
            }
            return null;
        }

        @Override
        protected TaskResult doExecute(SshConnection connection) {
            // 主尝试: 目标账号查自己 (唯一不依赖特权的方式)
            String cmd = String.format(CHAGE_COMMAND_TEMPLATE, targetUsername);
            return runChageQuery(connection, cmd, null, Map.of());
        }

        /**
         * chage 查询公共路径: 探测时区 → exec → 退出码/解析检查 → 构造结果.
         * 主尝试与降级尝试共用; {@code extraData} 合并进成功 data (降级时填
         * queriedVia / selfAuthFailed, 主尝试传空).
         */
        private TaskResult runChageQuery(SshConnection connection, String cmd, String input,
                                         Map<String, Object> extraData) {
            // 1. 探测主机时区 (失败不阻断, 退化为 UTC)
            ZoneId hostZone = HostTimezoneProbe.detect(connection);

            // 2. 执行 chage -l
            SshConnection.CommandResult r;
            try {
                r = connection.exec(cmd, input, CHAGE_TIMEOUT_MS);
            } catch (Exception e) {
                log.warn("[getExpireTime] exec 异常 -> {} cmd={}", identity, cmd, e);
                FailureCategory cat = FailureCategory.classifyFromThrowable(e);
                return TaskResult.fail(identity, e.getMessage(), cat, accountId);
            }

            // chage exit != 0 → 命令本身失败 (用户不存在 / chage 未安装等)。
            // 按输出归类: 目标账号密码过期时 sshd 会拦截会话, stderr 带
            // "WARNING: Your password has expired..." 且 exit=1 → PASSWORD_EXPIRED (不再 UNKNOWN)
            if (!r.isSuccess()) {
                String reason = "exit=" + r.exitCode() + " stderr=" + r.stderr();
                log.debug("[getExpireTime] chage 退出码非 0 -> {} {}", identity, reason);
                FailureCategory cat = FailureCategory.classifyCommandOutput(r.stdout(), r.stderr());
                return TaskResult.fail(identity, reason, cat, accountId);
            }

            // 3. 解析 stdout (按主机时区换算 UTC)
            ParseResult pr = ChageOutputParser.parse(r.stdout(), hostZone);
            if (!pr.success()) {
                log.debug("[getExpireTime] 解析失败 -> {} reason={}", identity, pr.failureReason());
                return TaskResult.fail(identity,
                        "chage 输出解析失败: " + pr.failureReason(),
                        FailureCategory.UNKNOWN,
                        accountId);
            }

            // 解析成功: 构造 data map
            // 注意: Map.copyOf / Map.of 都不允许 null 值; never 时 expireTime=null, 需 omit 该 key
            // 用 HashMap 显式构造, 只放非 null 字段
            Map<String, Object> data = new HashMap<>(4 + extraData.size());
            data.put("neverExpire", pr.neverExpire());
            if (pr.expireTime() != null) {
                data.put("expireTime", pr.expireTime());
            }
            data.put("hostTimezone", hostZone.getId());
            data.putAll(extraData);

            return TaskResult.success(identity, data, accountId);
        }
    }
}
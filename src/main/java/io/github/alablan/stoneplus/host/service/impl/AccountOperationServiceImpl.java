package io.github.alablan.stoneplus.host.service.impl;

import io.github.alablan.stoneplus.auth.OperatorUtils;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.host.dto.account.ChangePasswordResolveRequest;
import io.github.alablan.stoneplus.host.dto.account.ChangePasswordResolveResponse;
import io.github.alablan.stoneplus.host.dto.account.ChangePasswordTarget;
import io.github.alablan.stoneplus.host.dto.account.CredentialStatus;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.ops.changepassword.ChangePasswordConfig;
import io.github.alablan.stoneplus.host.ops.changepassword.ChangePasswordOperation;
import io.github.alablan.stoneplus.host.ops.changepassword.ChangePasswordTargetResolver;
import io.github.alablan.stoneplus.host.ops.changepassword.PasswordPolicy;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshConfig;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshOperation;
import io.github.alablan.stoneplus.host.ops.getexpiretime.GetExpireTimeConfig;
import io.github.alablan.stoneplus.host.ops.getexpiretime.GetExpireTimeOperation;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryConfig;
import io.github.alablan.stoneplus.host.ops.resetexpiry.ResetExpiryOperation;
import io.github.alablan.stoneplus.host.service.HostCredentialService;
import io.github.alablan.stoneplus.host.service.IAccountOperationService;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.SshOperation;
import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import io.github.alablan.stoneplus.task.dto.TaskVO;
import io.github.alablan.stoneplus.task.enums.TaskTriggerReason;
import io.github.alablan.stoneplus.task.service.TaskService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * 账号 SSH 运维操作服务实现.
 * <p>
 * 入口只有两个方法: {@code submitCheck} 和 {@code submitExpire}, 都按"账号 ID 列表 / 主机状态过滤 / 触发原因"
 * 三元组构造操作配置, 再交由通用任务系统异步执行. 反压由 task worker、sshExecutor 和 Pipeline Semaphore 共同承担,
 * 不在业务层做硬性批量上限.
 * <p>
 * 操作名称直接来自对应的 {@link CheckSshOperation} / {@link GetExpireTimeOperation} bean,
 * 避免在业务层维护额外的名称映射; 主机信息由各 op 的 TargetResolver 按需反查.
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountOperationServiceImpl implements IAccountOperationService {

    private final IHostAccountService accountService;
    private final IHostService hostService;
    private final HostCredentialService credentialService;
    private final CheckSshOperation checkSshOp;
    private final GetExpireTimeOperation getExpireTimeOp;
    private final ResetExpiryOperation resetExpiryOp;
    private final ChangePasswordOperation changePasswordOp;
    private final TaskService taskService;
    private final StonePlusProperties properties;

    /** 派生 timeout_sec 的下限 — 小批量保持历史默认 5 分钟, 行为不变 */
    private static final int MIN_TIMEOUT_SEC = 300;
    /** 派生公式的安全余量 (收集串行写库 / GC / 调度抖动) */
    private static final long DERIVE_MARGIN_SEC = 60;
    /** TCP 预检每波预算: 两段式 3s(快筛) + 0.2s 间隔 + 10s(对齐 JSch 建连) ≈ 13.2s, 取 15s */
    private static final long PRECHECK_WAVE_BUDGET_SEC = 15;

    @Override
    public TaskVO submitCheck(List<String> accountIds, List<String> labelIds,
                              HostStatus hostStatusFilter, TaskTriggerReason reason) {
        return submitAccountOp(checkSshOp, accountIds, labelIds, hostStatusFilter, reason, this::buildCheckSshConfig);
    }

    @Override
    public TaskVO submitExpire(List<String> accountIds, List<String> labelIds,
                               HostStatus hostStatusFilter, TaskTriggerReason reason) {
        return submitAccountOp(getExpireTimeOp, accountIds, labelIds, hostStatusFilter, reason, this::buildGetExpireTimeConfig);
    }

    @Override
    public TaskVO submitResetExpiry(List<String> accountIds, List<String> labelIds,
                                    HostStatus hostStatusFilter, TaskTriggerReason reason) {
        // 单个操作时, 预校验目标账号所属主机是否有特权账号
        if (accountIds != null && accountIds.size() == 1
                && (labelIds == null || labelIds.isEmpty())) {
            validatePrivilegedAccountExists(accountIds.getFirst());
        }
        return submitAccountOp(resetExpiryOp, accountIds, labelIds, hostStatusFilter, reason, this::buildResetExpiryConfig);
    }

    // ============== changePassword (主机侧改密) ==============

    @Override
    public Map<String, String> normalizeAndValidatePasswords(List<ChangePasswordTarget> targets) {
        if (targets == null || targets.isEmpty()) {
            throw new BusinessException(ResultCode.CHANGE_PASSWORD_TARGET_EMPTY);
        }
        Map<String, String> plainByAccountId = new LinkedHashMap<>(targets.size(), 1.0f);
        for (ChangePasswordTarget t : targets) {
            String pwd = PasswordPolicy.normalize(t.newPassword());
            String invalid = PasswordPolicy.validate(pwd);
            if (invalid != null) {
                throw new BusinessException(ResultCode.CHANGE_PASSWORD_POLICY_INVALID,
                        t.accountId() + ": " + invalid);
            }
            // 同一账号重复提交: 显式拒绝而不是"后者覆盖前者" —— 两个值都可能是用户真实的意图,
            // 静默取一个会让"我明明设的是 X"变成一桩查不出来的悬案
            String duplicated = plainByAccountId.put(t.accountId(), pwd);
            if (duplicated != null) {
                throw new BusinessException(ResultCode.VALIDATION_ERROR,
                        "同一账号重复提交: " + t.accountId());
            }
        }
        return plainByAccountId;
    }

    @Override
    public TaskVO submitChangePassword(List<ChangePasswordTarget> targets, TaskTriggerReason reason) {
        // 1) 规整 + 策略校验 (三条入口共用, 见 normalizeAndValidatePasswords)
        Map<String, String> plainByAccountId = normalizeAndValidatePasswords(targets);

        // 2) 存在性 + DISABLED host 拦截 (复用其它账号 op 的显式 ID 校验链, 口径一致)
        List<HostAccount> accounts = validateAndResolveExplicitIds(
                targets.stream().map(ChangePasswordTarget::accountId).toList());

        // 3) 加密进 config —— 明文到此为止 (config_json 里只有密文, 见 SPEC §1.4)
        Map<String, String> cipherByAccountId = new LinkedHashMap<>(accounts.size(), 1.0f);
        for (HostAccount a : accounts) {
            cipherByAccountId.put(a.getId(), credentialService.encrypt(plainByAccountId.get(a.getId())));
        }

        return submitResolved(changePasswordOp, accounts, reason,
                acc -> buildChangePasswordConfig(acc, cipherByAccountId),
                OperatorUtils.currentUsername(), null);
    }

    @Override
    public ChangePasswordResolveResponse resolveChangePasswordTargets(ChangePasswordResolveRequest req) {
        List<String> explicitIds = req != null ? req.accountIds() : null;
        List<String> labelIds = req != null ? req.labelIds() : null;
        CredentialStatus status = req != null && req.credentialStatus() != null
                ? req.credentialStatus() : CredentialStatus.ALL;

        // 复用与提交完全相同的目标解析 (显式 ID ∪ 标签 ∪ 全集 + 存在性 + DISABLED 拦截),
        // 避免"预检说 10 台、实际提交 8 台"这种最难解释的不一致
        List<HostAccount> accounts = resolveTargets(explicitIds, labelIds, null).stream()
                .filter(a -> matchesCredentialStatus(a, status))
                .toList();

        // 无特权账号: 按主机分组判定 (选主算法同一份规则 —— 只看能否成为 executor, 与目标类型无关)
        Map<String, List<HostAccount>> byHost = new LinkedHashMap<>();
        for (HostAccount a : accounts) {
            byHost.computeIfAbsent(a.getHostId(), k -> new ArrayList<>()).add(a);
        }
        List<String> noPrivileged = new ArrayList<>();
        for (Map.Entry<String, List<HostAccount>> e : byHost.entrySet()) {
            boolean hasExecutor = ChangePasswordTargetResolver.hasPrivilegedExecutor(
                    accountService.listByHostId(e.getKey()));
            if (!hasExecutor) {
                e.getValue().forEach(a -> noPrivileged.add(a.getId()));
            }
        }

        return new ChangePasswordResolveResponse(
                accounts.size(),
                accounts.stream().map(HostAccount::getId).toList(),
                noPrivileged,
                deriveTimeoutSec(changePasswordOp, accounts),
                PasswordPolicy.describe());
    }

    /**
     * 凭据状态筛选 (内存判定).
     * <p>
     * 刻意不推到 SQL: 账号实体已经全字段在手, 而这条筛选只服务向导的快捷 chip (人工点一次),
     * 为它加一条聚合 SQL 是拿"索引维护 + 两处口径"换几毫秒.
     */
    private static boolean matchesCredentialStatus(HostAccount a, CredentialStatus status) {
        return switch (status) {
            case ALL -> true;
            case UNCHECKED -> a.getLastCheckResult() == null;                    // NULL 才是真"未校验"
            case OK -> a.getLastCheckResult() == CheckResult.SUCCESS;
            case PASSWORD_WRONG -> a.getLastCheckResult() == CheckResult.FAILED
                    && a.getLastCheckCategory() == FailureCategory.AUTH_FAIL;
            case PASSWORD_EXPIRED -> a.getLastCheckResult() == CheckResult.FAILED
                    && a.getLastCheckCategory() == FailureCategory.PASSWORD_EXPIRED;
        };
    }

    /**
     * 构造 {@link ChangePasswordConfig}: 只填 accountIds + 逐账号密码密文.
     * <p>
     * 执行身份 ({@code targetInfoByAccountId}) 与快速失败集合 ({@code noOperatorAccountIds}) 由
     * {@code ChangePasswordTargetResolver} 在 resolve 阶段填 —— 那里才有"同主机全部账号"的视图,
     * 也才是真正需要选 executor 的时刻.
     */
    private static ChangePasswordConfig buildChangePasswordConfig(List<HostAccount> accounts,
                                                                 Map<String, String> cipherByAccountId) {
        ChangePasswordConfig c = new ChangePasswordConfig();
        c.setAccountIds(accounts.stream().map(HostAccount::getId).toList());
        c.setNewPasswordCipherByAccountId(cipherByAccountId);
        return c;
    }

    // ============== 定时调度专用 ==============

    @Override
    public TaskVO submitCheckScheduled(List<HostAccount> targets, String scheduledTaskId, String operator) {
        return submitResolved(checkSshOp, targets, TaskTriggerReason.SCHEDULED_CRON,
                this::buildCheckSshConfig, operator, scheduledTaskId);
    }

    @Override
    public TaskVO submitExpireScheduled(List<HostAccount> targets, String scheduledTaskId, String operator) {
        return submitResolved(getExpireTimeOp, targets, TaskTriggerReason.SCHEDULED_CRON,
                this::buildGetExpireTimeConfig, operator, scheduledTaskId);
    }

    @Override
    public TaskVO submitResetExpiryScheduled(List<HostAccount> targets, String scheduledTaskId, String operator) {
        // 定时路径跳过单目标特权账号预校验 (对齐批量快速失败语义, Task 执行时 NO_PRIVILEGED_ACCOUNT 兜底)
        return submitResolved(resetExpiryOp, targets, TaskTriggerReason.SCHEDULED_CRON,
                this::buildResetExpiryConfig, operator, scheduledTaskId);
    }

    // ============== 私有实现 ==============

    /**
     * 共享的账号 op 提交逻辑.
     * <p>
     * 流程: 解析 accounts (显式 ID / 标签 / 全集) → 构造 config (caller 提供 builder) → 提交 task.
     * op 名字直接取自传入的 op bean.
     */
    private TaskVO submitAccountOp(SshOperation<?, ?> op,
                                   List<String> accountIds,
                                   List<String> labelIds,
                                   HostStatus hostStatusFilter,
                                   TaskTriggerReason reason,
                                   Function<List<HostAccount>, SshOperationConfig> configBuilder) {
        // 1) 解析 targets: 显式 ID 与标签取并集, 两者皆空走全集
        List<HostAccount> accounts = resolveTargets(accountIds, labelIds, hostStatusFilter);
        if (accounts.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "无可处理账号");
        }

        // 2-3) 构造 config + 提交 task (手动路径, scheduledTaskId=null, operator=当前登录用户)
        return submitResolved(op, accounts, reason, configBuilder, OperatorUtils.currentUsername(), null);
    }

    /**
     * 提交段 (手动 / 定时共用): 构造 config + 提交 task.
     * <p>
     * scheduledTaskId 非空 = 定时路径 (trigger_type=SCHEDULED, operator 由调度侧传入),
     * null = 手动路径 (trigger_type=MANUAL, operator=当前登录用户).
     */
    private TaskVO submitResolved(SshOperation<?, ?> op,
                                  List<HostAccount> accounts,
                                  TaskTriggerReason reason,
                                  Function<List<HostAccount>, SshOperationConfig> configBuilder,
                                  String operator,
                                  String scheduledTaskId) {
        // 构造 config (accountIds 模式, Resolver 内部按需反查 host)
        SshOperationConfig config = configBuilder.apply(accounts);

        // 派生任务级超时: 死线随目标规模伸缩 (旧实现裸奔默认 5 分钟, 653 账号必打穿).
        // 公式: ceil(主机数/并发)×预检波预算 + ceil(账号数/并发)×单目标硬上限 + 余量, 下限 300s.
        Integer timeoutSec = deriveTimeoutSec(op, accounts);

        // 提交 task (异步)
        List<String> accountIdList = accounts.stream().map(HostAccount::getId).toList();
        Map<String, Object> attrs = new LinkedHashMap<>(2, 1.0f);
        attrs.put("trigger", reason.code());
        attrs.put("accountIds", accountIdList);
        String taskId;
        if (scheduledTaskId != null) {
            taskId = taskService.submitScheduled(op.name(), config, operator, accounts.size(),
                    scheduledTaskId, attrs, timeoutSec).getId();
        } else {
            taskId = taskService.submitManual(op.name(), config, operator, accounts.size(),
                    attrs, timeoutSec).getId();
        }
        log.info("[{}] 提交 task: taskId={}, 账号数={}, reason={}, scheduledTaskId={}",
                op.name(), taskId, accounts.size(), reason, scheduledTaskId);
        return TaskVO.pending(taskId, accounts.size());
    }

    /**
     * 派生任务级超时 (秒).
     * <p>
     * 旧实现不设 timeout_sec, 任务死线 = OperationContext 默认 5 分钟, 与目标规模无关 —
     * 653 账号批量校验在不可达主机较多时必打穿, 出现"全局超时未开始"雪崩.
     * <p>
     * 新公式 (预算是安全网, 非运行时强制 — 运行时封顶由 JSch 自带超时承担):
     * <pre>
     * 预检阶段 = ceil(主机数 / 并发) × 15s         (两段式: 3s 快筛 + 10s 对齐 JSch 建连)
     * 认证阶段 = ceil(账号数 / 并发) × op 单目标硬上限   (SPI perItemBudgetMillis)
     * timeout  = max(300, 两阶段之和 + 60s 余量)
     * </pre>
     * 并发取 {@code stone-plus.ssh.thread-pool.core-size} (JDK 池语义: 队列不满不扩线程,
     * 实际并发 = core).
     */
    private Integer deriveTimeoutSec(SshOperation<?, ?> op, List<HostAccount> accounts) {
        int concurrency = Math.max(1, properties.getSsh().getThreadPool().getCoreSize());
        long hostCount = accounts.stream().map(HostAccount::getIp).distinct().count();
        long authWaves = (accounts.size() + concurrency - 1L) / concurrency;
        long probeWaves = (hostCount + concurrency - 1L) / concurrency;
        long itemBudgetSec = op.perItemBudgetMillis() / 1000;
        long derived = probeWaves * PRECHECK_WAVE_BUDGET_SEC
                + authWaves * itemBudgetSec
                + DERIVE_MARGIN_SEC;
        int timeoutSec = (int) Math.max(MIN_TIMEOUT_SEC, derived);
        log.info("[{}] 派生 timeout_sec: 账号={}, 主机={}, 并发={}, perItemBudget={}ms"
                        + " -> 预检 {}s + 认证 {}s + 余量 {}s = {}s (下限 {}s)",
                op.name(), accounts.size(), hostCount, concurrency, op.perItemBudgetMillis(),
                probeWaves * PRECHECK_WAVE_BUDGET_SEC, authWaves * itemBudgetSec,
                DERIVE_MARGIN_SEC, derived, MIN_TIMEOUT_SEC, timeoutSec);
        return timeoutSec;
    }

    /**
     * 目标解析四态 (显式 ID / 标签 / 两者并集 / 全集):
     * <ul>
     *   <li>两者皆空 → 全集 (resolveAllCheckable)</li>
     *   <li>否则 → 并集后统一走显式校验 (去重 + 存在性 + DISABLED host 拦截)</li>
     * </ul>
     * 标签无命中账号直接抛 400 (业务"无数据", 不等同于全集).
     */
    private List<HostAccount> resolveTargets(List<String> accountIds, List<String> labelIds,
                                             HostStatus hostStatusFilter) {
        boolean hasExplicit = accountIds != null && !accountIds.isEmpty();
        boolean hasLabels = labelIds != null && !labelIds.isEmpty();
        if (!hasExplicit && !hasLabels) {
            return resolveAllCheckable(hostStatusFilter);
        }
        List<String> merged = new ArrayList<>();
        if (hasExplicit) merged.addAll(accountIds);
        if (hasLabels) {
            List<String> byLabel = accountService.listAccountIdsByLabelIds(labelIds);
            if (byLabel.isEmpty()) {
                throw new BusinessException(ResultCode.VALIDATION_ERROR, "所选标签下无账号");
            }
            merged.addAll(byLabel);
        }
        return validateAndResolveExplicitIds(merged);
    }

    /**
     * 全集模式: 取所有"可检查"账号 (默认 UNVERIFIED+VERIFIED+FAILED, 排除 DISABLED).
     * <p>
     * filter 当前由 {@link io.github.alablan.stoneplus.host.service.impl.HostAccountServiceImpl#listAllCheckable}
     * 在内存二次过滤; 推到 SQL 的优化待后续按需引入.
     */
    private List<HostAccount> resolveAllCheckable(HostStatus hostStatusFilter) {
        return accountService.listAllCheckable(hostStatusFilter);
    }

    /**
     * 显式 ID 模式: 静默去重 → 拒绝空白全空 → 存在性 → DISABLED host 拦截.
     */
    private List<HostAccount> validateAndResolveExplicitIds(List<String> rawAccountIds) {
        // 1) dedup (保留首次顺序, 静默去重)
        List<String> deduped = rawAccountIds.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .toList();
        if (deduped.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "accountIds 不能全为空");
        }

        // 2) 存在性 (listByIds 静默忽略不存在的 ID, 必须显式反查)
        List<HostAccount> accounts = accountService.listByIds(deduped);
        if (accounts.size() != deduped.size()) {
            Set<String> existing = new HashSet<>(accounts.size());
            for (HostAccount a : accounts) existing.add(a.getId());
            List<String> missing = deduped.stream().filter(id -> !existing.contains(id)).toList();
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "账号不存在: " + missing);
        }

        // 3) DISABLED host 拦截 (状态机硬约束)
        rejectIfHostDisabled(accounts);
        return accounts;
    }

    /**
     * 任一账号所属 Host 为 {@link HostStatus#DISABLED} 时整次拒绝.
     */
    private void rejectIfHostDisabled(List<HostAccount> accounts) {
        Set<String> disabled = new HashSet<>();
        for (HostAccount acc : accounts) {
            Host host = hostService.getByIp(acc.getIp());
            if (host != null && host.getStatus() == HostStatus.DISABLED) {
                disabled.add(acc.getId());
            }
        }
        if (!disabled.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR,
                    "账号所属 Host 已禁用: " + disabled);
        }
    }

    /**
     * 由 accounts 构造 {@link CheckSshConfig} (accountIds 模式). Resolver 在 Worker 调度时按 accountIds 反查 host.sshPort.
     * <p>
     * wrapper 不预 build identities, 也不在这里调 hostService.getByIp, 避免 N 次冗余 DB 调用.
     */
    private CheckSshConfig buildCheckSshConfig(List<HostAccount> accounts) {
        CheckSshConfig c = new CheckSshConfig();
        c.setAccountIds(extractAccountIds(accounts));
        c.setAccountIdByIdentityKey(buildIdentityKeyMap(accounts));
        return c;
    }

    /**
     * 由 accounts 构造 {@link GetExpireTimeConfig} (accountIds 模式). 同 {@link #buildCheckSshConfig} 字段语义.
     */
    private GetExpireTimeConfig buildGetExpireTimeConfig(List<HostAccount> accounts) {
        GetExpireTimeConfig c = new GetExpireTimeConfig();
        c.setAccountIds(extractAccountIds(accounts));
        c.setAccountIdByIdentityKey(buildIdentityKeyMap(accounts));
        return c;
    }

    /**
     * 由 accounts 构造 {@link ResetExpiryConfig} (accountIds 模式).
     * <p>
     * 与 checkSsh/getExpireTime 不同, resetExpiry 的 identity 由 TargetResolver 根据账号类型决定
     * (ROOT/SUDO 自己给自己延期, NORMAL 找同 host 特权账号), 因此这里只填 accountIds,
     * accountIdByIdentityKey 由 Resolver 在 resolve 阶段填充.
     */
    private ResetExpiryConfig buildResetExpiryConfig(List<HostAccount> accounts) {
        ResetExpiryConfig c = new ResetExpiryConfig();
        c.setAccountIds(extractAccountIds(accounts));
        return c;
    }

    /** 抽账号 ID 列表 (顺序保留) */
    private static List<String> extractAccountIds(List<HostAccount> accounts) {
        return accounts.stream().map(HostAccount::getId).toList();
    }

    /**
     * 构造 identity → accountId 的映射. 当前 idByKey 是 identity self-mapping (Resolver 后续展开时改写),
     * 保留字段对 Resolver 是有用的副作用 (见 SPEC §12 “accountIdByIdentityKey 字段清理” 后续工作).
     */
    private static Map<String, String> buildIdentityKeyMap(List<HostAccount> accounts) {
        // LinkedHashMap 保留顺序, 方便排查时按 identities 顺序看 map
        Map<String, String> idByKey = new LinkedHashMap<>(accounts.size(), 1.0f);
        for (HostAccount a : accounts) {
            idByKey.put(a.getId(), a.getId());
        }
        return idByKey;
    }

    /**
     * 单个操作预校验: 目标账号所属主机是否有可用特权账号.
     * <p>
     * 规则:
     * <ul>
     *   <li>目标自身为 ROOT/SUDO_NOPASS/SUDO_PASS → 自己给自己延期, 通过</li>
     *   <li>目标为 NORMAL → 查同 host 下是否有 canSudo 账号, 无则拒绝</li>
     * </ul>
     */
    private void validatePrivilegedAccountExists(String accountId) {
        HostAccount target = accountService.getById(accountId);
        if (target == null) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "账号不存在: " + accountId);
        }
        // 目标自身可 sudo → 自己给自己延期
        if (target.getAccountType() != null && target.getAccountType().isCanSudo()) {
            return;
        }
        // NORMAL: 查同 host 下是否有特权账号
        List<HostAccount> allOnHost = accountService.listByHostId(target.getHostId());
        boolean hasPrivileged = allOnHost.stream()
                .anyMatch(a -> a.getAccountType() != null && a.getAccountType().isCanSudo());
        if (!hasPrivileged) {
            throw new BusinessException(ResultCode.BAD_REQUEST,
                    String.format("账号 %s@%s 所属主机无特权账号, 无法执行延期",
                            target.getUsername(), target.getIp()));
        }
    }
}

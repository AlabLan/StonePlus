package io.github.alablan.stoneplus.host.ops.checkssh;

import io.github.alablan.stoneplus.host.ops.AccountCheckItemWriter;
import io.github.alablan.stoneplus.host.service.HostCredentialService;
import io.github.alablan.stoneplus.ssh.core.AbstractSshTask;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * SSH 账号可用性检查 Operation.
 * <p>
 * 实际语义: 验证 (ip, username) 账号能否登录 - 不是机器网络是否通.
 * 每个账号的结果单独写回 {@code host_account.last_check_*}.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CheckSshOperation implements SshOperation<CheckSshConfig, OperationSummary> {

    private final HostCredentialService credentialService;
    /** 目标解析由 {@link AccountCheckTargetResolver} 负责, Operation 仅声明 SPI. */
    private final AccountCheckTargetResolver accountCheckTargetResolver;
    /**
     * 结果写库由 {@link CheckSshResultHandler} 负责, Operation 与 Task 只做 exec + 解析.
     * Resolver 用 {@code IHostAccountService} 构造 identity, Handler 用它写回 {@code last_check_*}.
     */
    private final CheckSshResultHandler checkSshResultHandler;
    /** 账号检查类 item 写入器 (checkSsh / getExpireTime 共用) */
    private final AccountCheckItemWriter accountCheckItemWriter;

    @Override
    public String name() {
        return "checkSsh";
    }

    @Override
    public String description() {
        return "验证一批账号能否 SSH 登录 (非网络连通性)";
    }

    @Override
    public Class<CheckSshConfig> configType() {
        return CheckSshConfig.class;
    }

    @Override
    public Class<OperationSummary> summaryType() {
        return OperationSummary.class;
    }

    @Override
    public TargetResolver<CheckSshConfig> targetResolver() {
        return accountCheckTargetResolver;
    }

    @Override
    public ResultHandler<CheckSshConfig> resultHandler() {
        return checkSshResultHandler;
    }

    /** 账号批量校验启用 TCP 预检: 不可达主机整组快速失败, 不烧 JSch 10s 连接超时. */
    @Override
    public boolean tcpPrecheck() {
        return true;
    }

    @SuppressWarnings("unchecked")
    @Override
    public TaskItemWriter<CheckSshConfig> itemWriter() {
        // AccountCheckItemWriter 接受 AccountSshConfig, CheckSshConfig 是其子类, 运行时安全
        return (TaskItemWriter<CheckSshConfig>) (TaskItemWriter<?>) accountCheckItemWriter;
    }

    @Override
    public SshTask createTask(HostIdentity identity, CheckSshConfig config) {
        // 从 config.accountIdByIdentityKey 零成本查 accountId (HashMap O(1)),
        // 由 AccountOperationServiceImpl.buildConfigForAccounts 在提交 task 前填好
        String accountId = null;
        if (config != null && config.getAccountIdByIdentityKey() != null) {
            accountId = config.getAccountIdByIdentityKey().get(identity.toString());
        }
        return new CheckSshTask(identity, accountId);
    }

    /**
     * CheckSsh 单台任务实现.
     * <p>
     * 职责单一: exec("echo OK") → 返回 TaskResult.success / fail (含 category, targetId).
     * 写库由 {@link CheckSshResultHandler} 完成, Pipeline 在 outcome 完成后调度.
     * <p>
     * 构造时收 accountId, doExecute 透传到 TaskResult, Worker 写入
     * {@code task_item.target_id} 用于反查.
     */
    static class CheckSshTask extends AbstractSshTask {
        private final HostIdentity identity;
        private final String accountId;

        CheckSshTask(HostIdentity identity, String accountId) {
            this.identity = identity;
            this.accountId = accountId;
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
        protected TaskResult doExecute(SshConnection connection) {
            try {
                SshConnection.CommandResult r = connection.exec("echo OK", null, 10_000);
                boolean ok = r.isSuccess() && r.stdout().contains("OK");
                if (ok) {
                    return TaskResult.success(identity, Map.of("stdout", r.stdout()), accountId);
                }
                // exit != 0: 按命令输出归类 (密码过期 → PASSWORD_EXPIRED, 认证/网络关键词等),
                // 兜底 UNKNOWN — 不再一律 UNKNOWN 把"密码过期"这种可运维结论埋掉
                FailureCategory cat = FailureCategory.classifyCommandOutput(r.stdout(), r.stderr());
                return TaskResult.fail(identity,
                        "exit=" + r.exitCode() + " stderr=" + r.stderr(), cat, accountId);
            } catch (Exception e) {
                FailureCategory cat = FailureCategory.classifyFromThrowable(e);
                return TaskResult.fail(identity, e.getMessage(), cat, accountId);
            }
        }
    }
}
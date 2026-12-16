package io.github.alablan.stoneplus.systemd.ops.restart;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.service.HostCredentialService;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.OperationSummary;
import io.github.alablan.stoneplus.ssh.core.ResultHandler;
import io.github.alablan.stoneplus.ssh.core.SshOperation;
import io.github.alablan.stoneplus.ssh.core.SshTask;
import io.github.alablan.stoneplus.ssh.core.TaskItemWriter;
import io.github.alablan.stoneplus.systemd.entity.SystemdChangeCode;
import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import io.github.alablan.stoneplus.systemd.mapper.SystemdServiceMapper;
import io.github.alablan.stoneplus.systemd.ops.SystemdActionTask;
import io.github.alablan.stoneplus.systemd.ops.SystemdOpItemWriter;
import io.github.alablan.stoneplus.systemd.ops.SystemdOpSupport;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdProber;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * systemd 服务纳管 restart op.
 * <p>
 * 执行 {@code systemctl restart <unit>} (阻塞到 job 完成), 之后 {@code systemctl show}
 * 短轮询收敛瞬态, 按最终 ActiveState 决定业务 code:
 * <ul>
 *     <li>active → RESTART_OK (→ RUNNING)</li>
 *     <li>inactive → RESTART_INACTIVE_UNEXPECTED (→ STOPPED)</li>
 *     <li>failed → RESTART_UNIT_FAILED (→ FAILED)</li>
 *     <li>仍瞬态 / 回查失败 → RESTART_TRANSIENT_TIMEOUT (→ TRANSIENT, 下次同步收敛)</li>
 * </ul>
 * 命令级失败与门禁拒绝走 {@code TaskResult.fail} → onFailure 仅 log, 主表业务态不动.
 *
 * <h2>门禁 (提交 + task 内二次防御)</h2>
 * 仅 not-found·masked (30_096) / NORMAL 账号 (30_093) — 重启运行中服务是常态不拒状态;
 * TRANSIENT 中放行 (重启正是收敛瞬态的手段). 可挂调度 (定时重启).
 *
 * @author Yanglf
 */
@Component
@RequiredArgsConstructor
public class SystemdRestartOperation implements SshOperation<SystemdRestartConfig, OperationSummary> {

    /** 结果 code 四元组: active / inactive / failed / 未收敛 (restart 与 start 同语义, 但 TRANSIENT 放行) */
    public static final SystemdOpSupport.OperationCodes CODES = new SystemdOpSupport.OperationCodes(
            SystemdChangeCode.RESTART_OK,
            SystemdChangeCode.RESTART_INACTIVE_UNEXPECTED,
            SystemdChangeCode.RESTART_UNIT_FAILED,
            SystemdChangeCode.RESTART_TRANSIENT_TIMEOUT);

    /** 二次门禁开关: [拒 RUNNING, 拒 STOPPED, 放行 TRANSIENT] */
    private static final boolean[] GATE_FLAGS = {false, false, true};

    private final SystemdRestartTargetResolver targetResolver;
    private final SystemdRestartResultHandler resultHandler;
    private final SystemdOpItemWriter systemdOpItemWriter;
    private final SystemdServiceMapper systemdServiceMapper;
    private final HostAccountMapper accountMapper;
    private final HostCredentialService credentialService;
    private final SystemdProber prober;

    @Override
    public String name() {
        return "systemdRestart";
    }

    @Override
    public String description() {
        return "systemd 服务重启 (systemctl restart + 状态回查, 可定时)";
    }

    @Override
    public Class<SystemdRestartConfig> configType() {
        return SystemdRestartConfig.class;
    }

    @Override
    public Class<OperationSummary> summaryType() {
        return OperationSummary.class;
    }

    @Override
    public SystemdRestartTargetResolver targetResolver() {
        return targetResolver;
    }

    @Override
    public ResultHandler<SystemdRestartConfig> resultHandler() {
        return resultHandler;
    }

    @SuppressWarnings("unchecked")
    @Override
    public TaskItemWriter<SystemdRestartConfig> itemWriter() {
        // 四个 systemd op 共用 SystemdOpItemWriter (泛型擦除到基类)
        return (TaskItemWriter<SystemdRestartConfig>) (TaskItemWriter<?>) systemdOpItemWriter;
    }

    @Override
    public SshTask createTask(HostIdentity identity, SystemdRestartConfig config) {
        SystemdService service = systemdServiceMapper.selectById(config.getServiceId());
        if (service == null) {
            throw new IllegalStateException("systemd_service 不存在: " + config.getServiceId());
        }
        HostAccount account = accountMapper.selectById(service.getAccountId());
        if (account == null) {
            throw new IllegalStateException("host_account 不存在: " + service.getAccountId());
        }
        String sudoPassword = account.getAccountType() == AccountType.SUDO_PASS
                ? credentialService.getDecryptedPassword(account.getIp(), account.getUsername())
                : null;
        return new SystemdActionTask(identity, config.getServiceId(), "restart",
                account.getAccountType(), sudoPassword, systemdServiceMapper, prober,
                CODES, GATE_FLAGS);
    }
}

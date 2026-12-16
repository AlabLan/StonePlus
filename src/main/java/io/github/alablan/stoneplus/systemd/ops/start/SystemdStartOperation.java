package io.github.alablan.stoneplus.systemd.ops.start;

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
 * systemd 服务纳管 start op.
 * <p>
 * 执行 {@code systemctl start <unit>} (阻塞到 job 完成), 之后 {@code systemctl show}
 * 短轮询收敛瞬态, 按最终 ActiveState 决定业务 code:
 * <ul>
 *     <li>active → START_OK (→ RUNNING)</li>
 *     <li>inactive → START_INACTIVE_UNEXPECTED (→ STOPPED; 命令 exit 0 但服务没起来)</li>
 *     <li>failed → START_UNIT_FAILED (→ FAILED; unit 启动即崩)</li>
 *     <li>仍瞬态 / 回查失败 → START_TRANSIENT_TIMEOUT (→ TRANSIENT, 下次同步收敛)</li>
 * </ul>
 * 命令级失败 (exit != 0 / sudo 认证失败) 与门禁拒绝走 {@code TaskResult.fail} →
 * onFailure 仅 log, 主表业务态不动 (等下次同步自愈).
 *
 * <h2>门禁 (提交 + task 内二次防御)</h2>
 * RUNNING (30_094) / TRANSIENT (30_098) / not-found·masked (30_096) / NORMAL 账号 (30_093).
 *
 * @author Yanglf
 */
@Component
@RequiredArgsConstructor
public class SystemdStartOperation implements SshOperation<SystemdStartConfig, OperationSummary> {

    /** 结果 code 四元组: active / inactive / failed / 未收敛 (按最终 systemctl show 回查的 ActiveState 分派) */
    public static final SystemdOpSupport.OperationCodes CODES = new SystemdOpSupport.OperationCodes(
            SystemdChangeCode.START_OK,
            SystemdChangeCode.START_INACTIVE_UNEXPECTED,
            SystemdChangeCode.START_UNIT_FAILED,
            SystemdChangeCode.START_TRANSIENT_TIMEOUT);

    /** 二次门禁开关: [拒 RUNNING, 拒 STOPPED, 放行 TRANSIENT] */
    private static final boolean[] GATE_FLAGS = {true, false, false};

    private final SystemdStartTargetResolver targetResolver;
    private final SystemdStartResultHandler resultHandler;
    private final SystemdOpItemWriter systemdOpItemWriter;
    private final SystemdServiceMapper systemdServiceMapper;
    private final HostAccountMapper accountMapper;
    private final HostCredentialService credentialService;
    private final SystemdProber prober;

    @Override
    public String name() {
        return "systemdStart";
    }

    @Override
    public String description() {
        return "systemd 服务启动 (systemctl start + 状态回查)";
    }

    @Override
    public Class<SystemdStartConfig> configType() {
        return SystemdStartConfig.class;
    }

    @Override
    public Class<OperationSummary> summaryType() {
        return OperationSummary.class;
    }

    @Override
    public SystemdStartTargetResolver targetResolver() {
        return targetResolver;
    }

    @Override
    public ResultHandler<SystemdStartConfig> resultHandler() {
        return resultHandler;
    }

    @SuppressWarnings("unchecked")
    @Override
    public TaskItemWriter<SystemdStartConfig> itemWriter() {
        // 四个 systemd op 共用 SystemdOpItemWriter (泛型擦除到基类)
        return (TaskItemWriter<SystemdStartConfig>) (TaskItemWriter<?>) systemdOpItemWriter;
    }

    @Override
    public SshTask createTask(HostIdentity identity, SystemdStartConfig config) {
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
        return new SystemdActionTask(identity, config.getServiceId(), "start",
                account.getAccountType(), sudoPassword, systemdServiceMapper, prober,
                CODES, GATE_FLAGS);
    }
}

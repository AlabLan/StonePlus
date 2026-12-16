package io.github.alablan.stoneplus.systemd.ops;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.ssh.core.AbstractSshTask;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import io.github.alablan.stoneplus.systemd.mapper.SystemdServiceMapper;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdProber;
import lombok.extern.slf4j.Slf4j;

/**
 * systemd 变更操作 (start / stop / restart) 共用单台任务.
 * <p>
 * 三个 op 的差异仅三点, 全部构造期注入:
 * <ul>
 *     <li>{@code action} — systemctl 子命令</li>
 *     <li>{@code codes} — 结果 code 四元组 (见 {@link SystemdOpSupport.OperationCodes})</li>
 *     <li>{@code gateFlags} — 二次门禁开关 [rejectRunning, rejectStopped, allowTransient]</li>
 * </ul>
 * 执行骨架: 重查记录 (防御并发删除/改态) → 二次门禁 → {@link SystemdOpSupport#executeAction}.
 * <p>
 * 暴露 public 以便单元测试直接构造 (绕过 Operation.createTask 的 credentialService 调用).
 *
 * @author Yanglf
 */
@Slf4j
public class SystemdActionTask extends AbstractSshTask {

    private final HostIdentity identity;
    private final String serviceId;
    private final String action;
    private final AccountType accountType;
    private final String sudoPassword;
    private final SystemdServiceMapper systemdServiceMapper;
    private final SystemdProber prober;
    private final SystemdOpSupport.OperationCodes codes;
    private final boolean[] gateFlags;

    public SystemdActionTask(HostIdentity identity, String serviceId, String action,
                             AccountType accountType, String sudoPassword,
                             SystemdServiceMapper systemdServiceMapper, SystemdProber prober,
                             SystemdOpSupport.OperationCodes codes, boolean[] gateFlags) {
        this.identity = identity;
        this.serviceId = serviceId;
        this.action = action;
        this.accountType = accountType;
        this.sudoPassword = sudoPassword;
        this.systemdServiceMapper = systemdServiceMapper;
        this.prober = prober;
        this.codes = codes;
        this.gateFlags = gateFlags;
    }

    @Override
    public HostIdentity identity() {
        return identity;
    }

    @Override
    public String targetId() {
        return serviceId;
    }

    @Override
    protected TaskResult doExecute(SshConnection connection) {
        // 二次防御: 提交后到执行前记录可能被删 / 业务态被并发改
        SystemdService service = systemdServiceMapper.selectById(serviceId);
        if (service == null) {
            return TaskResult.fail(identity, "systemd 纳管记录已被删除: " + serviceId,
                    FailureCategory.UNKNOWN, serviceId);
        }
        TaskResult rejected = SystemdOpSupport.checkCommonGates(identity, service, accountType,
                action, gateFlags[0], gateFlags[1], gateFlags[2]);
        if (rejected != null) {
            log.info("[systemd {}] 二次门禁拒绝: {} reason={}", action, serviceId,
                    rejected.failureReason());
            return rejected;
        }
        return SystemdOpSupport.executeAction(connection, identity, service, accountType,
                sudoPassword, action, prober, codes);
    }
}

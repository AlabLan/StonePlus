package io.github.alablan.stoneplus.systemd.ops.statussync;

import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.ssh.core.AbstractSshTask;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.OperationSummary;
import io.github.alablan.stoneplus.ssh.core.ResolvedTarget;
import io.github.alablan.stoneplus.ssh.core.ResultHandler;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.SshOperation;
import io.github.alablan.stoneplus.ssh.core.SshTask;
import io.github.alablan.stoneplus.ssh.core.TaskItemWriter;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import io.github.alablan.stoneplus.systemd.entity.SystemdChangeCode;
import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import io.github.alablan.stoneplus.systemd.mapper.SystemdServiceMapper;
import io.github.alablan.stoneplus.systemd.ops.SystemdOpItemWriter;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdProber;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdUnitSnapshot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * systemd 服务纳管状态同步 op.
 * <p>
 * 执行 {@code systemctl show -p ...} (永远无 sudo — show 无需特权, NORMAL 账号可执行),
 * 解析为 {@link SystemdUnitSnapshot} 后 ResultHandler 走 {@code applySnapshot} 全量刷新.
 * <p>
 * 可挂调度 (定时同步是状态收敛的主手段); 探测失败不改业务态, 等下次同步自愈.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SystemdStatusSyncOperation implements SshOperation<SystemdStatusSyncConfig, OperationSummary> {

    private final SystemdStatusSyncTargetResolver targetResolver;
    private final SystemdStatusSyncResultHandler resultHandler;
    private final SystemdOpItemWriter systemdOpItemWriter;
    private final SystemdServiceMapper systemdServiceMapper;
    private final HostAccountMapper accountMapper;
    private final SystemdProber prober;

    @Override
    public String name() {
        return "systemdStatusSync";
    }

    @Override
    public String description() {
        return "systemd 服务状态同步 (systemctl show 全量刷新, 可定时)";
    }

    @Override
    public Class<SystemdStatusSyncConfig> configType() {
        return SystemdStatusSyncConfig.class;
    }

    @Override
    public Class<OperationSummary> summaryType() {
        return OperationSummary.class;
    }

    @Override
    public SystemdStatusSyncTargetResolver targetResolver() {
        return targetResolver;
    }

    @Override
    public ResultHandler<SystemdStatusSyncConfig> resultHandler() {
        return resultHandler;
    }

    @SuppressWarnings("unchecked")
    @Override
    public TaskItemWriter<SystemdStatusSyncConfig> itemWriter() {
        // 四个 systemd op 共用 SystemdOpItemWriter (泛型擦除到基类)
        return (TaskItemWriter<SystemdStatusSyncConfig>) (TaskItemWriter<?>) systemdOpItemWriter;
    }

    @Override
    public SshTask createTask(HostIdentity identity, SystemdStatusSyncConfig config) {
        // 旧单值路径 (兼容存量 config_json + 单测构造)
        return createTaskForService(identity, config.getServiceId());
    }

    @Override
    public SshTask createTask(ResolvedTarget target, SystemdStatusSyncConfig config) {
        // 批量路径: serviceId 优先从 target.targetId() 取 (批量 Resolver 注入);
        // 兜底 config.getServiceId() (旧单值路径经 resolveTargets 默认包装产生 null targetId 时)
        String serviceId = target.targetId() != null ? target.targetId() : config.getServiceId();
        return createTaskForService(target.identity(), serviceId);
    }

    private SshTask createTaskForService(HostIdentity identity, String serviceId) {
        if (serviceId == null) {
            throw new IllegalStateException("systemdStatusSync serviceId 为空 (批量路径 targetId 缺失且 config 无单值)");
        }
        SystemdService service = systemdServiceMapper.selectById(serviceId);
        if (service == null) {
            throw new IllegalStateException("systemd_service 不存在: " + serviceId);
        }
        HostAccount account = accountMapper.selectById(service.getAccountId());
        if (account == null) {
            throw new IllegalStateException("host_account 不存在: " + service.getAccountId());
        }
        return new SystemdStatusSyncTask(identity, serviceId,
                service.getUnitName(), prober);
    }

    /**
     * statusSync 单台任务 — 纯探测, 无变更命令, 无门禁.
     * <p>
     * 暴露 public 以便单元测试直接构造.
     */
    @Slf4j
    public static class SystemdStatusSyncTask extends AbstractSshTask {

        private final HostIdentity identity;
        private final String serviceId;
        private final String unitName;
        private final SystemdProber prober;

        public SystemdStatusSyncTask(HostIdentity identity, String serviceId,
                                     String unitName, SystemdProber prober) {
            this.identity = identity;
            this.serviceId = serviceId;
            this.unitName = unitName;
            this.prober = prober;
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
            try {
                SystemdUnitSnapshot snapshot = prober.probe(connection, unitName);
                Map<String, Object> data = new HashMap<>(2, 1.0f);
                data.put("code", SystemdChangeCode.SYNC_OK.name());
                data.put("snapshot", snapshot);
                return TaskResult.success(identity, data, serviceId);
            } catch (SystemdProber.SystemdProbeException e) {
                // 非 systemd 主机 (exit 127) / systemctl 报错: 不改业务态
                log.warn("[systemdStatusSync] 探测失败: {} {}", identity, e.getMessage());
                return TaskResult.fail(identity, e.getMessage(),
                        FailureCategory.COMMAND_FAILED, serviceId);
            } catch (Exception e) {
                log.warn("[systemdStatusSync] 探测异常: {}", identity, e);
                return TaskResult.fail(identity, "探测异常: " + e.getMessage(),
                        FailureCategory.classifyFromThrowable(e), serviceId);
            }
        }
    }
}

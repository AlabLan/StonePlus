package io.github.alablan.stoneplus.systemd.ops.restart;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.TargetResolver;
import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import io.github.alablan.stoneplus.systemd.mapper.SystemdServiceMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;

/**
 * systemd restart op 目标解析.
 * <p>
 * 单实体单任务: config.serviceId → systemd_service → hostId + accountId → HostIdentity.
 * 不存在 → 抛 {@link ResultCode#SYSTEMD_SERVICE_NOT_FOUND}.
 *
 * @author Yanglf
 */
@Component
@RequiredArgsConstructor
public class SystemdRestartTargetResolver implements TargetResolver<SystemdRestartConfig> {

    private final SystemdServiceMapper systemdServiceMapper;
    private final HostMapper hostMapper;
    private final HostAccountMapper accountMapper;

    @Override
    public List<HostIdentity> resolve(SystemdRestartConfig config) {
        SystemdService service = systemdServiceMapper.selectById(config.getServiceId());
        if (service == null) {
            throw new BusinessException(ResultCode.SYSTEMD_SERVICE_NOT_FOUND);
        }
        Host host = hostMapper.selectById(service.getHostId());
        if (host == null) {
            throw new BusinessException(ResultCode.HOST_NOT_FOUND);
        }
        HostAccount account = accountMapper.selectById(service.getAccountId());
        if (account == null) {
            throw new BusinessException(ResultCode.HOST_ACCOUNT_NOT_FOUND);
        }

        Integer sshPort = host.getSshPort() != null ? host.getSshPort() : 22;
        return Collections.singletonList(new HostIdentity(
                account.getIp(), account.getUsername(), sshPort));
    }
}

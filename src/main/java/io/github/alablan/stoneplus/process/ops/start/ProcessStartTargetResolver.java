package io.github.alablan.stoneplus.process.ops.start;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.TargetResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;

/**
 * 进程纳管 start op 目标解析.
 * <p>
 * 单台单任务: config.processId → process_managed → hostId + accountId → HostIdentity.
 * 不存在 → 抛 {@link ResultCode#PROCESS_MANAGED_NOT_FOUND}.
 *
 * @author Yanglf
 */
@Component
@RequiredArgsConstructor
public class ProcessStartTargetResolver implements TargetResolver<ProcessStartConfig> {

    private final ProcessManagedMapper processMapper;
    private final HostMapper hostMapper;
    private final HostAccountMapper accountMapper;

    @Override
    public List<HostIdentity> resolve(ProcessStartConfig config) {
        String processId = config.getProcessId();
        ProcessManaged process = processMapper.selectById(processId);
        if (process == null) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_NOT_FOUND);
        }
        Host host = hostMapper.selectById(process.getHostId());
        if (host == null) {
            throw new BusinessException(ResultCode.HOST_NOT_FOUND);
        }
        HostAccount account = accountMapper.selectById(process.getAccountId());
        if (account == null) {
            throw new BusinessException(ResultCode.HOST_ACCOUNT_NOT_FOUND);
        }

        Integer sshPort = host.getSshPort() != null ? host.getSshPort() : 22;
        return Collections.singletonList(new HostIdentity(
                account.getIp(), account.getUsername(), sshPort));
    }
}
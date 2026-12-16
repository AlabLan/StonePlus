package io.github.alablan.stoneplus.process.ops.healthcheck;

import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.ResolvedTarget;
import io.github.alablan.stoneplus.ssh.core.TargetResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 进程纳管探活 op 目标解析 — 批量签名实现 (2026-09-08 探活批量化改造).
 * <p>
 * 与 {@link io.github.alablan.stoneplus.systemd.ops.statussync.SystemdStatusSyncTargetResolver}
 * 同构: 批量查 process_managed + 缓存 host/account; 每纳管一个 ResolvedTarget
 * (identity + processId); 同主机多纳管 identity 重复 targetId 不同, Pipeline 各自一条
 * future 一条连接. 关联 host/account 已删的纳管跳过, 不抛异常.
 * <p>
 * 旧单值路径 ({@link #resolve}) 仅供存量 config_json 反序列化 + 单测构造.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessHealthCheckTargetResolver implements TargetResolver<ProcessHealthCheckConfig> {

    private final ProcessManagedMapper processMapper;
    private final HostMapper hostMapper;
    private final HostAccountMapper accountMapper;

    @Override
    public List<HostIdentity> resolve(ProcessHealthCheckConfig config) {
        String processId = config.getProcessId();
        if (processId == null) {
            return Collections.emptyList();
        }
        return Collections.singletonList(resolveOne(processId));
    }

    @Override
    public List<ResolvedTarget> resolveTargets(ProcessHealthCheckConfig config) {
        List<String> ids = config.getProcessIds();
        if (ids == null || ids.isEmpty()) {
            String single = config.getProcessId();
            if (single == null) {
                return List.of();
            }
            return Collections.singletonList(new ResolvedTarget(resolveOne(single), single));
        }

        List<ProcessManaged> processes = processMapper.selectBatchIds(ids);
        if (processes.isEmpty()) {
            log.warn("[processHealthCheck] 批量解析: 全部纳管已删, 跳过: ids={}", ids);
            return List.of();
        }

        Map<String, Host> hostCache = new HashMap<>();
        Map<String, HostAccount> accountCache = new HashMap<>();
        List<ResolvedTarget> out = new ArrayList<>(processes.size());
        int dropped = 0;
        for (ProcessManaged pm : processes) {
            Host host = hostCache.computeIfAbsent(pm.getHostId(), hostMapper::selectById);
            HostAccount account = accountCache.computeIfAbsent(pm.getAccountId(), accountMapper::selectById);
            if (host == null || account == null) {
                dropped++;
                continue;
            }
            Integer sshPort = host.getSshPort() != null ? host.getSshPort() : 22;
            HostIdentity identity = new HostIdentity(account.getIp(), account.getUsername(), sshPort);
            out.add(new ResolvedTarget(identity, pm.getId()));
        }
        if (dropped > 0) {
            log.warn("[processHealthCheck] 批量解析: 跳过 {} 个关联已删的纳管", dropped);
        }
        return out;
    }

    private HostIdentity resolveOne(String processId) {
        ProcessManaged process = processMapper.selectById(processId);
        if (process == null) {
            throw new io.github.alablan.stoneplus.common.exception.BusinessException(
                    io.github.alablan.stoneplus.common.response.ResultCode.PROCESS_MANAGED_NOT_FOUND);
        }
        Host host = hostMapper.selectById(process.getHostId());
        Objects.requireNonNull(host, "host 不存在: " + process.getHostId());
        HostAccount account = accountMapper.selectById(process.getAccountId());
        Objects.requireNonNull(account, "account 不存在: " + process.getAccountId());
        Integer sshPort = host.getSshPort() != null ? host.getSshPort() : 22;
        return new HostIdentity(account.getIp(), account.getUsername(), sshPort);
    }
}

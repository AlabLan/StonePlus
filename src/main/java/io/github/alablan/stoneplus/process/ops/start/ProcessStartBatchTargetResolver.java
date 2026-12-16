package io.github.alablan.stoneplus.process.ops.start;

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

/**
 * 进程纳管批量启动 op 目标解析 — 与探活批量 Resolver 同构 (2026-10-27).
 * <p>
 * 批量查 process_managed + 缓存 host/account; 每纳管一个
 * {@link ResolvedTarget} (identity + processId); 同主机多纳管 identity 重复
 * targetId 不同, Pipeline 各自一条 future 一条连接. 关联 host/account 已删的
 * 纳管跳过不抛异常 (宽容解析 — 提交侧已校验存在性, 此处兜提交后级联删除).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessStartBatchTargetResolver implements TargetResolver<ProcessStartBatchConfig> {

    private final ProcessManagedMapper processMapper;
    private final HostMapper hostMapper;
    private final HostAccountMapper accountMapper;

    @Override
    public List<HostIdentity> resolve(ProcessStartBatchConfig config) {
        // 批量 op 只走 resolveTargets; 本方法仅为接口完整性 (防御兜底)
        List<String> ids = config.getProcessIds();
        if (ids == null || ids.isEmpty()) {
            return Collections.emptyList();
        }
        List<HostIdentity> out = new ArrayList<>(ids.size());
        for (String id : ids) {
            HostIdentity identity = resolveOne(id);
            if (identity != null) {
                out.add(identity);
            }
        }
        return out;
    }

    @Override
    public List<ResolvedTarget> resolveTargets(ProcessStartBatchConfig config) {
        List<String> ids = config.getProcessIds();
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<ProcessManaged> processes = processMapper.selectBatchIds(ids);
        if (processes.isEmpty()) {
            log.warn("[processStartBatch] 批量解析: 全部纳管已删, 跳过: ids={}", ids);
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
            out.add(new ResolvedTarget(
                    new HostIdentity(account.getIp(), account.getUsername(), sshPort), pm.getId()));
        }
        if (dropped > 0) {
            log.warn("[processStartBatch] 批量解析: 跳过 {} 个关联已删的纳管", dropped);
        }
        return out;
    }

    private HostIdentity resolveOne(String processId) {
        ProcessManaged process = processMapper.selectById(processId);
        if (process == null) {
            return null;
        }
        Host host = hostMapper.selectById(process.getHostId());
        HostAccount account = accountMapper.selectById(process.getAccountId());
        if (host == null || account == null) {
            return null;
        }
        Integer sshPort = host.getSshPort() != null ? host.getSshPort() : 22;
        return new HostIdentity(account.getIp(), account.getUsername(), sshPort);
    }
}

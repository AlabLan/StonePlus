package io.github.alablan.stoneplus.systemd.ops.statussync;

import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.ResolvedTarget;
import io.github.alablan.stoneplus.ssh.core.TargetResolver;
import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import io.github.alablan.stoneplus.systemd.mapper.SystemdServiceMapper;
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
 * systemd statussync op 目标解析 — 批量签名实现 (2026-09-08 探活批量化改造).
 * <p>
 * <b>批量路径</b> ({@link SystemdStatusSyncConfig#getServiceIds()} 非空):
 * <ul>
 *     <li>批量查 systemd_service + 关联 host / account (缓存避免 N 次 DB 往返);</li>
 *     <li>每纳管产出独立 {@link ResolvedTarget} (identity + serviceId), 同主机多 unit
 *         的 ResolvedTarget identity 相同但 targetId 不同, Pipeline 各自一条 future 一条连接;</li>
 *     <li>宽容解析: 已删的纳管 (selectByIds 查不到) 跳过, 不抛异常.</li>
 * </ul>
 * <p>
 * <b>旧单值路径</b> (config 仅持 serviceId, 兼容存量 config_json): 委托原 {@link #resolve}
 * 抛 SYSTEMD_SERVICE_NOT_FOUND 的语义, 让 PENDING 状态的存量 task 失败可见而非静默.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SystemdStatusSyncTargetResolver implements TargetResolver<SystemdStatusSyncConfig> {

    private final SystemdServiceMapper systemdServiceMapper;
    private final HostMapper hostMapper;
    private final HostAccountMapper accountMapper;

    @Override
    public List<HostIdentity> resolve(SystemdStatusSyncConfig config) {
        // 旧单值路径: 仅供存量 config_json 反序列化 / 单测构造, 不抛批量异常.
        String serviceId = config.getServiceId();
        if (serviceId == null) {
            return Collections.emptyList();
        }
        return Collections.singletonList(resolveOne(serviceId));
    }

    @Override
    public List<ResolvedTarget> resolveTargets(SystemdStatusSyncConfig config) {
        List<String> ids = config.getServiceIds();
        if (ids == null || ids.isEmpty()) {
            // 旧单值路径: 包装为单元素 ResolvedTarget (targetId=serviceId), 与批量同语义
            String single = config.getServiceId();
            if (single == null) {
                return List.of();
            }
            return Collections.singletonList(new ResolvedTarget(resolveOne(single), single));
        }

        // 批量查 systemd_service (selectBatchIds, 已删的会被 MyBatis-Plus 过滤掉)
        List<SystemdService> services = systemdServiceMapper.selectBatchIds(ids);
        if (services.isEmpty()) {
            log.warn("[systemdStatusSync] 批量解析: 全部纳管已删, 跳过: ids={}", ids);
            return List.of();
        }

        // 缓存 host / account, 同主机 N 个 unit 只查一次
        Map<String, Host> hostCache = new HashMap<>();
        Map<String, HostAccount> accountCache = new HashMap<>();
        List<ResolvedTarget> out = new ArrayList<>(services.size());
        int dropped = 0;
        for (SystemdService svc : services) {
            Host host = hostCache.computeIfAbsent(svc.getHostId(), hostMapper::selectById);
            HostAccount account = accountCache.computeIfAbsent(svc.getAccountId(), accountMapper::selectById);
            if (host == null || account == null) {
                // 关联 host / account 已删 — 跳过 (避免一个删除拖垮整批, 与调度侧宽容解析一致)
                dropped++;
                continue;
            }
            Integer sshPort = host.getSshPort() != null ? host.getSshPort() : 22;
            HostIdentity identity = new HostIdentity(account.getIp(), account.getUsername(), sshPort);
            out.add(new ResolvedTarget(identity, svc.getId()));
        }
        if (dropped > 0) {
            log.warn("[systemdStatusSync] 批量解析: 跳过 {} 个关联已删的纳管", dropped);
        }
        return out;
    }

    private HostIdentity resolveOne(String serviceId) {
        SystemdService service = systemdServiceMapper.selectById(serviceId);
        if (service == null) {
            throw new io.github.alablan.stoneplus.common.exception.BusinessException(
                    io.github.alablan.stoneplus.common.response.ResultCode.SYSTEMD_SERVICE_NOT_FOUND);
        }
        Host host = hostMapper.selectById(service.getHostId());
        Objects.requireNonNull(host, "host 不存在: " + service.getHostId());
        HostAccount account = accountMapper.selectById(service.getAccountId());
        Objects.requireNonNull(account, "account 不存在: " + service.getAccountId());
        Integer sshPort = host.getSshPort() != null ? host.getSshPort() : 22;
        return new HostIdentity(account.getIp(), account.getUsername(), sshPort);
    }
}

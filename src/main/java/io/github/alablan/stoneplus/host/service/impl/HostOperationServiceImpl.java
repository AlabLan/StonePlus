package io.github.alablan.stoneplus.host.service.impl;

import io.github.alablan.stoneplus.auth.OperatorUtils;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.ops.collecthostinfo.CollectHostInfoConfig;
import io.github.alablan.stoneplus.host.ops.collecthostinfo.CollectHostInfoOperation;
import io.github.alablan.stoneplus.host.service.IHostOperationService;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.task.dto.TaskVO;
import io.github.alablan.stoneplus.task.enums.TaskTriggerReason;
import io.github.alablan.stoneplus.task.service.TaskService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 主机运维操作服务实现.
 * <p>
 * 仅暴露 {@code submitCollect} 异步入口, 全部委托通用任务系统调度. 反压由 task worker 池、sshExecutor
 * 和 Pipeline Semaphore 共同承担.
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HostOperationServiceImpl implements IHostOperationService {

    private final IHostService hostService;
    private final CollectHostInfoOperation collectHostInfoOp;
    private final TaskService taskService;

    @Override
    public TaskVO submitCollect(List<String> hostIds, List<String> labelIds, String overrideAccountId,
                                HostStatus hostStatusFilter, TaskTriggerReason reason) {
        // 1) 解析 targets: 显式 ID 与标签取并集, 两者皆空走全集
        List<Host> hosts = resolveTargets(hostIds, labelIds, hostStatusFilter);
        if (hosts.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "无可处理主机");
        }

        // 2) 构造 config
        CollectHostInfoConfig config = buildCollectConfig(hosts, overrideAccountId, hostStatusFilter);

        // 3) 提交 task (异步)
        Map<String, Object> attrs = new java.util.LinkedHashMap<>(2, 1.0f);
        attrs.put("trigger", reason.code());
        attrs.put("hostIds", hosts.stream().map(Host::getId).toList());
        String taskId = taskService.submitManual(
                collectHostInfoOp.name(), config,
                OperatorUtils.currentUsername(),
                hosts.size(),
                attrs
        ).getId();
        log.info("[{}] 提交 task: taskId={}, 主机数={}, reason={}",
                collectHostInfoOp.name(), taskId, hosts.size(), reason);
        return TaskVO.pending(taskId, hosts.size());
    }

    @Override
    public TaskVO submitCollectScheduled(List<Host> targets, String scheduledTaskId, String operator) {
        // 定时路径: 不传 overrideAccountId (多台时 Resolver 按 privilege 降序自动选, 单台同理)
        CollectHostInfoConfig config = buildCollectConfig(targets, null, null);

        Map<String, Object> attrs = new java.util.LinkedHashMap<>(2, 1.0f);
        attrs.put("trigger", TaskTriggerReason.SCHEDULED_CRON.code());
        attrs.put("hostIds", targets.stream().map(Host::getId).toList());
        String taskId = taskService.submitScheduled(
                collectHostInfoOp.name(), config,
                operator,
                targets.size(),
                scheduledTaskId,
                attrs
        ).getId();
        log.info("[{}] 定时提交 task: taskId={}, 主机数={}, scheduledTaskId={}",
                collectHostInfoOp.name(), taskId, targets.size(), scheduledTaskId);
        return TaskVO.pending(taskId, targets.size());
    }

    /**
     * 目标解析四态 (显式 ID / 标签 / 两者并集 / 全集):
     * <ul>
     *   <li>两者皆空 → 全集 (resolveAllNeedingCollection)</li>
     *   <li>否则 → 并集后统一走显式校验 (去重 + 存在性 + DISABLED host 拦截)</li>
     * </ul>
     * 标签无命中主机直接抛 400 (业务"无数据", 不等同于全集).
     */
    private List<Host> resolveTargets(List<String> hostIds, List<String> labelIds,
                                      HostStatus hostStatusFilter) {
        boolean hasExplicit = hostIds != null && !hostIds.isEmpty();
        boolean hasLabels = labelIds != null && !labelIds.isEmpty();
        if (!hasExplicit && !hasLabels) {
            return resolveAllNeedingCollection(hostStatusFilter);
        }
        List<String> merged = new ArrayList<>();
        if (hasExplicit) merged.addAll(hostIds);
        if (hasLabels) {
            List<String> byLabel = hostService.listHostIdsByLabelIds(labelIds);
            if (byLabel.isEmpty()) {
                throw new BusinessException(ResultCode.VALIDATION_ERROR, "所选标签下无主机");
            }
            merged.addAll(byLabel);
        }
        return validateAndResolveExplicitHostIds(merged);
    }

    /**
     * 全集模式: 取所有"需要采集"的主机 (默认 UNVERIFIED+FAILED, 排除 DISABLED).
     * <p>
     * 单值 filter 通过 {@code includeVerified} 单 flag 表达: 仅当 {@link HostStatus#VERIFIED} 时为 true;
     * 其他取值与 null 等价 (走默认 UNVERIFIED+FAILED). DISABLED 在 Resolver 里硬排.
     */
    private List<Host> resolveAllNeedingCollection(HostStatus hostStatusFilter) {
        boolean includeVerified = hostStatusFilter == HostStatus.VERIFIED;
        return hostService.listAllNeedingCollection(includeVerified);
    }

    /**
     * 显式主机 ID 模式: 静默去重 → 拒绝空 → 存在性 → DISABLED host 拦截.
     */
    private List<Host> validateAndResolveExplicitHostIds(List<String> rawHostIds) {
        List<String> deduped = rawHostIds.stream()
                .filter(s -> s != null && !s.isBlank())
                .distinct()
                .toList();
        if (deduped.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "hostIds 不能全为空");
        }
        List<Host> hosts = new ArrayList<>(deduped.size());
        Set<String> missing = new HashSet<>();
        for (String hid : deduped) {
            try {
                hosts.add(hostService.getById(hid));
            } catch (Exception e) {
                missing.add(hid);
            }
        }
        if (!missing.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "主机不存在: " + missing);
        }
        // DISABLED 拦截
        Set<String> disabled = new HashSet<>();
        for (Host h : hosts) {
            if (h.getStatus() == HostStatus.DISABLED) disabled.add(h.getId());
        }
        if (!disabled.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "主机已禁用: " + disabled);
        }
        return hosts;
    }

    /**
     * 构造 collectHostInfo config. hostIds 与 overrideAccountId 一并填入 config.
     * <p>
     * 注意: 单条 (hostIds.size()==1) 时 overrideAccountId 生效; 多条时由 Resolver 按 privilege 降序自动选.
     */
    private CollectHostInfoConfig buildCollectConfig(List<Host> hosts, String overrideAccountId,
                                                     HostStatus hostStatusFilter) {
        CollectHostInfoConfig config = new CollectHostInfoConfig();
        config.setHostIds(hosts.stream().map(Host::getId).toList());
        if (overrideAccountId != null && !overrideAccountId.isBlank()) {
            config.setAccountId(overrideAccountId);
        }
        if (hostStatusFilter != null) {
            config.setHostStatusFilter(hostStatusFilter);
        }
        return config;
    }
}

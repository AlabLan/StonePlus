package io.github.alablan.stoneplus.host.ops.collecthostinfo;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.ssh.core.CommandRecord;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.TaskItemWriter;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import io.github.alablan.stoneplus.task.entity.HostCollectItem;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.mapper.HostCollectItemMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * collectHostInfo op 的 item 写入器.
 * <p>
 * 将 Pipeline 产出的 outcomes 构造为 {@link HostCollectItem} 并批量插入.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HostCollectItemWriter implements TaskItemWriter<CollectHostInfoConfig> {

    private final HostCollectItemMapper hostCollectItemMapper;
    private final IHostService hostService;

    @Override
    public void write(Task task, List<TaskOutcome> outcomes, CollectHostInfoConfig config) {
        if (outcomes == null || outcomes.isEmpty()) return;

        Instant now = Instant.now();
        List<HostCollectItem> items = new ArrayList<>(outcomes.size());

        for (TaskOutcome o : outcomes) {
            TaskResult r = o.result();
            HostIdentity identity = r.identity();
            if (identity == null) continue;

            HostCollectItem item = new HostCollectItem();
            item.setTaskId(task.getId());
            item.setIp(identity.ip());

            // hostId: 通过 ip 反查
            String hostId = null;
            try {
                Host host = hostService.getByIp(identity.ip());
                if (host != null) hostId = host.getId();
            } catch (Exception ignored) {}
            item.setHostId(hostId != null ? hostId : "unknown");

            // usedAccountId: 从 targetId 取 (CollectHostInfoTask 回填 accountId 到 targetId;
            // 与 getExpireTime/checkSsh 的 AccountCheckItemWriter 约定一致)
            item.setUsedAccountId(r.targetId());

            // 结果
            item.setSuccess(r.success());
            item.setCategory(r.category().map(Enum::name).orElse(null));
            item.setErrorMessage(truncate(r.failureReason(), 2000));
            item.setResultData(r.data().isEmpty() ? null : JsonUtils.toJson(r.data()));

            // 命令日志
            List<CommandRecord> cmdLog = o.commandLog();
            item.setCommandLog(cmdLog.isEmpty() ? null : JsonUtils.toJson(cmdLog));

            // 计时
            item.setElapsedMs(o.elapsed().toMillis());
            item.setStartedAt(Objects.requireNonNullElse(o.startTime(), now));
            item.setFinishedAt(Objects.requireNonNullElse(o.endTime(), now));
            item.setCreateTime(now);

            items.add(item);
        }

        if (!items.isEmpty()) {
            hostCollectItemMapper.batchInsert(items);
            log.debug("[{}] 写入 {} 条 host_collect_item", task.getOpName(), items.size());
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }
}

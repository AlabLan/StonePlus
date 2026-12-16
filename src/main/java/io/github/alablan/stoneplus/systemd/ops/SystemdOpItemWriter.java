package io.github.alablan.stoneplus.systemd.ops;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.ssh.core.CommandRecord;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import io.github.alablan.stoneplus.ssh.core.TaskItemWriter;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import io.github.alablan.stoneplus.systemd.entity.SystemdOpItem;
import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import io.github.alablan.stoneplus.systemd.mapper.SystemdOpItemMapper;
import io.github.alablan.stoneplus.systemd.mapper.SystemdServiceMapper;
import io.github.alablan.stoneplus.task.entity.Task;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * systemd 服务纳管 op (systemdStart / systemdStop / systemdRestart / systemdStatusSync)
 * 共用的 item 写入器 (镜像 {@code ProcessOpItemWriter}).
 * <p>
 * 将 Pipeline 产出的 outcomes 构造为 {@link SystemdOpItem} 并批量插入 —
 * 让任务详情能展示"发起的命令 + 执行结果".
 * <p>
 * 泛型用基类 {@link SshOperationConfig}: serviceId 不从 config 取 (四个 config 类型不同),
 * 而从 {@link TaskResult#targetId()} 取 (各 op 的 targetId 统一返回 systemd_service.id).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SystemdOpItemWriter implements TaskItemWriter<SshOperationConfig> {

    private final SystemdOpItemMapper systemdOpItemMapper;
    private final SystemdServiceMapper systemdServiceMapper;

    @Override
    public void write(Task task, List<TaskOutcome> outcomes, SshOperationConfig config) {
        if (outcomes == null || outcomes.isEmpty()) return;

        Instant now = Instant.now();
        List<SystemdOpItem> items = new ArrayList<>(outcomes.size());

        for (TaskOutcome o : outcomes) {
            TaskResult r = o.result();
            HostIdentity identity = r.identity();
            if (identity == null) continue;  // collectResults 超时/取消分支无 identity

            SystemdOpItem item = new SystemdOpItem();
            item.setTaskId(task.getId());
            item.setOpName(task.getOpName());
            item.setServiceId(r.targetId());
            item.setIp(identity.ip());
            item.setUsername(identity.user());

            // hostId: 通过 serviceId 反查 (宽容, 允许 null)
            if (r.targetId() != null) {
                try {
                    SystemdService svc = systemdServiceMapper.selectById(r.targetId());
                    if (svc != null) item.setHostId(svc.getHostId());
                } catch (Exception ignored) {}
            }

            // 结果
            item.setSuccess(r.success());
            item.setCategory(r.category().map(Enum::name).orElse(null));
            item.setErrorMessage(truncate(r.failureReason(), 2000));
            item.setResultData(r.data().isEmpty() ? null : JsonUtils.toJson(r.data()));

            // 命令日志 (LoggingSshConnection 采集; 无命令时 null)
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
            systemdOpItemMapper.batchInsert(items);
            log.debug("[{}] 写入 {} 条 systemd_op_item", task.getOpName(), items.size());
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }
}

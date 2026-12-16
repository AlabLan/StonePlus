package io.github.alablan.stoneplus.host.ops;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.ssh.core.CommandRecord;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.TaskItemWriter;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import io.github.alablan.stoneplus.task.entity.AccountCheckItem;
import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.mapper.AccountCheckItemMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 账号检查类 op (checkSsh / getExpireTime) 共用的 item 写入器.
 * <p>
 * 将 Pipeline 产出的 outcomes 构造为 {@link AccountCheckItem} 并批量插入.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AccountCheckItemWriter implements TaskItemWriter<AccountSshConfig> {

    private final AccountCheckItemMapper accountCheckItemMapper;
    private final IHostAccountService accountService;

    @Override
    public void write(Task task, List<TaskOutcome> outcomes, AccountSshConfig config) {
        if (outcomes == null || outcomes.isEmpty()) return;

        Instant now = Instant.now();
        List<AccountCheckItem> items = new ArrayList<>(outcomes.size());

        for (TaskOutcome o : outcomes) {
            TaskResult r = o.result();
            HostIdentity identity = r.identity();
            if (identity == null) continue;  // collectResults 超时/取消分支无 identity

            AccountCheckItem item = new AccountCheckItem();
            item.setTaskId(task.getId());
            item.setIp(identity.ip());
            item.setUsername(identity.user());
            item.setPort(identity.port());

            // accountId: 从 config.accountIdByIdentityKey 查 (O(1))
            String accountId = null;
            if (config.getAccountIdByIdentityKey() != null) {
                accountId = config.getAccountIdByIdentityKey().get(identity.toString());
            }
            // fallback: 从 targetId 取 (TaskResult 透传)
            if (accountId == null) {
                accountId = r.targetId();
            }
            item.setAccountId(accountId != null ? accountId : "unknown");

            // hostId: 通过 accountId 反查 (可选, 允许 null)
            if (accountId != null && !"unknown".equals(accountId)) {
                try {
                    HostAccount acc = accountService.getById(accountId);
                    if (acc != null) item.setHostId(acc.getHostId());
                } catch (Exception ignored) {}
            }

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
            accountCheckItemMapper.batchInsert(items);
            log.debug("[{}] 写入 {} 条 account_check_item", task.getOpName(), items.size());
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }
}

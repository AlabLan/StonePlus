package io.github.alablan.stoneplus.host.ops.changepassword;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.entity.ChangePasswordLog;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.ops.changepassword.ChangePasswordConfig.TargetInfo;
import io.github.alablan.stoneplus.host.service.IChangePasswordLogService;
import io.github.alablan.stoneplus.ssh.core.CommandRecord;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.TaskItemWriter;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import io.github.alablan.stoneplus.task.entity.Task;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * changePassword 的 per-op item 写入器 — 落 {@code change_password_log} (HOST_SSH 行).
 *
 * <h2>为什么日志表同时就是 item 表</h2>
 * TaskItemWriter 是 op 自定义 SPI (Pipeline 完全不读 item 表), 表结构因此可以自由地把
 * {@code task_id} 做成可空 —— 于是一张表同时服务两种来源: 走任务的 HOST_SSH 行与不走任务的
 * PLATFORM_STORED 行. 三个读方 (任务详情 / 账号历史 / 未来的日志查询页) 查同一张表,
 * 比 resetexpiry 的"item 表 + 日志表双写"少一份冗余, 也不会出现两份数据不一致.
 *
 * <h2>三个标记列的取值依据</h2>
 * <ul>
 *   <li>{@code result} — outcome 成败 (STATE_UNKNOWN 是 FAILED + category 区分, 见 FailureCategory)</li>
 *   <li>{@code verified} — 成功 <b>且</b> shadow 指纹确认变化. 弱证据成功 (指纹不可得) verified=0,
 *       运维据此决定要不要人工再核一遍</li>
 *   <li>{@code ciphertext_synced} — 成功即视为已同步: 本 writer 在 Worker 里晚于 ResultHandler
 *       执行 (Pipeline 逐个 outcome 派发 handler, 全部结束后才写 item), 落库时 host_account 已是终态</li>
 * </ul>
 *
 * <h2>密码列</h2>
 * {@code old_password_cipher} 来自 resolve 阶段的快照 (那时还没动任何密码);
 * {@code new_password_cipher} 直接取 config 里那份密文 —— <b>所有行都写, 含失败行</b>:
 * STATE_UNKNOWN (命令报成功但指纹未变) 时主机上可能已经改了, 这里是唯一能找回新密码的地方.
 * 两列由 Mapper 的查询投影保证永不外泄.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChangePasswordLogWriter implements TaskItemWriter<ChangePasswordConfig> {

    /** message 列 varchar(500); Pipeline 已在聚合路径压到 480, 这里再兜一层防手写调用越界 */
    private static final int MESSAGE_MAX = 500;

    private final IChangePasswordLogService logService;

    @Override
    public void write(Task task, List<TaskOutcome> outcomes, ChangePasswordConfig config) {
        if (outcomes == null || outcomes.isEmpty()) return;

        for (TaskOutcome o : outcomes) {
            TaskResult r = o.result();
            String accountId = r.targetId();
            if (accountId == null || r.identity() == null) {
                // 无 targetId 无法定位账号; 无 identity 则 ip/port 落不了 (DDL NOT NULL).
                // 两者都是 identity-only 路径的产物, 本 op 已禁用该路径 —— 记 warn 而不是静默丢
                log.warn("[changePassword] outcome 缺少 targetId/identity, 无法落审计: targetId={}, identity={}",
                        accountId, r.identity());
                continue;
            }
            try {
                logService.recordHostChange(toRow(task, o, config, accountId));
            } catch (Exception e) {
                // 审计失败不影响任务终态 (与其它 op 的 item 写入口径一致), 但必须留痕
                log.error("[changePassword] 写 change_password_log 失败: taskId={}, accountId={}",
                        task.getId(), accountId, e);
            }
        }
    }

    private ChangePasswordLog toRow(Task task, TaskOutcome outcome,
                                    ChangePasswordConfig config, String accountId) {
        TaskResult r = outcome.result();
        HostIdentity identity = r.identity();
        TargetInfo ti = targetInfoOf(config, accountId);

        ChangePasswordLog row = new ChangePasswordLog();
        row.setTaskId(task.getId());
        row.setAccountId(accountId);
        // ip/port 取 identity (executor 与目标同主机); username 取<b>目标</b>账号名 —— 日志要回答
        // "谁的密码被改了", 而不是"谁去改的" (后者是 executor_account_id)
        row.setIp(identity != null ? identity.ip() : null);
        row.setPort(identity != null ? identity.port() : null);
        row.setUsername(ti != null ? ti.targetUsername()
                : (identity != null ? identity.user() : null));
        row.setOperator(task.getOperator());

        // 实际执行账号以 data 为准 (降级成功时是备用账号; Operation 在 buildResultData 里填的是
        // 实际登录成功那个), data 缺键 (快速失败/异常路径) 时退回 resolve 阶段选定的主 executor
        String executorAccountId = r.data(ChangePasswordOperation.ChangePasswordTask.DATA_EXECUTOR_ACCOUNT_ID);
        String executorType = r.data(ChangePasswordOperation.ChangePasswordTask.DATA_EXECUTOR_TYPE);
        row.setExecutorAccountId(executorAccountId != null ? executorAccountId
                : (ti != null ? ti.executorAccountId() : null));
        row.setExecutorType(executorType != null ? executorType
                : (ti != null && ti.executorType() != null ? ti.executorType().name() : null));

        row.setStrategy(r.data(ChangePasswordOperation.ChangePasswordTask.DATA_STRATEGY));
        row.setResult(r.success() ? CheckResult.SUCCESS : CheckResult.FAILED);
        row.setCategory(r.category().orElse(null));
        row.setVerified(r.success() && Boolean.TRUE.equals(r.data(
                ChangePasswordOperation.ChangePasswordTask.DATA_HASH_CHANGED)));
        row.setCiphertextSynced(r.success());
        row.setMessage(truncate(r.failureReason(), MESSAGE_MAX));

        row.setBeforeExpireTime(ti != null ? ti.beforeExpireTime() : null);
        row.setBeforeNeverExpire(ti != null && ti.beforeNeverExpire());
        Instant afterExpireTime = r.data(ChangePasswordOperation.ChangePasswordTask.DATA_EXPIRE_TIME);
        row.setAfterExpireTime(afterExpireTime);
        row.setAfterNeverExpire(Boolean.TRUE.equals(r.data(
                ChangePasswordOperation.ChangePasswordTask.DATA_NEVER_EXPIRE)));

        row.setOldPasswordCipher(ti != null ? ti.oldPasswordCipher() : null);
        row.setNewPasswordCipher(config == null ? null : config.newPasswordCipherOf(accountId));

        List<CommandRecord> cmdLog = outcome.commandLog();
        row.setCommandLog(cmdLog == null || cmdLog.isEmpty() ? null : JsonUtils.toJson(cmdLog));
        return row;
    }

    private static TargetInfo targetInfoOf(ChangePasswordConfig config, String accountId) {
        if (config == null || config.getTargetInfoByAccountId() == null) return null;
        return config.getTargetInfoByAccountId().get(accountId);
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }
}

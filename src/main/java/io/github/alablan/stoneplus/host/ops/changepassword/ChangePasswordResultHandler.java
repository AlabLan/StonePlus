package io.github.alablan.stoneplus.host.ops.changepassword;

import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.ssh.core.ResultHandler;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;

/**
 * changePassword 结果处理器 — 把"远端改成了"这件事同步回平台 (SPEC_CHANGE_PASSWORD §2.2).
 *
 * <h2>它只做一件写库动作</h2>
 * 成功路径调用 {@link IHostAccountService#applyHostChangePasswordSuccess}:
 * 平台密文换成新密码密文 + 过期时间三态成对置位 + <b>最近校验回到"待验证"</b>
 * (last_check_* 清空 —— chpasswd 写 shadow 成功 ≠ 登录验证通过, 由 checkSsh 用新密码闭环).
 * <p>
 * <b>失败路径什么都不改</b> —— 与 checkSsh 一致. 尤其 STATE_UNKNOWN (命令说成功但 shadow 指纹没变):
 * 既不能把 {@code last_check_result} 记成成功 (没证据), 也不能记成失败 (下次重试前得先看现状),
 * 于是"不动"是唯一诚实的处置; 该事实只落在 {@code change_password_log} 里等人工核实.
 *
 * <h2>为什么这里不落日志表</h2>
 * 日志行需要 {@code task_id}, 而 ResultHandler 拿不到 Task (SPI 只给 outcome + config).
 * 落库动作因此交给 {@link ChangePasswordLogWriter} (TaskItemWriter, 天然有 Task), 二者不双写:
 * 本类只负责 {@code host_account} 这一侧, 日志表那一侧全归 writer.
 * <p>
 * 时序保证: Pipeline 在 {@code collectResults} 中<b>逐个 outcome 完成即调本 handler</b>,
 * 全部结束后 Worker 才调 {@code itemWriter.write} —— 所以 writer 落库时
 * {@code host_account} 已经是终态, 它据此填的 {@code ciphertext_synced} 是事实而非猜测.
 *
 * <h2>为什么不用明文</h2>
 * 写库用的是 {@code config} 里那份<b>已加密</b>的密文 (提交侧加工的), 明文从提交之后就不再
 * 经过任何 handler / writer —— 明文在服务端的活动范围被压缩到 {@code createTask} → Task 执行体.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChangePasswordResultHandler implements ResultHandler<ChangePasswordConfig> {

    private final IHostAccountService accountService;

    @Override
    public void onSuccess(TaskOutcome outcome, ChangePasswordConfig config) {
        TaskResult r = outcome.result();
        String accountId = r.targetId();
        if (accountId == null) {
            // 正常路径不会发生 (createTask 一定带 targetId); 无 targetId 就无法定位账号, 只能跳过
            log.warn("[changePassword] onSuccess 但 targetId 为空, 跳过写回: {}", r.identity());
            return;
        }
        String cipher = config == null ? null : config.newPasswordCipherOf(accountId);
        if (cipher == null) {
            log.warn("[changePassword] onSuccess 但 config 无该账号的密码密文, 跳过写回: accountId={}", accountId);
            return;
        }

        Map<String, Object> data = r.data();
        // expireVerified: chage -l 回查是否成功 -> 决定过期时间是"写值 + 清 pending" 还是"不动 + 置 pending"
        boolean expireVerified = Boolean.TRUE.equals(data.get(
                ChangePasswordOperation.ChangePasswordTask.DATA_EXPIRE_VERIFIED));
        Instant afterExpireTime = (Instant) data.get(
                ChangePasswordOperation.ChangePasswordTask.DATA_EXPIRE_TIME);
        boolean afterNeverExpire = Boolean.TRUE.equals(data.get(
                ChangePasswordOperation.ChangePasswordTask.DATA_NEVER_EXPIRE));
        boolean hashChanged = Boolean.TRUE.equals(data.get(
                ChangePasswordOperation.ChangePasswordTask.DATA_HASH_CHANGED));

        try {
            accountService.applyHostChangePasswordSuccess(
                    accountId, cipher, afterExpireTime, afterNeverExpire, expireVerified);
            log.info("[changePassword] 平台密文已同步: accountId={}, hashChanged={}, expireVerified={}",
                    accountId, hashChanged, expireVerified);
        } catch (Exception e) {
            // handler 异常不外抛 (Pipeline 也会兜), 但必须留痕: 远端已改而平台没跟上 = 凭据漂移,
            // 是本次改密最需要被看见的失败形态
            log.error("[changePassword] 平台密文同步失败 — 远端密码可能已变更, 平台与主机将不一致: accountId={}",
                    accountId, e);
        }
    }

    @Override
    public void onFailure(TaskOutcome outcome, ChangePasswordConfig config) {
        TaskResult r = outcome.result();
        // 失败/矛盾态一律不动 host_account (详见类注释); 审计由 ChangePasswordLogWriter 落
        log.info("[changePassword] 改密未成功: accountId={}, category={}, reason={}",
                r.targetId(), r.category().orElse(null), r.failureReason());
    }
}

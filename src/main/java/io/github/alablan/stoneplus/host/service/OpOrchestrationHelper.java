package io.github.alablan.stoneplus.host.service;

import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.task.enums.TaskTriggerReason;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 业务编排 helper.
 * <p>
 * 集中处理"账号新建 / 改密 / 批量导入"之后自动触发的 op 任务, 通过 op service 直接调用,
 * 不依赖 Spring 事件机制, 避免事务边界与测试难以掌控.
 * <p>
 * <b>调用契约</b>:
 * <ul>
 *   <li>{@link #afterAccountChange} — {@code HostAccountServiceImpl.create/quickCreate/updatePassword} 末尾同步调用</li>
 *   <li>{@link #afterImport} — {@code AccountImportServiceImpl.processStage1} 末尾调用</li>
 * </ul>
 * <b>事务契约</b>: helper 不引入事务 hook, 直接同步调用 op service. 即使当前业务事务回滚,
 * 已经写入的 task 在 Worker 调度时也会被 ResultHandler 静默跳过 (找不到对应 account), 这个弱保证可接受.
 * <p>
 * <b>循环依赖</b>: HostAccountServiceImpl → OpOrchestrationHelper → AccountOperationServiceImpl →
 * HostAccountServiceImpl 构成循环, 通过 {@code @Lazy} 延迟注入 op service 打破.
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class OpOrchestrationHelper {

    private final IAccountOperationService accountOp;
    private final IHostOperationService hostOp;

    public OpOrchestrationHelper(@Lazy IAccountOperationService accountOp,
                                 @Lazy IHostOperationService hostOp) {
        this.accountOp = accountOp;
        this.hostOp = hostOp;
    }

    /**
     * 账号创建 / 密码修改 后调用. 自动 fan-out 到 3 类 op 任务.
     *
     * @param accountId       业务账号 ID
     * @param hostId          业务主机 ID
     * @param hostStatus      触发时刻 host 的状态 (用于决策是否 collect — 仅 UNVERIFIED 才采)
     * @param passwordChanged true = 密码改了, 重查 expire_time; false = 新建
     */
    public void afterAccountChange(String accountId, String hostId,
                                   HostStatus hostStatus, boolean passwordChanged) {
        if (passwordChanged) {
            // 改密路径: 只重查 expire_time (checkSsh + collect 不变, 避免浪费 SSH)
            accountOp.submitExpire(List.of(accountId), null, null, TaskTriggerReason.PASSWORD_CHANGE_AUTO);
            log.info("[helper] password 改后重查 expire_time: accountId={}", accountId);
            return;
        }

        // 新建路径: checkSsh + getExpireTime 都跑 (与新账号的密码 expire_time 同源)
        accountOp.submitCheck(List.of(accountId), null, null, TaskTriggerReason.ACCOUNT_CREATED_AUTO);
        accountOp.submitExpire(List.of(accountId), null, null, TaskTriggerReason.ACCOUNT_CREATED_AUTO);

        // 仅 UNVERIFIED host 触发 collect (VERIFIED/FAILED 不重复采)
        if (hostStatus == HostStatus.UNVERIFIED) {
            hostOp.submitCollect(List.of(hostId), null, accountId, null, TaskTriggerReason.ACCOUNT_CREATED_AUTO);
        }
        log.info("[helper] 账号新建后 fan-out: accountId={}, hostId={}, hostStatus={}",
                accountId, hostId, hostStatus);
    }

    /**
     * 批量导入 stage 1 完成后调用. 对新 host + 新/覆盖账号 fan-out 3 类 op 任务.
     *
     * @param newHostIds                  stage 1 中 hostCreated=true 的 host id 列表
     * @param newOrOverwrittenAccountIds  stage 1 中 SUCCESS + OVERWRITTEN 行对应的 account id 列表
     */
    public void afterImport(List<String> newHostIds, List<String> newOrOverwrittenAccountIds) {
        if (!newOrOverwrittenAccountIds.isEmpty()) {
            accountOp.submitCheck(newOrOverwrittenAccountIds, null, null, TaskTriggerReason.IMPORT_AUTO_CHECK_SSH);
            accountOp.submitExpire(newOrOverwrittenAccountIds, null, null, TaskTriggerReason.IMPORT_AUTO_GET_EXPIRE_TIME);
            log.info("[helper] import 后分发 checkSsh + getExpireTime: accountIds={}",
                    newOrOverwrittenAccountIds.size());
        }
        if (!newHostIds.isEmpty()) {
            hostOp.submitCollect(newHostIds, null, null, null, TaskTriggerReason.IMPORT_AUTO_COLLECT);
            log.info("[helper] import 后分发 collectHostInfo: hostIds={}", newHostIds.size());
        }
    }
}

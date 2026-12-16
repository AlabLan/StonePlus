package io.github.alablan.stoneplus.permission.service.impl;

import io.github.alablan.stoneplus.permission.service.IUserRoleBindingService;
import io.github.alablan.stoneplus.user.event.UserRoleAssignedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * user 域事件 → casbin g 行同步 (SPEC_PERMISSION_SYSTEM §4 "user 表钩子").
 * <p>
 * AFTER_COMMIT 相位: 外层事务回滚则 g 行不落, 与 user 表强一致.
 * 同步失败只记 ERROR — 不让 g 同步故障阻塞注册/审批主流程, 故障由审计侧暴露.
 * <p>
 * v3: 注册不投递事件 (GUEST 退役, PENDING 天然零权限); 只剩"审批授角色"一条链路.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UserEventListener {

    private final IUserRoleBindingService bindingService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onRolesAssigned(UserRoleAssignedEvent event) {
        try {
            bindingService.assignRoles(event.userId(), event.roleCodes());
        } catch (RuntimeException e) {
            log.error("[permission] 审批后 g 行写入失败: userId={} roles={}",
                    event.userId(), event.roleCodes(), e);
        }
    }
}

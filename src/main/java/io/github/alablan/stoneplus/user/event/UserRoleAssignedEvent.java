package io.github.alablan.stoneplus.user.event;

import java.util.List;

/**
 * 用户角色授予事件 (审批通过, 提交后投递) — permission 包监听后写入 casbin g 行.
 * <p>
 * v3: 一次审批 = 一组角色多选绑定 (不再是单主角色换绑);
 * 注册不再投递事件 (GUEST 退役, PENDING 天然零权限).
 *
 * @param userId    用户主键
 * @param roleCodes 审批授予的角色码集 (不含 ADMIN; 空 = 仅推进状态)
 * @author Yanglf
 */
public record UserRoleAssignedEvent(String userId, List<String> roleCodes) {
    public UserRoleAssignedEvent {
        roleCodes = roleCodes == null ? List.of() : List.copyOf(roleCodes);
    }
}

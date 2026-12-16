package io.github.alablan.stoneplus.permission.service;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 用户-角色绑定服务 (g 行, D10 直改直生效 + 审计).
 * <p>
 * v3 起 casbin g 行是用户-角色关系的<b>唯一真相源</b> (user.role 列已退役);
 * 注册不绑定任何角色 (GUEST 退役, PENDING 天然零权限), 审批通过的 g 写入
 * 由 user 域事件 ({@code UserRoleAssignedEvent}, AFTER_COMMIT) 驱动.
 *
 * @author Yanglf
 */
public interface IUserRoleBindingService {

    /** 用户当前绑定的角色码列表 (从 g 行). */
    List<String> getUserRoleCodes(String userId);

    /** 批量: 用户 id 集 → 各自角色码列表 (管理端列表回填; 缺省该用户为空列表). */
    Map<String, List<String>> rolesOfUsers(Collection<String> userIds);

    /**
     * 全量替换用户-角色绑定 (差集增删 g 行) + ROLE_ASSIGN 审计 + Enforcer reload.
     * <p>
     * 自杀保护: 操作人 == 目标用户且结果集不再含 ADMIN → {@code ROLE_CANNOT_REMOVE_OWN_ADMIN}.
     * 同时服务于审批事件监听 (AFTER_COMMIT 相位, 操作人上下文可能为空).
     */
    List<String> assignRoles(String userId, List<String> roleCodes);
}

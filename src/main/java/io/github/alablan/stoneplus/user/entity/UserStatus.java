package io.github.alablan.stoneplus.user.entity;

/**
 * 用户状态 (SPEC §1.3).
 * <p>
 * 状态机 (v3):
 * <pre>
 * 注册 → 无角色绑定 + PENDING_APPROVAL (天然零权限)
 *              ├─ 登录放行, 业务接口 403 (data.roles=[])
 *              └─ admin 批准并赋角色集 → 角色 g 绑定 + ACTIVE
 *                                       ├─ admin 调授权/锁定 → 其它角色集 / LOCKED (替代物理删除)
 *                                       └─ 用户改密/改 profile → 踢该用户所有 session
 * </pre>
 *
 * @author Yanglf
 */
public enum UserStatus {
    /** 待审核 (注册后默认) — AuthFilter 放行; 无 g 绑定零权限, 业务接口 403 */
    PENDING_APPROVAL,
    /** 正常 — AuthFilter 放行; 权限由 g 角色绑定决定 */
    ACTIVE,
    /** 锁定 — AuthFilter 直接 401; 替代物理删除 / 拒绝注册 / 锁定 */
    LOCKED
}

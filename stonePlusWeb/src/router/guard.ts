import type { RouteLocationNormalized } from 'vue-router'

/**
 * 路由守卫决策 — 纯函数, 单元可测.
 *
 * <p>由 {@code router/index.ts} 的 {@code beforeEach} 调用, 把鉴权状态 + 目标路由
 * 传给本函数, 决策返回三种结果之一:
 * <ul>
 *   <li>{@code true} — 放行</li>
 *   <li>{@code { path, query? }} — 重定向到指定路径</li>
 *   <li>{@code false} — 拒绝进入 (调用方负责弹 toast)</li>
 * </ul>
 *
 * <p>分层逻辑 (SPEC_PERMISSION_SYSTEM §6, requiredRoles → requiredPerm 改造;
 * 角色体系 v3: 原 isGuest(GUEST 角色) → isPendingApproval(status === PENDING_APPROVAL)):
 * <ol>
 *   <li>公开路由 ({@code meta.public}) — 直接放行</li>
 *   <li>未登录 → 跳 {@code /login?next=}</li>
 *   <li>待审批用户访问非 {@code /pending} → 跳 {@code /pending}</li>
 *   <li>激活用户访问 {@code /pending} → 跳 {@code /} (回家)</li>
 *   <li>路由级 {@code requiredPerm} 不满足 → 拒绝</li>
 * </ol>
 */
export interface AuthGuardState {
  isAuthenticated: boolean
  /**
   * 待审批用户 (v3: GUEST 角色已退役, 等价语义 = status === PENDING_APPROVAL;
   * 新注册零角色绑定 → 无任何业务权限点, 与"无菜单可见"等价).
   */
  isPendingApproval: boolean
  /** 权限点判定 — 无特殊角色特判; ADMIN 由通配授权 p(r:ADMIN,'*') 自然满足. 未登录 false. */
  hasPermission: (perm: string) => boolean
}

export type GuardDecision =
  | true
  | { path: string; query?: Record<string, string> }
  | false

export function decideRoute(to: RouteLocationNormalized, auth: AuthGuardState): GuardDecision {
  // 0. 已登录激活用户访问 /pending → 回家 (避免待审批专属页对普通用户展示)
  //    此分支在校验 public 之前 — /pending 虽是 public, 但只对待审批用户开放.
  if (to.path === '/pending' && auth.isAuthenticated && !auth.isPendingApproval) {
    return { path: '/' }
  }

  // 1. 公开路由 — 放行
  if (to.meta.public) return true

  // 2. 未登录 → 跳登录
  if (!auth.isAuthenticated) {
    return { path: '/login', query: { next: to.fullPath } }
  }

  // 3. 待审批用户只能停在 /pending
  if (auth.isPendingApproval) {
    if (to.path !== '/pending') {
      return { path: '/pending' }
    }
    return true
  }

  // 4. 路由级权限点 — requiredPerm 不满足则拒绝 (缺省 = 任何已登录用户)
  const perm = to.meta.requiredPerm
  if (perm && !auth.hasPermission(perm)) {
    return false
  }

  return true
}

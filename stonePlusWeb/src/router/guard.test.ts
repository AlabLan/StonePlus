import { describe, expect, it } from 'vitest'
import type { RouteLocationNormalized } from 'vue-router'
import { decideRoute, type AuthGuardState } from './guard'

function makeRoute(
  path: string,
  meta: RouteLocationNormalized['meta'] = { title: 'x' }
): RouteLocationNormalized {
  return {
    path,
    fullPath: path,
    name: undefined,
    hash: '',
    query: {},
    params: {},
    matched: [],
    redirectedFrom: undefined,
    meta
  } as unknown as RouteLocationNormalized
}

function makeAuth(overrides: Partial<AuthGuardState> = {}): AuthGuardState {
  return {
    isAuthenticated: false,
    isPendingApproval: false,
    hasPermission: () => false,
    ...overrides
  }
}

/** 由权限数组构造判定器 — 无特殊角色特判, 与 store.hasPermission 同语义. */
function permAuth(perms: string[], isPendingApproval = false): AuthGuardState {
  return {
    isAuthenticated: true,
    isPendingApproval,
    hasPermission: (perm) => perms.includes(perm)
  }
}

describe('decideRoute — public 路由', () => {
  it('公开路由放行, 忽略登录态', () => {
    expect(decideRoute(makeRoute('/login', { title: '登录', public: true }), makeAuth())).toBe(true)
    expect(decideRoute(makeRoute('/register', { title: '注册', public: true }), makeAuth())).toBe(true)
    expect(decideRoute(makeRoute('/pending', { title: '等待审核', public: true }), makeAuth())).toBe(true)
  })
})

describe('decideRoute — 未登录', () => {
  it('未登录访问任何非 public 路由 → 跳 /login?next=', () => {
    const decision = decideRoute(makeRoute('/admin/users'), makeAuth())
    expect(decision).toEqual({ path: '/login', query: { next: '/admin/users' } })
  })

  it('保留完整 fullPath 作为 next (含 query / hash)', () => {
    const decision = decideRoute(makeRoute('/host/list?status=FAILED#x'), makeAuth())
    expect(decision).toEqual({ path: '/login', query: { next: '/host/list?status=FAILED#x' } })
  })
})

describe('decideRoute — 待审批用户 (v3: GUEST 角色退役, 等价 = status PENDING_APPROVAL)', () => {
  const pendingUser = permAuth([], true) // 新注册零角色绑定 → 无任何业务权限点

  it('待审批用户访问 /pending 放行 (他们的工作台)', () => {
    expect(
      decideRoute(makeRoute('/pending', { title: '等待审核', public: true }), pendingUser)
    ).toBe(true)
  })

  it('待审批用户访问任何其它路由 → 跳 /pending', () => {
    expect(decideRoute(makeRoute('/'), pendingUser)).toEqual({ path: '/pending' })
    expect(decideRoute(makeRoute('/host/list'), pendingUser)).toEqual({ path: '/pending' })
    expect(decideRoute(makeRoute('/account/list'), pendingUser)).toEqual({ path: '/pending' })
  })

  it('待审批用户访问 requiredPerm 路由 → 跳 /pending (不弹 403, 待审批分支在前)', () => {
    const decision = decideRoute(
      makeRoute('/profile', { title: '个人中心', requiredPerm: 'auth:profile:edit' }),
      pendingUser
    )
    expect(decision).toEqual({ path: '/pending' })
  })
})

describe('decideRoute — 已登录激活用户', () => {
  const user = permAuth(['workbench:view', 'host:view', 'auth:profile:edit'])

  it('访问 / (有 workbench:view) → 放行', () => {
    expect(decideRoute(makeRoute('/'), user)).toBe(true)
  })

  it('访问 /pending → 跳 / (回家, 待审批专属)', () => {
    expect(decideRoute(makeRoute('/pending', { title: '等待审核', public: true }), user)).toEqual({
      path: '/'
    })
  })

  it('requiredPerm 命中 → 放行', () => {
    const decision = decideRoute(
      makeRoute('/profile', { title: '个人中心', requiredPerm: 'auth:profile:edit' }),
      user
    )
    expect(decision).toBe(true)
  })

  it('requiredPerm 未命中 → 拒绝', () => {
    const decision = decideRoute(
      makeRoute('/admin/users', { title: '用户管理', requiredPerm: 'admin:user:manage' }),
      user
    )
    expect(decision).toBe(false)
  })

  it('无 ADMIN 特判 — 权限由登录/me 下发的 permissions 决定 (继承链后端已展开)', () => {
    // 持有 admin:user:manage 的用户被放行, 与角色名无关
    expect(
      decideRoute(
        makeRoute('/admin/users', { title: '用户管理', requiredPerm: 'admin:user:manage' }),
        permAuth(['admin:user:manage'])
      )
    ).toBe(true)
    // 没持有即拒绝 — 即便调用方自称"很热心的 ADMIN"
    expect(
      decideRoute(
        makeRoute('/admin/users', { title: '用户管理', requiredPerm: 'admin:user:manage' }),
        permAuth([])
      )
    ).toBe(false)
  })

  it('无 requiredPerm 字段的已登录用户路由 → 放行', () => {
    expect(decideRoute(makeRoute('/about'), user)).toBe(true)
  })
})

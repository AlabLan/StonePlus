import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'

import type { AuthUser, LoginResponse } from '@/api/auth'

const loginMock = vi.fn()
const logoutMock = vi.fn()
const getMeMock = vi.fn()
const registerMock = vi.fn()
const updateProfileMock = vi.fn()
const changePasswordMock = vi.fn()

vi.mock('@/api/auth', () => ({
  login: loginMock,
  logout: logoutMock,
  getMe: getMeMock,
  register: registerMock,
  updateProfile: updateProfileMock,
  changePassword: changePasswordMock
}))

const push = vi.fn()
const replace = vi.fn()
vi.mock('vue-router', () => ({
  useRouter: () => ({ push, replace }),
  useRoute: () => ({})
}))

// import after mocks
const { useAuthStore } = await import('./auth')

const STORAGE_KEY = 'stone-plus:auth'

function makeUser(overrides: Partial<AuthUser> = {}): AuthUser {
  return {
    id: 'u-1',
    username: 'alice',
    email: 'alice@example.com',
    phone: null,
    roles: ['FULL_OPERATOR'],
    status: 'ACTIVE',
    lastLoginAt: '2026-08-01T00:00:00Z',
    lastLoginIp: '127.0.0.1',
    createTime: '2026-07-01T00:00:00Z',
    ...overrides
  }
}

function makeLoginResponse(overrides: Partial<LoginResponse> = {}): LoginResponse {
  return {
    token: 'tok-xyz',
    userId: 'u-1',
    username: 'alice',
    roles: ['FULL_OPERATOR'],
    status: 'ACTIVE',
    permissions: [],
    ...overrides
  }
}

describe('useAuthStore — state & getters', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    push.mockReset()
    replace.mockReset()
  })

  it('starts empty when localStorage has no persisted state', () => {
    const store = useAuthStore()
    expect(store.token).toBeNull()
    expect(store.currentUser).toBeNull()
    expect(store.initialized).toBe(false)
    expect(store.isAuthenticated).toBe(false)
    expect(store.roles).toBeNull()
    expect(store.status).toBeNull()
    expect(store.isPendingApproval).toBe(false)
  })

  it('restore() loads token + user from localStorage and flips initialized to true', async () => {
    const persisted = { token: 'tok-1', currentUser: makeUser() }
    localStorage.setItem(STORAGE_KEY, JSON.stringify(persisted))
    getMeMock.mockResolvedValue(makeUser({ permissions: ['host:view'] }))

    const store = useAuthStore()
    expect(store.token).toBeNull() // restore() not yet called
    store.restore()
    expect(store.token).toBe('tok-1')
    expect(store.currentUser?.id).toBe('u-1')
    expect(store.initialized).toBe(true)
    expect(store.isAuthenticated).toBe(true)
    expect(store.roles).toEqual(['FULL_OPERATOR'])
    expect(store.status).toBe('ACTIVE')
    // 会话恢复时 permissions 从 /auth/me 现拉补齐 (SPEC_PERMISSION_SYSTEM §6.1)
    await vi.waitFor(() => expect(store.permissions).toEqual(['host:view']))
  })

  it('restore() 恢复出 token 后触发 /auth/me 拉取; me 失败时 clearAuth 兜底', async () => {
    localStorage.setItem(STORAGE_KEY, JSON.stringify({ token: 'tok-1', currentUser: makeUser() }))
    getMeMock.mockRejectedValue(new Error('401'))

    const store = useAuthStore()
    store.restore()
    expect(store.token).toBe('tok-1') // 同步阶段先恢复
    await vi.waitFor(() => expect(store.token).toBeNull()) // me 失败 → 清
    expect(store.permissions).toEqual([])
  })

  it('restore() with corrupt JSON falls back to empty state without throwing', () => {
    localStorage.setItem(STORAGE_KEY, '{not-json')
    const store = useAuthStore()
    expect(() => store.restore()).not.toThrow()
    expect(store.initialized).toBe(true)
    expect(store.token).toBeNull()
  })

  it('restore() with valid JSON but missing fields leaves state empty', () => {
    localStorage.setItem(STORAGE_KEY, JSON.stringify({ token: null, currentUser: null }))
    const store = useAuthStore()
    store.restore()
    expect(store.initialized).toBe(true)
    expect(store.token).toBeNull()
    expect(store.isAuthenticated).toBe(false)
  })

  it('isPendingApproval 只看 status (v3: GUEST 角色退役, 等价语义 = status === PENDING_APPROVAL)', () => {
    const store = useAuthStore()
    store.setAuth('tok', makeUser({ roles: [], status: 'PENDING_APPROVAL' }))
    expect(store.isPendingApproval).toBe(true)
    store.setAuth('tok', makeUser({ roles: ['FULL_OPERATOR'], status: 'ACTIVE' }))
    expect(store.isPendingApproval).toBe(false)
    store.setAuth('tok', makeUser({ roles: ['ADMIN'], status: 'LOCKED' }))
    expect(store.isPendingApproval).toBe(false)
  })
})

describe('useAuthStore — hasPermission (无特殊角色特判; D4 ADMIN 万能由后端继承链保证)', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
  })

  it('未登录 → false', () => {
    const store = useAuthStore()
    expect(store.hasPermission('host:view')).toBe(false)
  })

  it('持有该权限点 → true; 未持有 → false', () => {
    const store = useAuthStore()
    store.setAuth('tok', makeUser({ roles: ['FULL_OPERATOR'] }), ['host:view'])
    expect(store.hasPermission('host:view')).toBe(true)
    expect(store.hasPermission('admin:user:manage')).toBe(false)
  })

  it('无 ADMIN 特判 — 判定只看登录/me 下发的 permissions', () => {
    const store = useAuthStore()
    store.setAuth('tok', makeUser({ roles: ['ADMIN'] }), ['admin:user:manage'])
    expect(store.hasPermission('admin:user:manage')).toBe(true)
    // ADMIN 未持有 host:view 时同样 false (真实会话里继承链已在后端展开)
    expect(store.hasPermission('host:view')).toBe(false)
  })

  it('clearAuth 后 permissions 清空, hasPermission 立即全 false', () => {
    const store = useAuthStore()
    store.setAuth('tok', makeUser(), ['host:view'])
    expect(store.hasPermission('host:view')).toBe(true)
    store.clearAuth()
    expect(store.permissions).toEqual([])
    expect(store.hasPermission('host:view')).toBe(false)
  })
})

describe('useAuthStore — setAuth / clearAuth persistence', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
  })

  it('setAuth persists token + user to localStorage', () => {
    const store = useAuthStore()
    store.setAuth('tok-p', makeUser())
    const persisted = JSON.parse(localStorage.getItem(STORAGE_KEY) ?? '{}')
    expect(persisted.token).toBe('tok-p')
    expect(persisted.currentUser.id).toBe('u-1')
  })

  it('clearAuth empties state and removes localStorage key', () => {
    const store = useAuthStore()
    store.setAuth('tok-p', makeUser())
    store.clearAuth()
    expect(store.token).toBeNull()
    expect(store.currentUser).toBeNull()
    expect(localStorage.getItem(STORAGE_KEY)).toBeNull()
  })
})

describe('useAuthStore — login', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    push.mockReset()
    loginMock.mockReset()
  })

  it('calls api.login, persists auth (含 permissions), and returns the LoginResponse', async () => {
    const store = useAuthStore()
    const resp = makeLoginResponse({ token: 'tok-login', permissions: ['host:view', 'workbench:view'] })
    loginMock.mockResolvedValue(resp)

    const result = await store.login({ username: 'alice', password: 'pwd123456' })
    expect(loginMock).toHaveBeenCalledWith({ username: 'alice', password: 'pwd123456' })
    expect(result).toEqual(resp)
    expect(store.token).toBe('tok-login')
    expect(store.currentUser?.id).toBe('u-1')
    expect(store.roles).toEqual(['FULL_OPERATOR'])
    expect(store.permissions).toEqual(['host:view', 'workbench:view'])
    expect(store.hasPermission('host:view')).toBe(true)
  })

  it('登录响应 permissions 缺省 (老后端) → 空数组, 不炸', async () => {
    const store = useAuthStore()
    loginMock.mockResolvedValue(makeLoginResponse())
    await store.login({ username: 'alice', password: 'pwd123456' })
    expect(store.permissions).toEqual([])
  })

  it('does not navigate — caller decides where to go after login', async () => {
    const store = useAuthStore()
    loginMock.mockResolvedValue(makeLoginResponse())
    await store.login({ username: 'alice', password: 'pwd123456' })
    expect(push).not.toHaveBeenCalled()
    expect(replace).not.toHaveBeenCalled()
  })

  it('does not persist when api.login rejects', async () => {
    const store = useAuthStore()
    loginMock.mockRejectedValue(new Error('bad creds'))
    await expect(store.login({ username: 'alice', password: 'wrong' })).rejects.toThrow('bad creds')
    expect(store.token).toBeNull()
    expect(localStorage.getItem(STORAGE_KEY)).toBeNull()
  })
})

describe('useAuthStore — logout', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    push.mockReset()
    logoutMock.mockReset()
  })

  it('clears auth (api 失败也清); 路由跳转由 caller 负责', async () => {
    const store = useAuthStore()
    store.setAuth('tok', makeUser())
    logoutMock.mockRejectedValue(new Error('network'))
    await store.logout()
    expect(logoutMock).toHaveBeenCalled()
    expect(store.token).toBeNull()
    expect(store.currentUser).toBeNull()
    // store 内部不调用 router.push — 由 caller (UserDropdownMenu 等) 负责
    expect(push).not.toHaveBeenCalled()
  })
})

describe('useAuthStore — register (no auto-login)', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    registerMock.mockReset()
  })

  it('calls api.register and returns UserVO without touching auth state', async () => {
    const store = useAuthStore()
    const newUser = makeUser({ roles: [], status: 'PENDING_APPROVAL' })
    registerMock.mockResolvedValue(newUser)
    const r = await store.register({ username: 'bob', password: 'pwd123456', email: 'b@x.io', phone: '13800000000' })
    expect(registerMock).toHaveBeenCalled()
    expect(r).toEqual(newUser)
    expect(store.token).toBeNull() // 不自动登录
  })
})

describe('useAuthStore — fetchMe', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    getMeMock.mockReset()
  })

  it('refreshes currentUser + permissions on success', async () => {
    const store = useAuthStore()
    store.setAuth('tok', makeUser({ email: 'old@x.io' }))
    const refreshed = makeUser({ email: 'new@x.io', permissions: ['task:view'] })
    getMeMock.mockResolvedValue(refreshed)
    await store.fetchMe()
    expect(store.currentUser?.email).toBe('new@x.io')
    expect(store.permissions).toEqual(['task:view'])
    expect(store.token).toBe('tok') // 不动 token
  })

  it('clears auth when api rejects (e.g. token expired)', async () => {
    const store = useAuthStore()
    store.setAuth('tok', makeUser())
    getMeMock.mockRejectedValue(new Error('401'))
    await expect(store.fetchMe()).rejects.toThrow('401')
    expect(store.token).toBeNull()
    expect(store.currentUser).toBeNull()
  })
})

describe('useAuthStore — changePassword / updateProfile (踢 session 兜底)', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    push.mockReset()
    changePasswordMock.mockReset()
    updateProfileMock.mockReset()
  })

  it('changePassword 成功后清 auth (后端会踢 session); 路由跳转由 caller 负责', async () => {
    const store = useAuthStore()
    store.setAuth('tok', makeUser())
    changePasswordMock.mockResolvedValue(makeUser())
    await store.changePassword({ oldPassword: 'old123', newPassword: 'new1234' })
    expect(changePasswordMock).toHaveBeenCalledWith({ oldPassword: 'old123', newPassword: 'new1234' })
    expect(store.token).toBeNull()
    expect(store.currentUser).toBeNull()
    // store 不调 router.push — ProfileView 拿到结果后自己 push /login
    expect(push).not.toHaveBeenCalled()
  })

  it('updateProfile 成功后清 auth', async () => {
    const store = useAuthStore()
    store.setAuth('tok', makeUser())
    updateProfileMock.mockResolvedValue(makeUser({ email: 'new@x.io' }))
    await store.updateProfile({ email: 'new@x.io', phone: null })
    expect(updateProfileMock).toHaveBeenCalledWith({ email: 'new@x.io', phone: null })
    expect(store.token).toBeNull()
    expect(push).not.toHaveBeenCalled()
  })

  it('API 失败时不清 auth (前端不知道后端是否已踢, 等 401 拦截兜底)', async () => {
    const store = useAuthStore()
    store.setAuth('tok', makeUser())
    changePasswordMock.mockRejectedValue(new Error('old wrong'))
    await expect(store.changePassword({ oldPassword: 'wrong', newPassword: 'new1234' })).rejects.toThrow(
      'old wrong'
    )
    expect(store.token).toBe('tok') // 未清
    expect(push).not.toHaveBeenCalled()
  })
})
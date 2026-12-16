import { defineStore } from 'pinia'
import { computed, ref } from 'vue'

import * as authApi from '@/api/auth'
import type { AuthUser, LoginResponse, LoginRequest, RegisterRequest, ChangePasswordRequest, UpdateProfileRequest } from '@/api/auth'

/**
 * 鉴权 store — 单一身份来源.
 *
 * <p>设计 (SPEC §4 + SPEC_PERMISSION_SYSTEM D15):
 * <ul>
 *   <li>token 唯一来源 = 后端 {@code /auth/login}, 前端只存 localStorage + 注入 {@code Authorization}</li>
 *   <li>{@code permissions} 由登录响应 / {@code /auth/me} 下发, 会话恢复 (token 持久化) 时
 *       {@link restore} 自动拉一次 {@code /auth/me} 补齐; 登出 / 401 时清空</li>
 *   <li>权限判定只有 {@link hasPermission} 一个入口 — 无 ADMIN 特判, 继承链后端已展开</li>
 *   <li>state 只镜像后端, 不做角色/状态转换</li>
 *   <li>改密 / 改 profile 成功后端踢 session → 前端主动 clearAuth + 跳 {@code /login}</li>
 *   <li>登录后状态变更 (e.g. GUEST → ACTIVE) 走 {@link fetchMe} 轮询, 不在前端转换</li>
 * </ul>
 */

const STORAGE_KEY = 'stone-plus:auth'

interface PersistedAuth {
  token: string | null
  currentUser: AuthUser | null
}

function loadFromStorage(): PersistedAuth {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (!raw) return { token: null, currentUser: null }
    const parsed = JSON.parse(raw) as Partial<PersistedAuth>
    if (typeof parsed.token !== 'string' || !parsed.currentUser) {
      return { token: null, currentUser: null }
    }
    return { token: parsed.token, currentUser: parsed.currentUser }
  } catch {
    // corrupt JSON / quota error → 安全兜底为未登录
    return { token: null, currentUser: null }
  }
}

function persist(state: PersistedAuth) {
  if (state.token == null || state.currentUser == null) {
    localStorage.removeItem(STORAGE_KEY)
  } else {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(state))
  }
}

export const useAuthStore = defineStore('auth', () => {
  const token = ref<string | null>(null)
  const currentUser = ref<AuthUser | null>(null)
  /** 当前用户权限点全集 (登录 / /auth/me 写入, 登出清空). */
  const permissions = ref<string[]>([])
  const initialized = ref(false)

  /**
   * 首次会话恢复 (restore → /auth/me) 的完成 promise.
   * <p>非 Promise 状态, 仅作时序挂钩: 路由守卫在权限点 ({@code requiredPerm}) 判定前
   * 必须 {@link whenReady}, 否则刷新页面时 permissions 尚未就绪, 守卫会把已登录用户误判 403.
   * 无持久化会话时 resolve 立即返回.
   */
  let readyPromise: Promise<void> = Promise.resolve()

  // ============== Getters ==============

  const isAuthenticated = computed(() => token.value != null && currentUser.value != null)
  /** 绑定角色码集 (v3: casbin g 行; 未登录或列表接口返回时为 null). */
  const roles = computed<readonly string[] | null>(() => currentUser.value?.roles ?? null)
  const status = computed(() => currentUser.value?.status ?? null)
  /**
   * 待审批用户 (v3: 原 isGuest — GUEST 角色已随 V3 退役, 语义等价物是 status).
   * <p>待审批用户无任何业务权限点 (新注册零绑定), 守卫将其锁在 {@code /pending}.
   */
  const isPendingApproval = computed(() => status.value === 'PENDING_APPROVAL')

  /**
   * 是否拥有指定权限点 (SPEC_PERMISSION_SYSTEM §1 目录编码, 如 'host:view').
   * <p>未登录返回 false; 无特殊角色特判 — ADMIN 万能是后端继承链的自然结果 (D4).
   */
  function hasPermission(perm: string): boolean {
    if (currentUser.value == null) return false
    return permissions.value.includes(perm)
  }

  // ============== Actions ==============

  /**
   * 从 localStorage 恢复 (启动期 App.vue onMounted 调一次). 不阻塞首屏.
   * <p>恢复出 token 后立即异步拉一次 {@code /auth/me} — 持久化只存 token + user,
   * permissions 必须现拉补齐; 失败时 fetchMe 内部 clearAuth 兜底.
   * 拉取的 promise 存入 {@link readyPromise}, 路由守卫在权限点判定前 {@link whenReady} 等待.
   */
  function restore() {
    const loaded = loadFromStorage()
    token.value = loaded.token
    currentUser.value = loaded.currentUser
    initialized.value = true
    if (loaded.token && loaded.currentUser) {
      // 不 await (不阻塞首屏); 守卫经 whenReady 等这一次拉取, 401 由 fetchMe 内 clearAuth 兜底
      readyPromise = fetchMe()
        .catch(() => {
          /* fetchMe 已 clearAuth */
        })
        .then(() => undefined)
    }
  }

  /**
   * 等待首次会话恢复 (/auth/me) 完成 — 路由守卫在 requiredPerm 判定前调用.
   * <p>see {@link readyPromise}; 无在途恢复时立即 resolve, 登录后调用零开销.
   */
  function whenReady(): Promise<void> {
    return readyPromise
  }

  /** 设置鉴权状态 + 持久化. 登录成功时调. */
  function setAuth(newToken: string, user: AuthUser, newPermissions: readonly string[] = []) {
    token.value = newToken
    currentUser.value = user
    permissions.value = [...newPermissions]
    persist({ token: newToken, currentUser: user })
  }

  /** 清鉴权状态 + 持久化. 401 拦截 / 踢 session / 主动登出时调. */
  function clearAuth() {
    token.value = null
    currentUser.value = null
    permissions.value = []
    persist({ token: null, currentUser: null })
  }

  /** 登录. 成功 → setAuth; 返回 LoginResponse 给调用方 (由 View 决定跳哪儿). */
  async function login(req: LoginRequest): Promise<LoginResponse> {
    const resp = await authApi.login(req)
    // LoginResponse 只含 token / userId / username / roles / status / permissions,
    // currentUser 字段补全用 LoginResponse 投影 (其他字段 = null; v3: role → roles[]).
    const user: AuthUser = {
      id: resp.userId,
      username: resp.username,
      email: null,
      phone: null,
      roles: resp.roles ?? [],
      status: resp.status,
      lastLoginAt: null,
      lastLoginIp: null,
      createTime: ''
    }
    setAuth(resp.token, user, resp.permissions ?? [])
    return resp
  }

  /** 注册. 不自动登录 — 返回 UserVO 让 View 跳 /login 让用户手动登入. */
  async function register(req: RegisterRequest): Promise<AuthUser> {
    return authApi.register(req)
  }

  /** 登出. 幂等: api 失败也清前端. 路由跳转由 caller 决定 (避免在 action 内调用 useRouter 丢失 inject 上下文). */
  async function logout() {
    try {
      await authApi.logout()
    } catch {
      // 忽略 — 前端清 token 即可, 用户体验上仍视为已登出
    }
    clearAuth()
  }

  /** 拉自己信息 (含 permissions). 失败 → clearAuth (token 已失效). */
  async function fetchMe(): Promise<AuthUser> {
    try {
      const user = await authApi.getMe()
      currentUser.value = user
      permissions.value = user.permissions ?? []
      // 保留 token, 持久化只更新 currentUser
      if (token.value) persist({ token: token.value, currentUser: user })
      return user
    } catch (e) {
      clearAuth()
      throw e
    }
  }

  /**
   * 改自己密码. 后端成功后踢该用户所有 session — 前端必须主动 clearAuth (路由跳转由 caller 决定).
   * <p>返回更新后的 user; 调用方拿到结果后通常 push /login.
   */
  async function changePassword(req: ChangePasswordRequest): Promise<AuthUser> {
    const user = await authApi.changePassword(req)
    clearAuth()
    return user
  }

  /** 改自己邮箱 / 手机 — 同 {@link changePassword} 踢 session 语义. */
  async function updateProfile(req: UpdateProfileRequest): Promise<AuthUser> {
    const user = await authApi.updateProfile(req)
    clearAuth()
    return user
  }

  return {
    // state
    token,
    currentUser,
    permissions,
    initialized,
    // getters
    isAuthenticated,
    roles,
    status,
    isPendingApproval,
    // actions
    restore,
    whenReady,
    setAuth,
    clearAuth,
    hasPermission,
    login,
    register,
    logout,
    fetchMe,
    changePassword,
    updateProfile
  }
})

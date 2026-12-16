import { get, post, put } from '@/utils/request'
import { API } from '@/constants/api'
import type { UserStatus } from '@/constants/enums'

import type { components } from './schema'

type R<T> = { [K in keyof T]-?: T[K] }

/**
 * ⚠️ AuthUser 保留手写: 后端 email/phone 可空, schema 不表达 null (string?),
 * 且 store (stores/auth.ts) 与多处测试依赖 `email: null` 语义 — 属定制类型.
 * 其余类型从 schema.d.ts 派生 (2026-09-01 gen:api 后已含 user 包契约).
 * <p>角色体系 v3 (SPEC_PERMISSION_SYSTEM §0.2 V4): {@code role} 列已删除,
 * 契约全面 {@code roles: string[]} 化 (绑定真相源 = casbin g 行; 空数组 = 未绑定任何角色).
 */

/** 鉴权用户 VO (来自 {@code UserVO}); email/phone 可为 null. */
export interface AuthUser {
  id: string
  username: string
  email: string | null
  phone: string | null
  /** 绑定角色码集 (casbin g 行; 可为空 = 未绑定). 展示名走 constants/roles.ts 投影. */
  roles: string[]
  status: UserStatus
  lastLoginAt: string | null
  lastLoginIp: string | null
  createTime: string
  /**
   * 权限点全集 (SPEC_PERMISSION_SYSTEM D15) — 仅 {@code GET /auth/me} 填充,
   * 列表/管理接口恒缺省; 前端以它驱动守卫 / 菜单 / v-permission.
   */
  permissions?: string[] | null
}

/** 登录响应 — schema 派生 */
export type LoginResponse = R<components['schemas']['LoginResponse']>

// ============== 请求参数 ==============

/** 注册请求 — schema 派生 (后端 @NotBlank: phone 必填). */
export type RegisterRequest = components['schemas']['RegisterRequest']

/** 登录请求 — schema 派生 */
export type LoginRequest = components['schemas']['LoginRequest']

/** 改自己密码 — schema 派生 */
export type ChangePasswordRequest = components['schemas']['ChangePasswordRequest']

/** 改自己邮箱 / 手机 (null 字段不改) — schema 派生 + Override phone 允许 null */
export type UpdateProfileRequest = Omit<components['schemas']['UpdateProfileRequest'], 'phone'> & {
  phone?: string | null
}

/** 登录审计 VO — schema 派生 */
export type LoginLogVO = R<components['schemas']['LoginLogVO']>

// ============== 接口实现 ==============

/** 用户注册 (返回 UserVO, 不自动登录). */
export const register = (req: RegisterRequest) => post<AuthUser>(API.AUTH_REGISTER, req)

/** 用户登录 (返回 LoginResponse, 含 token). */
export const login = (req: LoginRequest) => post<LoginResponse>(API.AUTH_LOGIN, req)

/** 登出 (幂等). */
export const logout = () => post<void>(API.AUTH_LOGOUT)

/** 拉自己信息 (含 GUEST, 用于 30s 轮询 /pending 页状态变更). */
export const getMe = () => get<AuthUser>(API.AUTH_ME)

/** 改自己邮箱 / 手机 (踢全部 session). */
export const updateProfile = (req: UpdateProfileRequest) => put<AuthUser>(API.AUTH_PROFILE, req)

/** 改自己密码 (踢全部 session). */
export const changePassword = (req: ChangePasswordRequest) =>
  put<AuthUser>(API.AUTH_PASSWORD, req)
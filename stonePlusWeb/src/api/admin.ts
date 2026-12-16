import { del, get, post, put } from '@/utils/request'
import { API } from '@/constants/api'
import type { LoginFailureReason } from '@/constants/enums'
import type { PageResult } from '@/types/api'
import type { AuthUser, LoginLogVO } from './auth'

import type { components } from './schema'

type R<T> = { [K in keyof T]-?: T[K] }

/**
 * 管理员域 DTO — schema.d.ts 派生 (2026-09-01 gen:api 后已含 user 包 admin 子包契约).
 * <p>说明: UserVO 与 {@link AuthUser} 同形; 请求中 phone 允许 null (页面传 null 表示清空/不改),
 * schema 不表达 null → 用 Omit+Override 补. 其余直接派生.
 */

/** 用户 VO — 与 {@link AuthUser} 同形, admin 模块用 {@code UserVO} 命名. */
export type UserVO = AuthUser

// ============== 请求参数 ==============

/** 用户分页查询 (current/size + username/status/keyword 平铺; v3: role 参数已删除) — schema 派生 */
export type PageQueryOfUser = components['schemas']['PageQueryOfUser']

/**
 * 审批注册 — 角色多选 (v3: {@code roles: string[]}; 禁含 ADMIN (40_021);
 * 可空数组 = 零权限 ACTIVE 用户) — schema 派生
 */
export type ApproveUserRequest = components['schemas']['ApproveUserRequest']

/**
 * 管理员修改任意用户 — 字段均可选, 仅更新非 null 字段;
 * {@code status=LOCKED} 用于拒绝注册 / 锁定 (替代物理删除).
 * schema 派生 + Override phone 允许 null (页面传 null 清空).
 * <p>v3: role 字段已移除 — 角色分配统一走 {@code permission.ts} 的 assignUserRoles.
 */
export type UpdateUserRequest = Omit<components['schemas']['UpdateUserRequest'], 'phone'> & {
  phone?: string | null
}

// ============== 在线会话 / 登录审计 VO ==============

/** 在线会话 (token 已 mask 前 8 位; logoutReason 含 ADMIN_BATCH_KICK) — schema 派生 */
export type SessionVO = R<components['schemas']['SessionVO']>

/** 在线会话查询参数. */
export interface SessionPageParams {
  userId?: string
}

/** 登录审计查询参数. */
export interface LoginLogPageParams {
  username?: string
  success?: boolean
  userId?: string
  failureReason?: LoginFailureReason | null
  /** UTC ISO 字符串. */
  dateFrom?: string
  dateTo?: string
}

// ============== 用户管理接口 ==============

/** 分页查用户 (admin). */
export const pageUsers = (query: PageQueryOfUser = {}) =>
  get<PageResult<UserVO>>(API.ADMIN_USERS, { ...query })

/** 分页查待审核注册申请 (admin). */
export const listPending = (query: PageQueryOfUser = {}) =>
  get<PageResult<UserVO>>(API.ADMIN_USERS_PENDING, { ...query })

/** 审批注册 (PENDING_APPROVAL → ACTIVE + 绑定所选角色; 空数组 = 零权限). */
export const approveUser = (id: string, req: ApproveUserRequest) =>
  post<UserVO>(API.ADMIN_USERS_APPROVE(id), req)

/** 管理员修改任意用户 (拒绝注册 / 锁定 / 重置密码). */
export const updateUser = (id: string, req: UpdateUserRequest) =>
  put<UserVO>(API.ADMIN_USERS_UPDATE(id), req)

// v3: updateUserRole (PUT /admin/users/{id}/role) 已删除 —
// 角色分配统一走 permission.ts 的 assignUserRoles (多角色, g 行权威).

// ============== 在线会话 ==============

/** 在线会话列表 (logout_at IS NULL). */
export const pageSessions = (query: PageQueryOfUser = {}, params: SessionPageParams = {}) =>
  get<PageResult<SessionVO>>(API.ADMIN_SESSIONS, { ...query, ...params })

/** 强制下线 (幂等; 自杀类 — 当前 sessionId 自身禁用). */
export const killSession = (sessionId: string) =>
  del<void>(API.ADMIN_SESSIONS_KILL(sessionId))

/**
 * 批量踢出 login_at 早于 (now - olderThan) 的在线会话.
 *
 * @param olderThan 保留窗口, 如 '30d' / '72h' / '30m' (Spring DurationStyle; 后端校验 > 0)
 * @returns 被踢出的会话数
 */
export const kickSessionsBefore = (olderThan: string) =>
  post<number>(API.ADMIN_SESSIONS_KICK_BEFORE, undefined, { params: { olderThan } })

// ============== 登录审计 ==============

/** 登录审计分页 (含失败原因 / 日期范围). */
export const pageLoginLogs = (query: PageQueryOfUser = {}, params: LoginLogPageParams = {}) =>
  get<PageResult<LoginLogVO>>(API.ADMIN_LOGIN_LOGS, { ...query, ...params })

// re-export for admin views convenience
export type { LoginLogVO }
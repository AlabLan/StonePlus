import { del, get, post, put } from '@/utils/request'
import type { PageQuery, PageResult } from '@/types/api'
import { API } from '@/constants/api'

import type { components } from './schema'
import type { TaskVO } from './task'

type R<T> = { [K in keyof T]-?: T[K] }

// ============== VO / DTO — 类型从 schema.d.ts 派生 (2026-09-01 gen:api 后已含 schedule 契约) ==============

/** 目标过滤模式 (与后端 TargetFilter.TargetMode 对齐; SERVICE_REFERENCED 仅 checkSsh 可用) */
export type TargetMode = 'ALL' | 'SPECIFY' | 'LABEL' | 'EXPIRING_WITHIN' | 'SERVICE_REFERENCED'

/**
 * ⚠️ 手写保留: 非 SPECIFY 模式后端 record 显式存 `ids=null` (JSON 反序列化兼容),
 * 页面构造点也显式传 `{ mode: 'ALL', ids: null }` — schema 派生的 `ids?: string[]` 不接受 null,
 * 故本类型保留手写 (与 QuickAccountCreateRequest Override 同理的定制类型).
 */
export interface TargetFilter {
  mode: TargetMode
  /** ALL/EXPIRING_WITHIN/SERVICE_REFERENCED 模式: null; SPECIFY 模式: 非空数组 */
  ids: string[] | null
  /** EXPIRING_WITHIN 模式: 未来 N 天窗口 (1-365); 其他模式: null/缺省 */
  expireWithinDays?: number | null
  /** LABEL 模式: 非空数组 (账号类 op 用账号标签, collectHostInfo 用主机标签); 其他模式: null/缺省 */
  labelIds?: string[] | null
}

/** 调度详情 (含 Quartz 实时 next/last fire) — schema 派生 */
export type ScheduledTaskVO = R<components['schemas']['ScheduledTaskVO']>

/**
 * 创建请求 — schema 派生 + Override:
 * - `targetFilter` 保留手写 TargetFilter (schema 派生不接受 ids=null, 页面构造点显式传 null)
 * - 补 `enabled` (后端 record 有该字段, springdoc 漏; 页面会传)
 */
export type ScheduledTaskCreateRequest = Omit<
  components['schemas']['ScheduledTaskCreateRequest'],
  'targetFilter'
> & {
  targetFilter: TargetFilter
  enabled?: boolean
}

/** 更新请求 (PATCH 语义, null 字段不改) — schema 派生 + Override targetFilter (同上) */
export type ScheduledTaskUpdateRequest = Omit<
  components['schemas']['ScheduledTaskUpdateRequest'],
  'targetFilter'
> & {
  targetFilter?: TargetFilter
}

// ============== 查询参数 (PageQuery 之外的业务过滤) ==============

export interface SchedulePageParams {
  name?: string
  opName?: string
  enabled?: boolean
}

// ============== 列表 / 详情 ==============

export const pageSchedules = (query: PageQuery, params: SchedulePageParams = {}) =>
  get<PageResult<ScheduledTaskVO>>(API.SCHEDULE_PAGE, { ...query, ...params })

export const getSchedule = (id: string) => get<ScheduledTaskVO>(API.SCHEDULE_GET(id))

/** 可选操作列表 (后端 registry.names()) */
export const listScheduleOperations = () => get<string[]>(API.SCHEDULE_OPERATIONS)

// ============== CRUD ==============

export const createSchedule = (req: ScheduledTaskCreateRequest) =>
  post<ScheduledTaskVO>(API.SCHEDULE_CREATE, req)

export const updateSchedule = (id: string, req: ScheduledTaskUpdateRequest) =>
  put<ScheduledTaskVO>(API.SCHEDULE_UPDATE(id), req)

export const deleteSchedule = (id: string) => del<void>(API.SCHEDULE_DELETE(id))

export const enableSchedule = (id: string) => post<ScheduledTaskVO>(API.SCHEDULE_ENABLE(id))

export const disableSchedule = (id: string) => post<ScheduledTaskVO>(API.SCHEDULE_DISABLE(id))

/** 立即触发一次 (调试 / 手工验证用) */
export const triggerSchedule = (id: string) => post<void>(API.SCHEDULE_TRIGGER(id))

// ============== 执行历史 (按 scheduled_task_id 反查 task 表) ==============

export const listScheduleTasks = (id: string, query: PageQuery = {}) =>
  get<PageResult<TaskVO>>(API.SCHEDULE_TASKS(id), { ...query })

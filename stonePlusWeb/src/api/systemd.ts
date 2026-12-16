import { del, get, post, put } from '@/utils/request'
import type { LabelMatchMode, PageQuery, PageResult } from '@/types/api'
import { API } from '@/constants/api'
import type { SystemdServiceState } from '@/constants/enums'
import type { TaskVO } from './task'
import type { components } from './schema'

/**
 * systemd 服务纳管 API 层 (V10).
 *
 * ⚠️ 类型从 `schema.d.ts` 派生 (后端补 gen:api 后已含 systemd 契约, 不再手写).
 * 后端改 VO → 跑 gen:api → 自动跟随.
 */

type R<T> = { [K in keyof T]-?: T[K] }

// ============== 类型 (schema.d.ts 派生, 对齐后端 dto/SystemdServiceVO.java) ==============

export type SystemdServiceVO = R<components['schemas']['SystemdServiceVO']>
export type SystemdUnitEntry = R<components['schemas']['SystemdUnitEntry']>
export type SystemdServiceCreateRequest = components['schemas']['SystemdServiceCreateRequest']
export type SystemdServiceUpdateRequest = components['schemas']['SystemdServiceUpdateRequest']

// ============== 查询参数 ==============

export interface SystemdPageParams {
  hostId?: string
  accountId?: string
  state?: SystemdServiceState
  keyword?: string
  /** 服务标签多选 (labelMatch 控制交集/并集语义) */
  labelIds?: string[]
  /** ALL=同时含全部 / ANY=含任一; 后端默认 ALL */
  labelMatch?: LabelMatchMode
}

// ============== CRUD ==============

export const pageSystemd = (query: PageQuery, params: SystemdPageParams = {}) =>
  get<PageResult<SystemdServiceVO>>(API.SYSTEMD_PAGE, { ...query, ...params })

/** 全局按业务态分组计数 (清单页状态统计条; 后端固定全态键, 缺态补 0) */
export const getSystemdStateCounts = () =>
  get<Record<SystemdServiceState, number>>(API.SYSTEMD_STATE_COUNTS)

export const getSystemd = (id: string) => get<SystemdServiceVO>(API.SYSTEMD_GET(id))

export const createSystemd = (req: SystemdServiceCreateRequest) =>
  post<SystemdServiceVO>(API.SYSTEMD_CREATE, req)

/** 更新纳管 (白名单字段, null 不改; hostId 不可改) */
export const updateSystemd = (id: string, req: SystemdServiceUpdateRequest) =>
  put<SystemdServiceVO>(API.SYSTEMD_UPDATE(id), req)

/** 删除纳管 (RUNNING 状态后端拒绝, 先停再删) */
export const deleteSystemd = (id: string) => del<void>(API.SYSTEMD_DELETE(id))

// ============== 变更操作 (异步 task, 返回 taskId 立即 PENDING) ==============

export const startSystemd = (id: string) => post<TaskVO>(API.SYSTEMD_START(id))

export const stopSystemd = (id: string) => post<TaskVO>(API.SYSTEMD_STOP(id))

export const restartSystemd = (id: string) => post<TaskVO>(API.SYSTEMD_RESTART(id))

// ============== 同步探活 (阻塞返回最新状态; 失败也返 200, 原因见 lastSyncError) ==============

export const statusSyncSystemd = (id: string) =>
  post<SystemdServiceVO>(API.SYSTEMD_STATUS_SYNC(id))

// ============== 远端 unit 发现 (纳管创建页"选 unit"步骤数据源) ==============

export const discoverSystemdUnits = (req: { hostId: string; accountId: string }) =>
  post<SystemdUnitEntry[]>(API.SYSTEMD_DISCOVER_UNITS, req)

// ============== 服务标签 (1:n, 全量替换; 共用 process_label 标签定义) ==============

export const getSystemdLabels = (id: string) => get<string[]>(API.SYSTEMD_LABELS_GET(id))

/** 绑定服务标签 (1:n, 全量替换) — 传空数组即清空该服务全部标签 */
export const updateSystemdLabels = (id: string, labelIds: string[]) =>
  put<SystemdServiceVO>(API.SYSTEMD_LABELS_UPDATE(id), { labelIds })

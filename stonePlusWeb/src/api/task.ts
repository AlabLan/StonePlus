import { get, post } from '@/utils/request'
import type { PageQuery, PageResult } from '@/types/api'
import { API } from '@/constants/api'
import type { FailureCategory, TaskStatus } from '@/constants/enums'

import type { components } from './schema'

type R<T> = { [K in keyof T]-?: T[K] }

export type TaskVO = R<components['schemas']['TaskVO']>
export type TaskDetailVO = R<components['schemas']['TaskDetailVO']>

// ============== 查询参数 ==============

export interface TaskPageParams {
  opName?: string
  status?: TaskStatus
}

// ============== Task 列表 / 详情 / 取消 / 重试 ==============

export const pageTasks = (query: PageQuery, params: TaskPageParams = {}) =>
  get<PageResult<TaskVO>>(API.TASK_PAGE, { ...query, ...params })

export const getTaskDetail = (id: string) => get<TaskDetailVO>(API.TASK_GET(id))

export const cancelTask = (id: string) => post<void>(API.TASK_CANCEL(id))

/** 重试 FAILED 任务 — 操作者由后端从登录态取 (不再前端传). */
export const retryTask = (id: string) => post<TaskVO>(API.TASK_RETRY(id))

// ============== 账号检查子项 (check-items) ==============

/** 子项列表过滤参数 (success/ip/category) */
export interface ItemFilterParams {
  success?: boolean
  ip?: string
  category?: string
}

/** 账号检查子项 (list 不含 commandLog, detail 含) — schema 派生 */
export type AccountCheckItem = R<components['schemas']['AccountCheckItem']>

export const listCheckItemsByTask = (taskId: string, query: PageQuery = {}, filters: ItemFilterParams = {}) =>
  get<PageResult<AccountCheckItem>>(API.ACCOUNT_CHECK_ITEMS_BY_TASK, { taskId, ...query, ...filters })

export const listCheckItemsByAccount = (accountId: string, query: PageQuery = {}) =>
  get<PageResult<AccountCheckItem>>(API.ACCOUNT_CHECK_ITEMS_BY_ACCOUNT(accountId), { ...query })

export const getCheckItem = (itemId: string) =>
  get<AccountCheckItem>(API.ACCOUNT_CHECK_ITEM_GET(itemId))

// ============== 主机采集子项 (collect-items) ==============

/** 主机采集子项 (list 不含 commandLog, detail 含) — schema 派生 */
export type HostCollectItem = R<components['schemas']['HostCollectItem']>

export const listCollectItemsByTask = (taskId: string, query: PageQuery = {}, filters: ItemFilterParams = {}) =>
  get<PageResult<HostCollectItem>>(API.HOST_COLLECT_ITEMS_BY_TASK, { taskId, ...query, ...filters })

export const listCollectItemsByHost = (hostId: string, query: PageQuery = {}) =>
  get<PageResult<HostCollectItem>>(API.HOST_COLLECT_ITEMS_BY_HOST(hostId), { ...query })

export const getCollectItem = (itemId: string) =>
  get<HostCollectItem>(API.HOST_COLLECT_ITEM_GET(itemId))

// ============== 进程纳管子项 (process op-items) ==============

/** 进程纳管 op 子项 (list 不含 commandLog, detail 含) — schema 派生 */
export type ProcessOpItem = R<components['schemas']['ProcessOpItem']>

export const listProcessOpItemsByTask = (taskId: string, query: PageQuery = {}) =>
  get<PageResult<ProcessOpItem>>(API.PROCESS_OP_ITEMS_BY_TASK, { taskId, ...query })

export const getProcessOpItem = (itemId: string) =>
  get<ProcessOpItem>(API.PROCESS_OP_ITEM_GET(itemId))

// ============== systemd 纳管子项 (systemd op-items) ==============

/** systemd 纳管 op 子项 (systemdStart/Stop/Restart/StatusSync 共用; list 不含 commandLog, detail 含) */
export type SystemdOpItem = R<components['schemas']['SystemdOpItem']>

export const listSystemdOpItemsByTask = (taskId: string, query: PageQuery = {}) =>
  get<PageResult<SystemdOpItem>>(API.SYSTEMD_OP_ITEMS_BY_TASK, { taskId, ...query })

export const getSystemdOpItem = (itemId: string) =>
  get<SystemdOpItem>(API.SYSTEMD_OP_ITEM_GET(itemId))

// ============== 改密子项 (change-password items) ==============

/**
 * 改密子项 / 改密历史行 (后端 `ChangePasswordLogVO`).
 *
 * <p>单表多源: `source=HOST_SSH` 是主机侧真实改密 (走任务, 有 taskId), `PLATFORM_STORED` 是
 * 库内存储密码编辑 (不走任务, taskId 为 null) —— 后者此前完全没有审计, 现在与前者同一张表同一份视图.
 *
 * <p>**两个密文列不在类型里**: 后端查询投影永久排除它们 (可离线爆破的密码等价物),
 * 前端不定义也就无从误用. 类型手写, 待 `pnpm gen:api` 后可切 schema 派生.
 */
export interface ChangePasswordLogVO {
  id: string
  /** HOST_SSH 主机侧改密 / PLATFORM_STORED 库内存储密码编辑 */
  source: 'HOST_SSH' | 'PLATFORM_STORED'
  createTime: string
  accountId: string
  ip: string
  port: number
  username: string
  operator?: string | null
  executorAccountId?: string | null
  executorType?: string | null
  /** CHPASSWD / MANUAL_EDIT */
  strategy?: string | null
  result: 'SUCCESS' | 'FAILED'
  category?: FailureCategory | null
  /** 是否有 shadow 指纹级证据 (弱证据成功为 false) */
  verified?: boolean | null
  /** 平台密文是否已同步为新密码 */
  ciphertextSynced?: boolean | null
  message?: string | null
  beforeExpireTime?: string | null
  beforeNeverExpire?: boolean | null
  afterExpireTime?: string | null
  afterNeverExpire?: boolean | null
  /** 命令记录 JSON — 仅详情接口返回 (列表投影排除大字段) */
  commandLog?: string | null
}

export const listChangePasswordItemsByTask = (taskId: string, query: PageQuery = {}) =>
  get<PageResult<ChangePasswordLogVO>>(API.ACCOUNT_CHANGE_PASSWORD_ITEMS_BY_TASK, { taskId, ...query })

/** 单条详情 (含命令记录; 仍不含两列密文) */
export const getChangePasswordItem = (itemId: string) =>
  get<ChangePasswordLogVO>(API.ACCOUNT_CHANGE_PASSWORD_ITEM_GET(itemId))

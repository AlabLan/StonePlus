import { del, get, post, put } from '@/utils/request'
import type { LabelMatchMode, PageQuery, PageResult } from '@/types/api'
import { API } from '@/constants/api'
import type { HostStatus } from '@/constants/enums'

// ============== VO / DTO — 全部从 openapi-typescript 生成的 schema 派生 ==============
// 后端改 VO → 跑 `pnpm gen:api` → 这里自动跟随; 不再手写漂移.

import type { components } from './schema'
import type { TaskVO } from './task'

type R<T> = { [K in keyof T]-?: T[K] }

/** VO (response) — 后端 Jackson 实际不返回 undefined, 前端按必填处理 */
export type HostVO = R<components['schemas']['HostDetailVO']>
/** Request — 保留 schema 的 optional, 前端表单字段允许不填 */
export type HostCreateRequest = components['schemas']['HostCreateRequest']
export type HostUpdateRequest = components['schemas']['HostUpdateRequest']
export type HostCollectFilterRequest = components['schemas']['HostCollectFilterRequest']

// ============== 查询参数 (PageQuery 之外的业务过滤) ==============

export interface HostPageParams {
  /** 模糊匹配 ip / hostname / 架构 / 发行版 / 版本 */
  keyword?: string
  labelIds?: string[]
  status?: HostStatus
  /** ALL=同时含全部 / ANY=含任一; 后端默认 ANY (对齐历史 OR 语义) */
  labelMatch?: LabelMatchMode
  /**
   * 资产档位筛选 —— 取值是 `constants/enums.ts` 里 `CPU_CORE_BUCKETS` / `MEMORY_BUCKETS` /
   * `DISK_BUCKETS` 的 `key` (如 `17_32` / `100_200G` / `1_10T`), 与工作台看板分档同源;
   * 传 `UNKNOWN` 即"只看未采集主机"。不传为不筛。
   */
  cpuBucket?: string
  memoryBucket?: string
  diskBucket?: string
  /**
   * 架构 / 发行版 / 版本 —— **精确等值**筛选 (不是模糊), 取值来自 {@link getHostFilterOptions};
   * 发行版与版本成对使用构成 `uos 20`。与 keyword 的模糊匹配是两条并行入口:
   * 一个回答"只看 kylin V10", 一个回答"随手搜一下"。
   */
  arch?: string
  osDistribution?: string
  osVersion?: string
}

/** 筛选项候选值 (对应后端 `HostFilterOptionsVO`; 待 gen:api 后可切 schema 派生) */
export interface HostFilterOptionsVO {
  arch: string[]
  osVersions: { distribution: string; version: string }[]
}

// ============== 列表 / 详情 ==============

export const pageHosts = (query: PageQuery, params: HostPageParams = {}) =>
  get<PageResult<HostVO>>(API.HOST_PAGE, { ...query, ...params })

/**
 * 列表筛选下拉的候选值 —— 架构与发行版是**数据驱动**的选项 (新纳管一批别的架构就该出现),
 * 不像档位那样是固定常量数组, 所以必须问后端。只含真实采集到的值, 空库返回空数组。
 */
export const getHostFilterOptions = () => get<HostFilterOptionsVO>(API.HOST_FILTER_OPTIONS)

// 主机下拉/选机/id→名映射已随 OPTIONS 通道统一 (SPEC_OPTION_CHANNEL §4.3) —
// 一律走 src/api/options.ts 的 queryOptions('host', {scope}) 或 useHostOptions

export const getHost = (id: string) => get<HostVO>(API.HOST_GET(id))

// ============== CRUD ==============

export const createHost = (req: HostCreateRequest, labelIds?: string[]) =>
  post<HostVO>(API.HOST_CREATE, req, { params: labelIds ? { labelIds } : undefined })

export const updateHost = (id: string, req: HostUpdateRequest, labelIds?: string[]) =>
  put<HostVO>(API.HOST_UPDATE(id), req, { params: labelIds ? { labelIds } : undefined })

export const deleteHost = (id: string) => del<void>(API.HOST_DELETE(id))

// ============== 运维操作 (异步, 返回 taskVO) ==============

export const collectHostInfoSingle = (id: string, accountId?: string) =>
  post<TaskVO>(API.HOST_COLLECT_SINGLE(id), null, {
    params: accountId ? { accountId } : undefined
  })

export const collectHostInfoBatch = (req: HostCollectFilterRequest) =>
  post<TaskVO>(API.HOST_COLLECT_BATCH, req)

export const collectHostInfoAll = (req?: HostCollectFilterRequest) =>
  post<TaskVO>(API.HOST_COLLECT_ALL, req ?? {})

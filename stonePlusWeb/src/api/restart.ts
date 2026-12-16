import { del, get, post } from '@/utils/request'
import type { PageQuery, PageResult } from '@/types/api'
import { API } from '@/constants/api'

/**
 * 服务重启 API (SPEC_RESTART §5) — /restart/* 独立域, 发版重启段的独立入口.
 * <p>
 * 类型为手写接口: 新端点尚未进 openapi schema (gen:api 需要 dev 后端起并重新生成),
 * 字段与后端 restart/dto VO record 一一镜像; 下次 gen:api 后可切换 schema 派生
 * (recreate-failed 端点先例: 纯字符串路径无类型影响)。
 * 可选性按后端 VO 真实可空面剥 — 全局 non_null 序列化, 值为 null 的键整个缺席。
 */

// ============ 重启单 ============

/** 重启单行 VO (列表页 + 详情页共用)。可空面: 服务集被删、名字选填、起止与耗时未开始前缺席 */
export interface RestartTaskVO {
  id: string
  serviceId: string
  serviceName?: string
  name?: string
  scopeType: 'ALL' | 'CLUSTER' | 'CUSTOM'
  scopeJson?: string
  batchCount: number
  verifyProbeCount: number
  rollingIntervalSeconds: number
  stopMode?: 'GRACEFUL' | 'FORCE'
  stopObserveSeconds?: number
  status: 'DRAFT' | 'RUNNING' | 'SUCCESS' | 'PARTIAL' | 'FAILED' | 'CANCELLED'
  totalCount: number
  successCount: number
  failedCount: number
  skippedCount: number
  cancelledCount: number
  errorMessage?: string
  startedAt?: string
  finishedAt?: string
  durationMs?: number
  operator?: string
  createTime?: string
}

/** 批次行 VO。name (重启单元名) 与起止时间可空 */
export interface RestartBatchVO {
  id: string
  restartId: string
  seq: number
  name?: string
  itemCount: number
  status: 'PENDING' | 'RUNNING' | 'DONE' | 'FAILED' | 'SKIPPED'
  startedAt?: string
  finishedAt?: string
  createTime?: string
}

/** 重启单详情 (task + 批次列表 seq 升序) */
export interface RestartTaskDetailVO {
  task: RestartTaskVO
  batches: RestartBatchVO[]
}

// ============ 实例行 ============

/** 实例行 VO (冻结快照)。可空面: processName 联查 miss / stage·failStage·errorCategory·
 *  errorMessage 未执行前缺席 / 起止与耗时未开始前缺席 */
export interface RestartItemVO {
  id: string
  restartId: string
  batchId: string
  rowNum: number
  processId: string
  processName?: string
  ip: string
  username: string
  deployPath: string
  clusters: string[]
  status: 'PENDING' | 'RUNNING' | 'SUCCESS' | 'FAILED' | 'SKIPPED' | 'CANCELLED'
  stage?: 'STOP' | 'START' | 'VERIFY'
  failStage?: 'STOP' | 'START' | 'VERIFY'
  errorCategory?: string
  errorMessage?: string
  stageStatesJson?: string
  durationMs?: number
  startedAt?: string
  finishedAt?: string
  createTime?: string
}

/** 行详情全量 (命令日志大列) */
export interface RestartItemDetailVO {
  item: RestartItemVO
  commandLog?: string
}

/** 阶段全景单阶段条目 (stageStatesJson 的值, 后端 StageTimeline.Entry 三字段) */
export interface StageStateEntry {
  status: 'RUNNING' | 'SUCCESS' | 'FAILED'
  startedAt?: string
  finishedAt?: string
}
export type RestartStageStates = Partial<Record<'STOP' | 'START' | 'VERIFY', StageStateEntry>>

// ============ 请求类型 ============

export interface RestartScopeSpec {
  type: 'ALL' | 'CLUSTER' | 'CUSTOM'
  clusterIds?: string[]
  processIds?: string[]
}

export interface RestartTaskCreateRequest {
  serviceId: string
  name?: string
  scope: RestartScopeSpec
  verifyProbeCount?: number
  rollingIntervalSeconds?: number
  stopMode?: 'GRACEFUL' | 'FORCE'
  stopObserveSeconds?: number
}

export interface RestartTaskPageParams {
  serviceId?: string
  status?: string
  keyword?: string
}

export interface RestartItemPageParams {
  batchId?: string
  status?: string
}

// ============ API ============

export const pageRestartTasks = (query: PageQuery, params: RestartTaskPageParams = {}) =>
  get<PageResult<RestartTaskVO>>(API.RESTART_TASK_PAGE, { ...query, ...params })

export const getRestartTask = (id: string) => get<RestartTaskDetailVO>(API.RESTART_TASK_GET(id))

export const createRestartTask = (req: RestartTaskCreateRequest) =>
  post<RestartTaskVO>(API.RESTART_TASK_CREATE, req)

/** 开始重启 (CAS DRAFT→RUNNING; 先停止现有进程红线由前端确认框承担) */
export const startRestartTask = (id: string) => post<void>(API.RESTART_TASK_START(id))

/** 取消 (三层; 仅 RUNNING 可取消) */
export const cancelRestartTask = (id: string) => post<void>(API.RESTART_TASK_CANCEL(id))

/** 删除重启单 (仅 DRAFT/终态; 30_180 拦截) */
export const deleteRestartTask = (id: string) => del<void>(API.RESTART_TASK_DELETE(id))

export const pageRestartItems = (id: string, query: PageQuery, params: RestartItemPageParams = {}) =>
  get<PageResult<RestartItemVO>>(API.RESTART_TASK_ITEMS(id), { ...query, ...params })

export const getRestartItem = (id: string, itemId: string) =>
  get<RestartItemDetailVO>(API.RESTART_TASK_ITEM_GET(id, itemId))

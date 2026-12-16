import { get, post } from '@/utils/request'
import type { PageQuery, PageResult } from '@/types/api'
import { API } from '@/constants/api'

/**
 * 服务导入 API (V21 一期: 导入建草稿).
 * <p>
 * 类型暂手写对齐后端 {@code ProcessImportTaskVO / ProcessImportRowVO}
 * (file.ts 同款先例, 跑 gen:api 后可切 schema 派生).
 * 任务状态值集与账号导入一致 (PENDING/PROCESSING/SUCCESS/FAILED/PARTIAL),
 * 前端复用 IMPORT_TASK_STATUS_META; 行状态为 SUCCESS/SKIPPED/FAILED 子集,
 * 复用 IMPORT_ROW_STATUS_META (无 OVERWRITTEN).
 */

export interface ProcessImportTaskVO {
  id: string
  status: 'PENDING' | 'PROCESSING' | 'SUCCESS' | 'FAILED' | 'PARTIAL'
  totalRows: number
  successCount: number
  skipCount: number
  failCount: number
  /** 二期「自动匹配+绑定」选项快照; 一期恒 false */
  autoMatch: boolean
  fileName: string
  operator: string
  createTime: string
  finishedAt: string
}

export interface ProcessImportRowVO {
  id: string
  rowNum: number
  ip: string
  username: string
  serviceName: string
  entryMode: 'RUNNING' | 'PENDING'
  status: 'SUCCESS' | 'SKIPPED' | 'FAILED'
  /** 失败原因 (含下一步指引) */
  errorMessage: string
  /** 创建成功但有说明 (标签自动创建 / 绑定失败降级) */
  warningMessage: string
  hostId: string
  accountId: string
  /** 非空时渲染跳服务详情链接 */
  processId: string
  /** 二期: 自动绑定任务链接; 一期恒空 */
  bindTaskId: string
  createTime: string
}

/**
 * 下载模板 (blob) — 必须走 axios 带 Authorization header,
 * 原生 <a> 直链会被 @RequiresRole 鉴权 401 (同账号导入).
 */
export async function downloadProcessImportTemplate(): Promise<Blob> {
  return get<Blob>(API.PROCESS_IMPORT_TEMPLATE, undefined, { responseType: 'blob' })
}

/** 上传 Excel 同步导入 (后端纯 DB 处理, 返回时任务已到终态) */
export function uploadProcessImportFile(file: File): Promise<ProcessImportTaskVO> {
  const form = new FormData()
  form.append('file', file)
  return post<ProcessImportTaskVO>(API.PROCESS_IMPORT_UPLOAD, form, {
    headers: { 'Content-Type': 'multipart/form-data' }
  })
}

export const pageProcessImportTasks = (query: PageQuery = {}) =>
  get<PageResult<ProcessImportTaskVO>>(API.PROCESS_IMPORT_LIST, { ...query })

export const listProcessImportRows = (taskId: string) =>
  get<ProcessImportRowVO[]>(API.PROCESS_IMPORT_ROWS(taskId))

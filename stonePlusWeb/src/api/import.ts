import { get, post } from '@/utils/request'
import type { PageQuery, PageResult } from '@/types/api'
import { API } from '@/constants/api'

import type { components } from './schema'

type R<T> = { [K in keyof T]-?: T[K] }

export type AccountImportTaskVO = R<components['schemas']['AccountImportTaskVO']>
export type AccountImportRowVO = R<components['schemas']['AccountImportRowVO']>
// 不包装的 Request 类型这里没有, 模板上传用 FormData

/**
 * 下载模板 (blob) — 必须走 axios 带 Authorization header.
 * <p>
 * 不能用原生 {@code <a href>} 直链: a 标签请求不会携带 JWT token,
 * 而 {@code /accounts/import/template} 在 {@code @RequiresRole} 鉴权下, 会 401
 * (浏览器报 "服务器发回一个错误: 401 Unauthorized").
 */
export async function downloadImportTemplate(): Promise<Blob> {
  return get<Blob>(API.IMPORT_TEMPLATE, undefined, { responseType: 'blob' })
}

/** 上传 Excel, 走 multipart/form-data */
export function uploadImportFile(file: File): Promise<AccountImportTaskVO> {
  const form = new FormData()
  form.append('file', file)
  return post<AccountImportTaskVO>(API.IMPORT_UPLOAD, form, {
    headers: { 'Content-Type': 'multipart/form-data' }
  })
}

export const pageImportTasks = (query: PageQuery = {}) =>
  get<PageResult<AccountImportTaskVO>>(API.IMPORT_LIST, { ...query })

export const listImportRows = (taskId: string) =>
  get<AccountImportRowVO[]>(API.IMPORT_ROWS(taskId))

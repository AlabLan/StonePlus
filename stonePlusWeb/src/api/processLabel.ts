import { del, get, post, put } from '@/utils/request'
import type { PageQuery, PageResult } from '@/types/api'
import { API } from '@/constants/api'

import type { components } from './schema'

type R<T> = { [K in keyof T]-?: T[K] }

export type ProcessLabelVO = R<components['schemas']['ProcessLabelVO']>
export type ProcessLabelCreateRequest = components['schemas']['ProcessLabelCreateRequest']
export type ProcessLabelUpdateRequest = components['schemas']['ProcessLabelUpdateRequest']
export type ProcessLabelBindRequest = components['schemas']['ProcessLabelBindRequest']

export interface ProcessLabelPageParams {
  keyword?: string
}

export const pageProcessLabels = (query: PageQuery, params: ProcessLabelPageParams = {}) =>
  get<PageResult<ProcessLabelVO>>(API.PROCESS_LABEL_PAGE, { ...query, ...params })

// 服务标签下拉已随 OPTIONS 通道统一 (SPEC_OPTION_CHANNEL §4.3) — 走 useProcessLabelOptions

export const getProcessLabel = (id: string) => get<ProcessLabelVO>(API.PROCESS_LABEL_GET(id))

export const createProcessLabel = (req: ProcessLabelCreateRequest) =>
  post<ProcessLabelVO>(API.PROCESS_LABEL_CREATE, req)

export const updateProcessLabel = (id: string, req: ProcessLabelUpdateRequest) =>
  put<ProcessLabelVO>(API.PROCESS_LABEL_UPDATE(id), req)

export const deleteProcessLabel = (id: string) => del<void>(API.PROCESS_LABEL_DELETE(id))

export const getProcessLabelUsage = (id: string) => get<number>(API.PROCESS_LABEL_USAGE(id))

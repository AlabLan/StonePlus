import { del, get, post, put } from '@/utils/request'
import type { PageQuery, PageResult } from '@/types/api'
import { API } from '@/constants/api'

import type { components } from './schema'

type R<T> = { [K in keyof T]-?: T[K] }

export type HostLabelVO = R<components['schemas']['HostLabelVO']>
export type HostLabelCreateRequest = components['schemas']['HostLabelCreateRequest']
export type HostLabelUpdateRequest = components['schemas']['HostLabelUpdateRequest']

export interface HostLabelPageParams {
  keyword?: string
}

export const pageHostLabels = (query: PageQuery, params: HostLabelPageParams = {}) =>
  get<PageResult<HostLabelVO>>(API.HOST_LABEL_PAGE, { ...query, ...params })

// 主机标签下拉已随 OPTIONS 通道统一 (SPEC_OPTION_CHANNEL §4.3) — 走 useHostLabelOptions

export const getHostLabel = (id: string) => get<HostLabelVO>(API.HOST_LABEL_GET(id))

export const createHostLabel = (req: HostLabelCreateRequest) => post<HostLabelVO>(API.HOST_LABEL_CREATE, req)

export const updateHostLabel = (id: string, req: HostLabelUpdateRequest) =>
  put<HostLabelVO>(API.HOST_LABEL_UPDATE(id), req)

export const deleteHostLabel = (id: string) => del<void>(API.HOST_LABEL_DELETE(id))

export const getHostLabelUsage = (id: string) => get<number>(API.HOST_LABEL_USAGE(id))

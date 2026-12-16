import { del, get, post, put } from '@/utils/request'
import type { PageQuery, PageResult } from '@/types/api'
import { API } from '@/constants/api'

import type { components } from './schema'

type R<T> = { [K in keyof T]-?: T[K] }

export type AccountLabelVO = R<components['schemas']['AccountLabelVO']>
export type AccountLabelCreateRequest = components['schemas']['AccountLabelCreateRequest']
export type AccountLabelUpdateRequest = components['schemas']['AccountLabelUpdateRequest']

export interface AccountLabelPageParams {
  keyword?: string
}

export const pageAccountLabels = (query: PageQuery, params: AccountLabelPageParams = {}) =>
  get<PageResult<AccountLabelVO>>(API.ACCOUNT_LABEL_PAGE, { ...query, ...params })

// 账号标签下拉已随 OPTIONS 通道统一 (SPEC_OPTION_CHANNEL §4.3) — 走 useAccountLabelOptions

export const getAccountLabel = (id: string) => get<AccountLabelVO>(API.ACCOUNT_LABEL_GET(id))

export const createAccountLabel = (req: AccountLabelCreateRequest) =>
  post<AccountLabelVO>(API.ACCOUNT_LABEL_CREATE, req)

export const updateAccountLabel = (id: string, req: AccountLabelUpdateRequest) =>
  put<AccountLabelVO>(API.ACCOUNT_LABEL_UPDATE(id), req)

export const deleteAccountLabel = (id: string) => del<void>(API.ACCOUNT_LABEL_DELETE(id))

export const getAccountLabelUsage = (id: string) => get<number>(API.ACCOUNT_LABEL_USAGE(id))

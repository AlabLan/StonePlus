/**
 * 后端统一响应包装 {@code Result<T>} (record 类型).
 * <p>见 {@code io.github.alablan.stoneplus.common.response.Result}.
 */
export interface Result<T> {
  code: number
  message: string
  data: T
  timestamp: number
}

/**
 * 后端分页结果 {@code PageResult<T>} (record 类型).
 * <p>见 {@code io.github.alablan.stoneplus.common.base.PageResult}.
 */
export interface PageResult<T> {
  total: number
  current: number
  size: number
  pages: number
  records: T[]
  empty?: boolean
}

/**
 * 后端分页请求参数 {@code PageQuery} (record 类型, Spring 绑定).
 * <p>见 {@code io.github.alablan.stoneplus.common.base.PageQuery}.
 */
export interface PageQuery {
  current?: number
  size?: number
  orderBy?: string
  asc?: boolean
}

/**
 * 标签多选筛选匹配模式 (2026-09-09, 四个列表页共用).
 * <p>见 {@code io.github.alablan.stoneplus.common.enums.LabelMatchMode}:
 * ALL = 同时含全部所选标签 (交集) / ANY = 含任一 (并集, host/account 历史语义).
 */
export type LabelMatchMode = 'ALL' | 'ANY'

import type { AxiosRequestConfig } from 'axios'
import { get } from '@/utils/request'
import type { PageResult } from '@/types/api'
import type { LabelMatchMode } from '@/types/api'
import { API } from '@/constants/api'

/**
 * 引用数据统一查询通道 (SPEC_OPTION_CHANNEL §3) — `GET /options/{type}`.
 *
 * ⚠️ 过渡态手写类型: 按惯例类型应从 `schema.d.ts` (pnpm gen:api) 派生, 但 gen:api 需
 * 活着的 dev 后端且本轮与后端并行施工 — 故先按 SPEC §3.3/§3.4 手写 `OptionItem` +
 * 各类型 attrs 窄化接口, **lead 集成阶段跑 `pnpm gen:api` 后与本文件对齐校验、
 * 消除漂移 (届时可切 schema 派生)**.
 */

// ============== VO — SPEC §3.3 (字段白名单 fail-closed, attrs 只含 §3.4 白名单) ==============

/** OptionItemVO — 通道统一形状 (全类型同构投影) */
export interface OptionItem<Attrs = Record<string, unknown>> {
  /** 业务主键 */
  id: string
  /** 主展示名 (host=ip / account=username / *-label=name / process=name) */
  label: string
  /** 次展示 (host=hostname / account=ip / process=hostId; 无次展示的类型为 null) */
  subLabel?: string | null
  /** 状态枚举 name (host=HostStatus / process=纳管状态; 无状态的类型为 null) */
  status?: string | null
  /** 类型专属白名单字段 (SPEC §3.4), 见各 attrs 窄化接口 */
  attrs: Attrs
}

/** host attrs 白名单 (SPEC §3.4: osType, labelIds) */
export interface HostOptionAttrs {
  osType?: string | null
  labelIds?: string[]
}

/** account attrs 白名单 (SPEC §3.4: accountType, hostId, labelIds) */
export interface AccountOptionAttrs {
  accountType?: string | null
  hostId?: string | null
  labelIds?: string[]
}

/** label 类 (host-label / account-label / process-label) attrs 白名单 (SPEC §3.4: 以实体现有展示字段为准, id/name/color) */
export interface LabelOptionAttrs {
  color?: string | null
}

/** process attrs 白名单 (SPEC §3.4: status + 纳管状态下拉展示字段; 前端已无消费点) */
export interface ProcessOptionAttrs {
  status?: string | null
}

/** 常用类型别名 */
export type HostOption = OptionItem<HostOptionAttrs>
export type AccountOption = OptionItem<AccountOptionAttrs>
export type LabelOption = OptionItem<LabelOptionAttrs>

// ============== 查询参数 — SPEC §3.2 (统一参数 + provider supportedFilters) ==============

/** host scope 过滤 (SPEC §3.4: ENABLED=UNVERIFIED+VERIFIED; COLLECTABLE 再含 FAILED) */
export type HostOptionScope = 'ENABLED' | 'COLLECTABLE'

/** 统一查询参数 (keyword/ids/page/size) + 各 type 已知 supportedFilters */
export interface OptionQueryParams {
  /** 模糊匹配 (host: ip/hostname; account: username/ip; label: name) */
  keyword?: string
  /** 已选回填: 精确命中 id 集 (重复参数 `?ids=a&ids=b`); 与 keyword/filters 互斥时 ids 优先 */
  ids?: string[]
  /** 传了 page/size 任一即分页 → 响应 `PageResult<OptionItem>`; 都不传返回全量 List (cap 1000) */
  page?: number
  size?: number
  // ---- host filters (scope/status/labelIds) ----
  scope?: HostOptionScope
  status?: string
  /** host/account: 标签过滤 (后端契约 csv, 前端传数组, 这里连接) */
  labelIds?: string[]
  // ---- account filters (hostId/accountType/labelMatch) ----
  hostId?: string
  accountType?: string
  labelMatch?: LabelMatchMode
  // ---- release-artifact filter (ReleaseArtifactOptionProvider supportedFilters) ----
  serviceId?: string
  // ---- topo-service filter (TopoServiceOptionProvider supportedFilters) ----
  /** 业务域切片: 仅命中归属该域的服务集 (V35 SPEC_SERVICE_DOMAIN) */
  domainId?: string
}

/** 分页形态参数 (与 OptionQueryParams 仅语义区分, 供 overload 推断响应类型) */
export interface OptionPagedParams extends OptionQueryParams {
  page: number
  size?: number
}

// ============== 通道目录 — SPEC §3.1 (调试/前端契约用) ==============

/** OptionTypeMetaVO — 通道目录行 */
export interface OptionTypeMeta {
  type: string
  supportedFilters: string[]
  cap: number
  keywordHint?: string | null
}

// ============== API 函数 ==============

/**
 * 参数规整:
 * - `labelIds` 数组 → csv (SPEC §3.4 filters 契约; axios 默认数组序列化成 `x[]=` 键 Spring 不识别)
 * - `ids` 数组 → 重复参数 `?ids=a&ids=b` (SPEC §3.2 字面契约, axios 默认会加 `[]` 后缀, 需自管序列化)
 * - undefined/null/'' 不下发
 */
function buildOptionQuery(params: OptionQueryParams): {
  query: Record<string, unknown>
  config?: AxiosRequestConfig
} {
  const { ids, labelIds, ...rest } = params
  const query: Record<string, unknown> = {}
  for (const [k, v] of Object.entries(rest)) {
    if (v !== undefined && v !== null && v !== '') query[k] = v
  }
  if (labelIds && labelIds.length > 0) query.labelIds = labelIds.join(',')
  if (!ids || ids.length === 0) return { query }
  return {
    query,
    config: {
      paramsSerializer: {
        serialize: () =>
          new URLSearchParams([
            ...Object.entries(query).map(([k, v]) => [k, String(v)] as [string, string]),
            ...ids.map((id) => ['ids', id] as [string, string])
          ]).toString()
      }
    }
  }
}

/** 引用数据查询 (分页形态: 带 page → `PageResult<OptionItem<Attrs>>`) */
export function queryOptions<Attrs = Record<string, unknown>>(
  type: string,
  params: OptionPagedParams
): Promise<PageResult<OptionItem<Attrs>>>
/** 引用数据查询 (全量形态: 不带 page/size → `OptionItem<Attrs>[]`, cap 1000) */
export function queryOptions<Attrs = Record<string, unknown>>(
  type: string,
  params?: OptionQueryParams
): Promise<OptionItem<Attrs>[]>
export function queryOptions<Attrs = Record<string, unknown>>(
  type: string,
  params: OptionQueryParams = {}
): Promise<OptionItem<Attrs>[] | PageResult<OptionItem<Attrs>>> {
  const { query, config } = buildOptionQuery(params)
  return get(API.OPTIONS(type), query, config)
}

/** 通道目录: 已注册 type + 各自 supportedFilters + cap (调试/前端契约用) */
export const listOptionTypes = () => get<OptionTypeMeta[]>(API.OPTION_TYPES)

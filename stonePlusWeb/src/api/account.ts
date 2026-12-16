import { del, get, post, put } from '@/utils/request'
import type { LabelMatchMode, PageQuery, PageResult } from '@/types/api'
import { API } from '@/constants/api'
import type { AccountType, CheckType, FailureCategory, ProcessBusinessState } from '@/constants/enums'

import type { components } from './schema'
import type { TaskVO } from './task'

type R<T> = { [K in keyof T]-?: T[K] }

export type AccountDetailVO = R<components['schemas']['AccountDetailVO']>
export type AccountCheckLogVO = R<components['schemas']['AccountCheckLogVO']>

/**
 * 账号密码延期历史 (12 字段) — schema 派生 (2026-09-01 gen:api 后已含 ResetExpiryLogVO).
 * <p>
 * 字段语义:
 * <ul>
 *   <li>{@code createTime} — 写入时刻 (insert-only 表无 update_time)</li>
 *   <li>{@code accountId} — 被延期账号; {@code executorAccountId} — SSH 执行账号 (ROOT/SUDO 自延期时同 accountId; NORMAL 代操作时为同 host 特权账号; 快速失败路径可为 NULL)</li>
 *   <li>{@code result} — SUCCESS / FAILED; 成功才有 {@code strategy} (CHAGE_D / CHPASSWD)</li>
 *   <li>{@code category} — 失败分类 (FailureCategory.name() 字符串); 仅 FAILED 时非 NULL</li>
 *   <li>{@code message} — 错误信息或策略链失败汇总 (500 字符)</li>
 *   <li>{@code beforeExpireTime} + {@code beforeNeverExpire} — 延期前状态</li>
 *   <li>{@code afterExpireTime} + {@code afterNeverExpire} — 延期后状态 (resetExpiry 任务成功后在<em>同一连接</em>回查 chage -l 得到, ResultHandler 随记录落库; 回查失败时为 NULL/false, 实际值由 fan-out getExpireTime 写入 host_account_check_log 间接可见)</li>
 * </ul>
 * <strong>never 标记不变量</strong>: {@code beforeNeverExpire=true} ⇒ {@code beforeExpireTime=NULL}; {@code afterNeverExpire=true} ⇒ {@code afterExpireTime=NULL}.
 */
export type ResetExpiryLogVO = R<components['schemas']['ResetExpiryLogVO']>
export type { TaskVO } from './task'
export type HostAccountCreateRequest = components['schemas']['HostAccountCreateRequest']
export type HostAccountUpdateRequest = components['schemas']['HostAccountUpdateRequest']
export type AccountPasswordRequest = components['schemas']['AccountPasswordRequest']
/**
 * 快速创建账号 — schema 派生 + Override 补 `sshPort`
 * (后端 record 有该字段, springdoc 误漏; labelIds 已进 schema 不再补).
 */
export type QuickAccountCreateRequest = components['schemas']['QuickAccountCreateRequest'] & {
  sshPort?: number
}
export type AccountIdListFilterRequest = components['schemas']['AccountIdListFilterRequest']

// ============== 查询参数 ==============

export interface AccountPageParams {
  hostId?: string
  ip?: string
  accountType?: AccountType
  keyword?: string
  /** 最近一次 SSH 校验结果过滤: 'SUCCESS' | 'FAILED' | 'UNCHECKED' (未校验 = last_check_result IS NULL) */
  lastCheckResult?: 'SUCCESS' | 'FAILED' | 'UNCHECKED'
  /** 最近一次 SSH 校验失败分类细分 (仅 FAILED 行有值, 隐含按失败行过滤) */
  lastCheckCategory?: FailureCategory
  /** 账号标签 id 列表 (labelMatch 控制交集/并集语义) */
  labelIds?: string[]
  /** ALL=同时含全部 / ANY=含任一; 后端默认 ANY (对齐历史 OR 语义) */
  labelMatch?: LabelMatchMode
}

// ============== Account CRUD ==============

export const pageAccounts = (query: PageQuery, params: AccountPageParams = {}) =>
  get<PageResult<AccountDetailVO>>(API.ACCOUNT_PAGE, { ...query, ...params })

// 账号字典 (下拉框 / id→名称映射) 已随 OPTIONS 通道统一 (SPEC_OPTION_CHANNEL §4.3) —
// 一律走 src/api/options.ts 的 queryOptions('account', {hostId?}) 或 useAccountOptions

/** 临期账号分页 (N 天内过期, 含已过期; 基于最近一次过期时间查询快照) */
export const pageExpiringAccounts = (days: number, query: PageQuery = {}) =>
  get<PageResult<AccountDetailVO>>(API.ACCOUNT_EXPIRING, { days, ...query })

// ============== 服务引用账号 (SPEC_SERVICE_REFERENCED_ACCOUNTS) ==============
// 后端新 VO 尚未进 schema.d.ts（gen:api 需后端先起），首版手写（沿用 ChangePasswordTarget 先例）。
// ⚠️ 后端全局 default-property-inclusion: non_null —— 值为 null 的字段在 JSON 中会被**直接省略**。
// 因此下面写 `T | null` 的字段（username / hostIp / passwordExpireTime ...）运行时也可能是 undefined，
// 页面渲染一律用 `??` / 可选链兜底，不能直接 `.xxx` 取值或 `||` 之外的裸渲染。

/** 引用该账号的服务摘要（活跃优先排序，全部业务态都下发） */
export interface ServiceBriefVO {
  id: string
  name: string
  businessState: ProcessBusinessState
  hostIp: string | null
  /** 账号已删除时后端省略该字段 → 运行时 undefined；展示「未知账号」 */
  username: string | null
  /** username == null；为 true 时 username 必然缺失 */
  accountDeleted: boolean
}

/** 服务引用账号行：状态字段完整内嵌 AccountDetailVO，零口径漂移 */
export interface ServiceReferencedAccountVO {
  account: AccountDetailVO
  /** 活跃引用数：businessState ∈ {ACTIVE, READY} */
  activeServiceCount: number
  /** 全部引用数（含 DRAFT/STOPPED/FAILED/UNTRACKED） */
  totalServiceCount: number
  services: ServiceBriefVO[]
  /** 页级信息，每行同口径下发：引用了已删除账号的服务 */
  orphanServices: ServiceBriefVO[]
}

export interface ServiceReferencedPageParams {
  /** 只看有风险（后端粗过滤；前端仍按 §4.3 等级 6 兜底过滤 + 排序） */
  onlyRisk?: boolean
}

/** 服务引用账号分页；keyword 由前端本地过滤（后端契约只有 page/size/onlyRisk） */
export const pageServiceReferencedAccounts = (query: PageQuery = {}, params: ServiceReferencedPageParams = {}) =>
  get<PageResult<ServiceReferencedAccountVO>>(API.ACCOUNT_SERVICE_REFERENCED, { ...query, ...params })

/** 账号导出范围 — 与后端 {@code AccountExportScope} 枚举一一对应 (文件名片段同名) */
export type AccountExportScope = 'failed' | 'success' | 'all'

/**
 * 导出账号 Excel (blob, 高敏: 文件含明文密码; scope 决定范围: failed/success/all).
 * <p>
 * 必须走 axios 带 Authorization header (同 downloadImportTemplate —
 * 原生 <a> 直链不带 token 会 401); tz 传前端当前时区, 后端按它格式化时间列.
 */
export async function exportAccounts(scope: AccountExportScope, tz: string): Promise<Blob> {
  return get<Blob>(API.ACCOUNT_EXPORT, { scope, tz }, { responseType: 'blob' })
}

export const getAccount = (id: string) => get<AccountDetailVO>(API.ACCOUNT_GET(id))

/** 创建账号; labelIds 可选 (null/undefined 不传, 空数组 = 清空不打标签) */
export const createAccount = (hostId: string, req: HostAccountCreateRequest, labelIds?: string[]) =>
  post<AccountDetailVO>(API.ACCOUNT_CREATE, req, { params: { hostId, ...(labelIds ? { labelIds } : {}) } })

export const quickCreateAccount = (req: QuickAccountCreateRequest) =>
  post<AccountDetailVO>(API.ACCOUNT_QUICK_CREATE, req)

/** 更新账号; labelIds 为 undefined 不动, 空数组清空标签 */
export const updateAccount = (id: string, req: HostAccountUpdateRequest, labelIds?: string[]) =>
  put<AccountDetailVO>(API.ACCOUNT_UPDATE(id), req, { params: labelIds ? { labelIds } : undefined })

export const deleteAccount = (id: string) => del<void>(API.ACCOUNT_DELETE(id))

export const resetAccountPassword = (id: string, newPassword: string) =>
  put<void>(API.ACCOUNT_RESET_PASSWORD(id), { newPassword } satisfies AccountPasswordRequest)

// ============== Account Operation (异步, 返回 taskVO) ==============

export const checkSshSingle = (id: string) => post<TaskVO>(API.ACCOUNT_CHECK_SINGLE(id))

export const checkSshBatch = (req: AccountIdListFilterRequest) => post<TaskVO>(API.ACCOUNT_CHECK_BATCH, req)

export const checkSshAll = (req?: AccountIdListFilterRequest) =>
  post<TaskVO>(API.ACCOUNT_CHECK_ALL, req ?? {})

export const getExpireTimeSingle = (id: string) => post<TaskVO>(API.ACCOUNT_EXPIRE_SINGLE(id))

export const getExpireTimeBatch = (req: AccountIdListFilterRequest) =>
  post<TaskVO>(API.ACCOUNT_EXPIRE_BATCH, req)

export const getExpireTimeAll = (req?: AccountIdListFilterRequest) =>
  post<TaskVO>(API.ACCOUNT_EXPIRE_ALL, req ?? {})

export const resetExpirySingle = (id: string) => post<TaskVO>(API.ACCOUNT_RESET_EXPIRE_SINGLE(id))

export const resetExpiryBatch = (req: AccountIdListFilterRequest) =>
  post<TaskVO>(API.ACCOUNT_RESET_EXPIRE_BATCH, req)

export const resetExpiryAll = (req?: AccountIdListFilterRequest) =>
  post<TaskVO>(API.ACCOUNT_RESET_EXPIRE_ALL, req ?? {})

// ============== Account 反查 + 历史 ==============

export const lastCheckTask = (id: string) => get<TaskVO>(API.ACCOUNT_LAST_CHECK_TASK(id))

export const lastExpireTask = (id: string) => get<TaskVO>(API.ACCOUNT_LAST_EXPIRE_TASK(id))

export const lastResetTask = (id: string) => get<TaskVO>(API.ACCOUNT_LAST_RESET_TASK(id))

export const pageAccountHistory = (
  id: string,
  params: { type?: CheckType; current?: number; size?: number; dateFrom?: string; dateTo?: string } = {}
) => get<PageResult<AccountCheckLogVO>>(API.ACCOUNT_HISTORY(id), params)

/**
 * 按账号查询密码延期历史 (走独立路径, 无 type 维度 — 本表只有 resetExpiry 一个 type).
 * <p>
 * 走 {@code GET /accounts/{id}/reset-expiry-history?current=&size=}; 表数据来自
 * {@code reset_expiry_log} (后端 V4 migration), 含 before/after 对比 + executor 二元身份 +
 * never 标记. 详细字段语义见 {@link ResetExpiryLogVO}.
 */
export const pageAccountResetExpiryHistory = (
  id: string,
  params: { current?: number; size?: number; dateFrom?: string; dateTo?: string } = {}
) => get<PageResult<ResetExpiryLogVO>>(API.ACCOUNT_RESET_EXPIRY_HISTORY(id), params)

// ============== Account 检测统计 (成功/失败 + 7 类失败分布) ==============

/**
 * 后端 CheckStatsVO 的前端镜像 (扁平 7 分类 long, 见 {@code constants/enums.ts}
 * {@code FAILURE_CATEGORY_ORDER} 顺序).
 * <p>
 * 当前快照语义 (无时间窗口), 对齐"账号总数" KPI.
 * {@code totalCount} = 纳管账号总数 (含未校验); {@code successCount} + {@code failedCount}
 * = 已校验账号总数.
 * <p>
 * schema 派生 (后端 CheckStatsVO, springdoc 扁平 long 字段生成正常).
 */
export type AccountCheckStatsVO = R<components['schemas']['CheckStatsVO']>

export interface AccountCheckStatsParams {
  /** 限定 host (可选, 缺省 = 全平台) */
  hostId?: string
}

export const getAccountCheckStats = (params: AccountCheckStatsParams = {}) =>
  get<AccountCheckStatsVO>(API.ACCOUNT_CHECK_STATS, { ...params })

// ============== 明文密码查询 (高敏, 仅运维排障 / SSH 接管) ==============

/**
 * 明文密码查询出参 — schema 派生 (后端 PlainPasswordVO / PlainPasswordListVO).
 * <p>
 * 说明: schema 的 {@code status} 字面量与本地 {@link MatchStatus} 同构; 
 * 后端 {@code requestedUsername} / {@code password} 可为 null (密文损坏/未传 username),
 * 派生类型按 string 处理, 页面渲染时自行兜底.
 */

/** 单个账号的明文密码 (id / username / password). */
export type PlainPasswordVO = R<components['schemas']['PlainPasswordVO']>

/** 按 ip 查询匹配状态. */
export type MatchStatus = 'OK' | 'USERNAME_NOT_FOUND' | 'IP_HAS_NO_ACCOUNTS'

/** 按 ip 查询结果包装 (统一数组响应). */
export type PlainPasswordListVO = R<components['schemas']['PlainPasswordListVO']>

export interface PlainPasswordByIpParams {
  /** 主机 IP (必填) */
  ip: string
  /** SSH 用户名 (可选; 缺省 = 该 IP 下全部账号) */
  username?: string
}

/** 按账号 id 查询明文密码 (高敏). */
export const getPlainPasswordById = (id: string) =>
  get<PlainPasswordVO>(API.ACCOUNT_PLAIN_PASSWORD_BY_ID(id))

/**
 * 按 ip (+ 可选 username) 查询明文密码 (高敏).
 * <p>
 * 永远返回 {@link PlainPasswordListVO} (不抛 {@code HOST_ACCOUNT_NOT_FOUND});
 * "无数据"业务语义靠 {@link PlainPasswordListVO#status} 区分:
 * {@code USERNAME_NOT_FOUND} / {@code IP_HAS_NO_ACCOUNTS} / {@code OK}.
 * 密文损坏仍走业务异常 {@code PASSWORD_DECRYPT_FAILED}.
 */
export const getPlainPasswordByIp = (params: PlainPasswordByIpParams) =>
  get<PlainPasswordListVO>(API.ACCOUNT_PLAIN_PASSWORD_BY_IP, { ...params })

// ============== 主机侧改密 (SPEC_CHANGE_PASSWORD) ==============
//
// 权限: 后端全部端点方法级 @RequiresRole({ADMIN, POWER_USER}) —— 改密 = 明文查看的写版,
// 与 plain-password 同口径收紧 (USER 仍保留 resetExpiry 等不改密码的运维权限).
//
// 类型手写 (对齐后端 record), 待 `pnpm gen:api` 后可切 schema 派生.

/** 单个改密目标: 账号 + 该账号要设置的新密码 */
export interface ChangePasswordTarget {
  accountId: string
  newPassword: string
}

/** 凭据状态筛选 (向导快捷 chip 与候选表状态下拉的统一取值) */
export type CredentialStatus = 'ALL' | 'PASSWORD_WRONG' | 'PASSWORD_EXPIRED' | 'UNCHECKED' | 'OK'

export interface ChangePasswordResolveRequest {
  accountIds?: string[]
  labelIds?: string[]
  credentialStatus?: CredentialStatus
}

/** 目标预解析结果: 命中全集 + 无特权账号子集 (注定快速失败) + 派生 timeoutSec */
export interface ChangePasswordResolveResponse {
  totalCount: number
  accountIds: string[]
  noPrivilegedAccountIds: string[]
  /** 后端按规模派生的任务死线 (秒); 并发参数只有后端知道, 前端不自算 */
  timeoutSec?: number | null
  passwordPolicy: string
}

export interface ChangePasswordGenerateResponse {
  passwords: string[]
  passwordPolicy: string
}

/** 改密历史 / 子项行 (后端 ChangePasswordLogVO; 定义在 api/task.ts, 此处 re-export 便于页面引用) */
export type { ChangePasswordLogVO } from './task'

/** 目标预解析 (纯 DB, 无副作用; 可随用户勾选反复调) */
export const resolveChangePasswordTargets = (req: ChangePasswordResolveRequest = {}) =>
  post<ChangePasswordResolveResponse>(API.ACCOUNT_CHANGE_PASSWORD_RESOLVE, req)

/** 生成新密码 (无状态; 产出必过密码策略) */
export const generatePasswords = (count = 1) =>
  post<ChangePasswordGenerateResponse>(API.ACCOUNT_CHANGE_PASSWORD_GENERATE, { count })

/** 单台改密 (异步 task) */
export const changePasswordSingle = (id: string, newPassword: string) =>
  post<TaskVO>(API.ACCOUNT_CHANGE_PASSWORD_SINGLE(id), { newPassword })

/** 批量改密 (异步 task) */
export const changePasswordBatch = (targets: ChangePasswordTarget[]) =>
  post<TaskVO>(API.ACCOUNT_CHANGE_PASSWORD_BATCH, { targets })

/**
 * 改密预览 Excel (含明文新密码) — Step3 的「留档」动作.
 * <p>
 * 走 blob 而不是原生 `<a href>`: 端点需登录 + @RequiresRole, 直链不会带 token (会 401).
 * 与"下载导入模板"同一套机制.
 */
export const exportChangePasswordPreview = (targets: ChangePasswordTarget[]) =>
  post<Blob>(API.ACCOUNT_CHANGE_PASSWORD_EXPORT_PREVIEW, { targets }, { responseType: 'blob' })

/** 账号改密历史 (含主机侧改密与库内存储密码编辑两个来源) */
export const pageAccountChangePasswordHistory = (
  id: string,
  params: { current?: number; size?: number; dateFrom?: string; dateTo?: string } = {}
) => get<PageResult<import('./task').ChangePasswordLogVO>>(API.ACCOUNT_CHANGE_PASSWORD_HISTORY(id), params)

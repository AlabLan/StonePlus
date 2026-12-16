/**
 * 账号存密风险判定 — 临期账号页 / 服务引用账号页共用的唯一口径.
 *
 * <p>契约来源: SPEC_SERVICE_REFERENCED_ACCOUNTS §4.3。六等级按严重度降序排列，
 * 前端算等级并作为排序键（后端只按 `onlyRisk` 粗过滤，不做等级排序）。
 *
 * <p>实测层（SSH 登录校验）优先于快照层（过期时间查询）：AUTH_FAIL / PASSWORD_EXPIRED
 * 分别是等级 1 / 2；快照过期 / 临期是等级 3 / 4；无 `lastCheckResult` 为等级 5；
 * 其余（最近校验成功且无过期）为等级 6。
 */
import dayjs from 'dayjs'
import type { AccountDetailVO } from '@/api/account'

export type RiskLevel = 1 | 2 | 3 | 4 | 5 | 6

export interface RiskAssessment {
  level: RiskLevel
  /** 风险等级列展示文案（等级 4 为动态「N 天后」） */
  label: string
  /** el-tag 语义色 */
  tagType: 'danger' | 'warning' | 'info' | 'success'
  /** 仅等级 4 有值：距离快照过期日的整天数 */
  daysLeft?: number
}

/** 主机实测层: 最近一次 SSH 校验失败且分类 = 密码过期（sshd 拒会话，存密本身有效） */
export function isHostVerifiedExpired(account: AccountDetailVO): boolean {
  return account.lastCheckResult === 'FAILED' && account.lastCheckCategory === 'PASSWORD_EXPIRED'
}

/** 主机实测层: 最近一次 SSH 校验失败且分类 = 认证失败（库存密码与主机不一致） */
export function isCredentialMismatch(account: AccountDetailVO): boolean {
  return account.lastCheckResult === 'FAILED' && account.lastCheckCategory === 'AUTH_FAIL'
}

/**
 * 快照是否不可信: 最近一次过期时间查询失败, 或最近 SSH 校验报密码错误（存密失效）。
 *
 * <p>这两种情况 {@code passwordExpireTime} 都是旧值 —— 密码被外部改动后, 旧密码既登不上,
 * 也查不到新过期时间, 快照会停在改密前的日期。此时快照说「已过期」很可能是假象,
 * 展示层须降级断言（warning「疑似过期·快照陈旧」而非确定的 danger「已过期」）。
 *
 * <p><b>边界:</b> PASSWORD_EXPIRED（主机实测确实过期）不计入 —— 它与快照「已过期」吻合,
 * 是真实过期, 不该降级；只有 AUTH_FAIL（密码被改）才代表快照可能陈旧。
 */
export function isSnapshotUnreliable(account: AccountDetailVO): boolean {
  return account.lastExpireQueryFailed === true || isCredentialMismatch(account)
}

/** 快照层: passwordExpireTime < 当前时刻（UTC ISO 字符串直接比较） */
export function isExpired(account: AccountDetailVO): boolean {
  return !!account.passwordExpireTime && dayjs(account.passwordExpireTime).isBefore(dayjs())
}

/** 剩余天数（向下取整, 仅未过期时展示；无日期兜底 0） */
export function daysLeft(account: AccountDetailVO): number {
  if (!account.passwordExpireTime) return 0
  return Math.max(0, dayjs(account.passwordExpireTime).diff(dayjs(), 'day'))
}

/** 快照层: 未过期且落在 now+7d 之内（用毫秒比较，避免按整天取整漏判第 7 天余量） */
function isExpiringSoon(account: AccountDetailVO): boolean {
  if (!account.passwordExpireTime || isExpired(account)) return false
  return dayjs(account.passwordExpireTime).isBefore(dayjs().add(7, 'day'))
}

/** 等级 1-6 判定（唯一真相）；展示文案同出此处，避免列表与排序口径漂移 */
export function assessRisk(account: AccountDetailVO): RiskAssessment {
  if (isCredentialMismatch(account)) {
    return { level: 1, label: '密码错误', tagType: 'danger' }
  }
  if (isHostVerifiedExpired(account)) {
    return { level: 2, label: '密码已过期', tagType: 'danger' }
  }
  if (isExpired(account)) {
    return { level: 3, label: '已过期(快照)', tagType: 'warning' }
  }
  if (isExpiringSoon(account)) {
    return { level: 4, label: `${daysLeft(account)} 天后`, tagType: 'warning', daysLeft: daysLeft(account) }
  }
  // null / undefined / 空串都算未校验 —— 不伪装成「正常」
  if (!account.lastCheckResult) {
    return { level: 5, label: '未校验', tagType: 'info' }
  }
  return { level: 6, label: '正常', tagType: 'success' }
}

export function riskLevelOf(account: AccountDetailVO): RiskLevel {
  return assessRisk(account).level
}

/** 「只看有风险」= 过滤掉等级 6 */
export function isRisky(account: AccountDetailVO): boolean {
  return riskLevelOf(account) !== 6
}

/** 前端排序: 等级升序（1 最前），同级按活跃服务数降序。返回新数组，不改原数组 */
export function sortByRisk<T extends { account: AccountDetailVO; activeServiceCount: number }>(rows: T[]): T[] {
  return [...rows].sort((a, b) => {
    const byLevel = riskLevelOf(a.account) - riskLevelOf(b.account)
    if (byLevel !== 0) return byLevel
    return (b.activeServiceCount ?? 0) - (a.activeServiceCount ?? 0)
  })
}

/** 前端兜底过滤: 只看有风险（后端 onlyRisk 已过滤时为空操作） */
export function filterRisky<T extends { account: AccountDetailVO }>(rows: T[]): T[] {
  return rows.filter((row) => isRisky(row.account))
}

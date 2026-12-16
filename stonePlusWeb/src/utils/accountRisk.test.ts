import { describe, expect, it } from 'vitest'
import type { AccountDetailVO } from '@/api/account'
import {
  assessRisk,
  daysLeft,
  filterRisky,
  isCredentialMismatch,
  isExpired,
  isHostVerifiedExpired,
  isSnapshotUnreliable,
  riskLevelOf,
  sortByRisk
} from './accountRisk'

/** 相对时间构造, 避免用例被真实日期钉死 */
const pastIso = (hoursAgo: number) => new Date(Date.now() - hoursAgo * 3600_000).toISOString()
const futureIso = (hoursLater: number) => new Date(Date.now() + hoursLater * 3600_000).toISOString()

function account(overrides: Partial<AccountDetailVO> = {}): AccountDetailVO {
  return {
    id: 'a-1',
    username: 'app',
    accountType: 'NORMAL',
    ...overrides
  } as unknown as AccountDetailVO
}

function row(level: number, activeServiceCount: number, overrides: Partial<AccountDetailVO> = {}) {
  const base = level === 1
    ? { lastCheckResult: 'FAILED' as const, lastCheckCategory: 'AUTH_FAIL' as const }
    : level === 2
      ? { lastCheckResult: 'FAILED' as const, lastCheckCategory: 'PASSWORD_EXPIRED' as const }
      : level === 3
        ? { passwordExpireTime: pastIso(24) }
        : level === 4
          ? { passwordExpireTime: futureIso(48), lastCheckResult: 'SUCCESS' as const }
          : level === 5
            ? {}
            : { lastCheckResult: 'SUCCESS' as const, passwordExpireTime: futureIso(90 * 24) }
  return { account: account({ ...base, ...overrides }), activeServiceCount, totalServiceCount: activeServiceCount }
}

describe('assessRisk — 六等级唯一口径 (SPEC_SERVICE_REFERENCED_ACCOUNTS §4.3)', () => {
  it('1 存密失效: AUTH_FAIL → 红「密码错误」', () => {
    const risk = assessRisk(account({ lastCheckResult: 'FAILED', lastCheckCategory: 'AUTH_FAIL' }))
    expect(risk).toMatchObject({ level: 1, label: '密码错误', tagType: 'danger' })
  })

  it('2 主机实测密码过期: PASSWORD_EXPIRED → 红「密码已过期」', () => {
    const risk = assessRisk(account({ lastCheckResult: 'FAILED', lastCheckCategory: 'PASSWORD_EXPIRED' }))
    expect(risk).toMatchObject({ level: 2, label: '密码已过期', tagType: 'danger' })
  })

  it('3 快照过期: passwordExpireTime 已过 → 橙「已过期(快照)」', () => {
    const risk = assessRisk(account({ passwordExpireTime: pastIso(1) }))
    expect(risk).toMatchObject({ level: 3, label: '已过期(快照)', tagType: 'warning' })
  })

  it('4 临期: ≤ now+7d 且未过期 → 黄「N 天后」', () => {
    const risk = assessRisk(account({ passwordExpireTime: futureIso(48), lastCheckResult: 'SUCCESS' }))
    expect(risk).toMatchObject({ level: 4, tagType: 'warning' })
    expect(risk.label).toMatch(/^\d+ 天后$/)
    expect(risk.daysLeft).toBeGreaterThanOrEqual(1)
  })

  it('4 边界按毫秒比较: 7 天 + 23 小时不算临期', () => {
    const risk = assessRisk(account({ passwordExpireTime: futureIso(7 * 24 + 23), lastCheckResult: 'SUCCESS' }))
    expect(risk.level).toBe(6)
  })

  it('5 未校验: lastCheckResult 缺失（含空串兜底）→ 灰「未校验」，不伪装正常', () => {
    expect(assessRisk(account({}))).toMatchObject({ level: 5, label: '未校验', tagType: 'info' })
    expect(assessRisk(account({ lastCheckResult: '' as never }))).toMatchObject({ level: 5, label: '未校验' })
  })

  it('6 正常: 最近校验 SUCCESS 且无过期 → 绿「正常」', () => {
    const risk = assessRisk(account({ lastCheckResult: 'SUCCESS', passwordExpireTime: futureIso(90 * 24) }))
    expect(risk).toMatchObject({ level: 6, label: '正常', tagType: 'success' })
  })

  it('实测层优先于快照层: AUTH_FAIL + 快照过期仍是等级 1', () => {
    const risk = assessRisk(account({
      lastCheckResult: 'FAILED',
      lastCheckCategory: 'AUTH_FAIL',
      passwordExpireTime: pastIso(24)
    }))
    expect(risk.level).toBe(1)
  })

  it('临期优先于未校验: 未校验但有临期快照 → 等级 4', () => {
    const risk = assessRisk(account({ passwordExpireTime: futureIso(24) }))
    expect(risk.level).toBe(4)
  })
})

describe('filterRisky / sortByRisk', () => {
  it('只看有风险 = 过滤掉等级 6', () => {
    const rows = [row(6, 5), row(1, 0), row(5, 3), row(6, 9)]
    expect(filterRisky(rows).map((r) => riskLevelOf(r.account))).toEqual([1, 5])
  })

  it('排序按等级升序；同级按 activeServiceCount 降序；不修改原数组', () => {
    const rows = [row(6, 99), row(3, 1), row(1, 2), row(1, 7), row(3, 8)]
    const sorted = sortByRisk(rows)
    expect(sorted.map((r) => [riskLevelOf(r.account), r.activeServiceCount])).toEqual([
      [1, 7], [1, 2], [3, 8], [3, 1], [6, 99]
    ])
    expect(rows[0].activeServiceCount).toBe(99) // 原数组顺序未变
  })
})

describe('共享谓词（临期页同口径回归锁）', () => {
  it('isHostVerifiedExpired / isCredentialMismatch 只看 FAILED + 分类', () => {
    expect(isHostVerifiedExpired(account({ lastCheckResult: 'FAILED', lastCheckCategory: 'PASSWORD_EXPIRED' }))).toBe(true)
    expect(isCredentialMismatch(account({ lastCheckResult: 'FAILED', lastCheckCategory: 'AUTH_FAIL' }))).toBe(true)
    expect(isHostVerifiedExpired(account({ lastCheckResult: 'SUCCESS' }))).toBe(false)
    expect(isCredentialMismatch(account({ lastCheckResult: 'FAILED', lastCheckCategory: 'PASSWORD_EXPIRED' }))).toBe(false)
  })

  it('isExpired / daysLeft 对 undefined 兜底', () => {
    expect(isExpired(account({}))).toBe(false)
    expect(isExpired(account({ passwordExpireTime: pastIso(1) }))).toBe(true)
    expect(daysLeft(account({}))).toBe(0)
    expect(daysLeft(account({ passwordExpireTime: futureIso(48) }))).toBe(2)
  })

  it('isSnapshotUnreliable: AUTH_FAIL / 查询失败为真, 健康为假', () => {
    expect(isSnapshotUnreliable(account({ lastCheckResult: 'FAILED', lastCheckCategory: 'AUTH_FAIL' }))).toBe(true)
    expect(isSnapshotUnreliable(account({ lastExpireQueryFailed: true }))).toBe(true)
    expect(isSnapshotUnreliable(account({ lastExpireQueryFailed: false }))).toBe(false)
    expect(isSnapshotUnreliable(account({}))).toBe(false)
  })

  it('isSnapshotUnreliable 边界: PASSWORD_EXPIRED 是真实过期, 不算快照陈旧', () => {
    expect(isSnapshotUnreliable(account({ lastCheckResult: 'FAILED', lastCheckCategory: 'PASSWORD_EXPIRED' }))).toBe(false)
  })
})

import { describe, expect, it } from 'vitest'
import {
  formatDuration,
  formatUtc,
  formatUtcDate,
  fromNow,
  toUtcIso,
  toUtcIsoFromDate
} from './datetime'

describe('formatUtc', () => {
  it('renders an ISO timestamp in the target timezone', () => {
    expect(formatUtc('2026-07-19T03:14:25Z', 'Asia/Shanghai')).toBe('2026-07-19 11:14:25')
  })

  it('returns "-" for null / undefined', () => {
    expect(formatUtc(null, 'UTC')).toBe('-')
    expect(formatUtc(undefined, 'UTC')).toBe('-')
  })

  it('returns "-" for invalid ISO strings (no "Invalid Date")', () => {
    expect(formatUtc('not-a-date', 'UTC')).toBe('-')
  })

  it('respects custom format', () => {
    expect(formatUtc('2026-07-19T03:14:25Z', 'UTC', 'YYYY-MM-DD')).toBe('2026-07-19')
  })
})

describe('formatUtcDate', () => {
  it('renders date-only format', () => {
    expect(formatUtcDate('2026-07-19T03:14:25Z', 'UTC')).toBe('2026-07-19')
  })
})

describe('toUtcIso', () => {
  it('treats input as wall-clock time in the given tz and emits UTC ISO', () => {
    // 用户在 Shanghai "看到"的 03:14:25 → UTC ISO 应是 19:14:25 前一日
    expect(toUtcIso('2026-07-19 03:14:25', 'Asia/Shanghai')).toBe('2026-07-18T19:14:25.000Z')
  })

  it('works for negative offset timezones (e.g. America/New_York UTC-4)', () => {
    expect(toUtcIso('2026-07-19 03:14:25', 'America/New_York')).toBe('2026-07-19T07:14:25.000Z')
  })

  it('returns undefined for null / undefined', () => {
    expect(toUtcIso(null, 'UTC')).toBeUndefined()
    expect(toUtcIso(undefined, 'UTC')).toBeUndefined()
  })
})

describe('toUtcIsoFromDate', () => {
  it('produces the same UTC ISO as the input Date — no spurious tz shift', () => {
    // 用户在 shanghai el-date-picker 选了 "03:14" — Date 就是 19:14 UTC 前一日.
    // 提交给后端的应该是 Date 本身的 UTC ISO, 不应再被 tz 错乱偏移.
    const date = new Date('2026-07-18T19:14:25.000Z')
    expect(toUtcIsoFromDate(date, 'Asia/Shanghai')).toBe('2026-07-18T19:14:25.000Z')
  })

  it('does not shift the moment regardless of the displayed timezone', () => {
    const date = new Date('2026-07-19T03:14:25.000Z')
    expect(toUtcIsoFromDate(date, 'Asia/Shanghai')).toBe('2026-07-19T03:14:25.000Z')
    expect(toUtcIsoFromDate(date, 'UTC')).toBe('2026-07-19T03:14:25.000Z')
    expect(toUtcIsoFromDate(date, 'America/New_York')).toBe('2026-07-19T03:14:25.000Z')
  })

  it('returns undefined for null / undefined', () => {
    expect(toUtcIsoFromDate(null, 'UTC')).toBeUndefined()
    expect(toUtcIsoFromDate(undefined, 'UTC')).toBeUndefined()
  })
})

describe('fromNow', () => {
  it('returns "-" for null / undefined', () => {
    expect(fromNow(null)).toBe('-')
    expect(fromNow(undefined)).toBe('-')
  })

  it('renders a Chinese relative label for valid ISO', () => {
    // dayjs 期望一个 past 时间的相对描述 (zh-cn locale)
    const past = new Date(Date.now() - 5 * 60_000).toISOString()
    expect(fromNow(past)).toMatch(/分钟前/)
  })
})

describe('formatDuration', () => {
  /** 构造 "N 毫秒之前" 的 UTC ISO (负数 = 未来) */
  const ago = (ms: number) => new Date(Date.now() - ms).toISOString()

  it('returns "-" for null / undefined / invalid', () => {
    expect(formatDuration(null)).toBe('-')
    expect(formatDuration(undefined)).toBe('-')
    expect(formatDuration('not-a-date')).toBe('-')
  })

  it('起始时刻在未来 (主机时钟漂移) → "刚刚", 不显示负数时长', () => {
    expect(formatDuration(ago(-60_000))).toBe('刚刚')
  })

  it('不足 1 分钟 → "小于 1 分钟" (59 秒也算)', () => {
    expect(formatDuration(ago(30_000))).toBe('小于 1 分钟')
    expect(formatDuration(ago(59_000))).toBe('小于 1 分钟')
  })

  it('不足 1 小时 → 分钟粒度', () => {
    expect(formatDuration(ago(60_000))).toBe('1 分钟')
    expect(formatDuration(ago(12 * 60_000))).toBe('12 分钟')
    expect(formatDuration(ago(59 * 60_000 + 59_000))).toBe('59 分钟')
  })

  it('不足 1 天 → 小时 + 分钟, 分钟为 0 时省略', () => {
    expect(formatDuration(ago(3 * 3600_000))).toBe('3 小时')
    expect(formatDuration(ago((3 * 60 + 20) * 60_000))).toBe('3 小时 20 分钟')
  })

  it('超过 1 天 → 天 + 小时, 小时为 0 时省略', () => {
    expect(formatDuration(ago(3 * 24 * 3600_000))).toBe('3 天')
    expect(formatDuration(ago((3 * 24 + 4) * 3600_000))).toBe('3 天 4 小时')
  })
})

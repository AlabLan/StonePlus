import { describe, it, expect } from 'vitest'
import { parseQuartzCron, nextFireTimes, formatFireTime } from './quartzCron'

describe('quartzCron / parseQuartzCron', () => {
  it('parses 6-field all-asterisk (every second)', () => {
    const r = parseQuartzCron('* * * * * ?')
    expect(r.ok).toBe(true)
  })

  it('parses 7-field with year', () => {
    const r = parseQuartzCron('0 0 0 * * ? *')
    expect(r.ok).toBe(true)
    if (r.ok) expect(r.value.hasYear).toBe(true)
  })

  it('rejects empty expression', () => {
    expect(parseQuartzCron('').ok).toBe(false)
  })

  it('rejects wrong field count', () => {
    expect(parseQuartzCron('0 0 0 * *').ok).toBe(false) // 5 fields
    expect(parseQuartzCron('0 0 0 * * ? * *').ok).toBe(false) // 8 fields
  })

  it('rejects out-of-range second', () => {
    const r = parseQuartzCron('60 0 0 * * ?')
    expect(r.ok).toBe(false)
  })

  it('rejects out-of-range month', () => {
    const r = parseQuartzCron('0 0 0 1 13 ?')
    expect(r.ok).toBe(false)
  })

  it('parses lists / ranges / step / *', () => {
    expect(parseQuartzCron('0,30 0-30/5 9-17 1,15 * ?').ok).toBe(true)
    expect(parseQuartzCron('*/15 0 0 1 1 ?').ok).toBe(true)
  })

  it('treats `0/01` (step=1 with slash) as full range, not single value', () => {
    // 回归: step=1 且有斜杠 → 等价 0,1,2,...,max (Quartz 语义), 不是只有 {0}
    const r = parseQuartzCron('0 0/01 0 * * ?')
    expect(r.ok).toBe(true)
    if (!r.ok) return
    const minField = r.value.fields[1]
    const matched: number[] = []
    for (let i = 0; i <= 59; i++) if (minField[i]) matched.push(i)
    expect(matched).toEqual(Array.from({ length: 60 }, (_, i) => i))
  })

  it('treats single value without slash as that value only', () => {
    const r = parseQuartzCron('0 5 0 * * ?')
    expect(r.ok).toBe(true)
    if (!r.ok) return
    const minField = r.value.fields[1]
    expect(minField[5]).toBe(true)
    expect(minField[6]).toBe(false)
  })

  it('treats `?` as `*`', () => {
    expect(parseQuartzCron('0 0 0 ? * MON').ok).toBe(true)
  })
})

describe('quartzCron / nextFireTimes (Asia/Shanghai 解释)', () => {
  // 默认业务时区: Asia/Shanghai. cron 字段按此时区解释, 内部转 UTC.

  it('`0 0 2 * * ?` 每天北京 2:00 → UTC 18:00(前一天)', () => {
    // 起始: 北京 2026-08-19 00:00 = UTC 2026-08-18 16:00
    const start = new Date('2026-08-18T16:00:00Z')
    const r = nextFireTimes('0 0 2 * * ?', 3, { start, timezone: 'Asia/Shanghai' })
    expect(r.ok).toBe(true)
    if (!r.ok) return
    // 期望: 北京 8-19/20/21 02:00 = UTC 8-18/19/20 18:00
    expect(r.times[0].toISOString()).toBe('2026-08-18T18:00:00.000Z')
    expect(r.times[1].toISOString()).toBe('2026-08-19T18:00:00.000Z')
    expect(r.times[2].toISOString()).toBe('2026-08-20T18:00:00.000Z')
  })

  it('跳过过去时间 — 从下一个匹配开始', () => {
    // 起始: 北京 2026-08-19 03:00 = UTC 2026-08-18 19:00 (已过当日 2:00)
    const start = new Date('2026-08-18T19:00:00Z')
    const r = nextFireTimes('0 0 2 * * ?', 1, { start, timezone: 'Asia/Shanghai' })
    expect(r.ok).toBe(true)
    if (!r.ok) return
    // 下次匹配: 北京 8-20 02:00 = UTC 8-19 18:00
    expect(r.times[0].toISOString()).toBe('2026-08-19T18:00:00.000Z')
  })

  it('`0 0 */6 * * ?` 每天北京 0/6/12/18 点', () => {
    // 起始: 北京 2026-08-19 00:30 = UTC 8-18 16:30
    const start = new Date('2026-08-18T16:30:00Z')
    const r = nextFireTimes('0 0 */6 * * ?', 4, { start, timezone: 'Asia/Shanghai' })
    expect(r.ok).toBe(true)
    if (!r.ok) return
    // 北京 8-19 06/12/18/24(=20 00) → UTC 8-18 22 / 19 04 / 19 10 / 19 16
    expect(r.times.map((t) => t.toISOString())).toEqual([
      '2026-08-18T22:00:00.000Z',
      '2026-08-19T04:00:00.000Z',
      '2026-08-19T10:00:00.000Z',
      '2026-08-19T16:00:00.000Z'
    ])
  })

  it('`0 30 9 ? * MON` 每周一北京 9:30', () => {
    // 起始: 北京 2026-08-19(周三) 00:00 = UTC 8-18 16:00
    const start = new Date('2026-08-18T16:00:00Z')
    const r = nextFireTimes('0 30 9 ? * MON', 3, { start, timezone: 'Asia/Shanghai' })
    expect(r.ok).toBe(true)
    if (!r.ok) return
    // 下个周一: 北京 8-24 09:30 = UTC 8-24 01:30
    expect(r.times[0].toISOString()).toBe('2026-08-24T01:30:00.000Z')
    expect(r.times[1].toISOString()).toBe('2026-08-31T01:30:00.000Z')
    expect(r.times[2].toISOString()).toBe('2026-09-07T01:30:00.000Z')
  })

  it('`0 0 0 1 * ?` 每月 1 号北京 0 点', () => {
    // 起始: 北京 2026-08-19 = UTC 8-18 16:00
    const start = new Date('2026-08-18T16:00:00Z')
    const r = nextFireTimes('0 0 0 1 * ?', 2, { start, timezone: 'Asia/Shanghai' })
    expect(r.ok).toBe(true)
    if (!r.ok) return
    // 北京 9-1 / 10-1 00:00 = UTC 8-31 16:00 / 9-30 16:00
    expect(r.times[0].toISOString()).toBe('2026-08-31T16:00:00.000Z')
    expect(r.times[1].toISOString()).toBe('2026-09-30T16:00:00.000Z')
  })

  it('`*/15 * * * * ?` 每 15 秒 (秒级 cron 按 timezone 秒解释)', () => {
    // 起始: 北京 2026-08-19 00:00:00 = UTC 8-18 16:00:00
    const start = new Date('2026-08-18T16:00:00Z')
    const r = nextFireTimes('*/15 * * * * ?', 4, { start, timezone: 'Asia/Shanghai' })
    expect(r.ok).toBe(true)
    if (!r.ok) return
    // 北京秒 0/15/30/45: 00:00:15 / 00:00:30 / 00:00:45 / 00:01:00
    // UTC: 8-18 16:00:15 / 16:00:30 / 16:00:45 / 16:01:00
    expect(r.times[0].toISOString()).toBe('2026-08-18T16:00:15.000Z')
    expect(r.times[1].toISOString()).toBe('2026-08-18T16:00:30.000Z')
    expect(r.times[2].toISOString()).toBe('2026-08-18T16:00:45.000Z')
    expect(r.times[3].toISOString()).toBe('2026-08-18T16:01:00.000Z')
  })

  it('`0 0/01 * * * ?` 每分钟执行 (步长=1 回归)', () => {
    // 起始: 北京 2026-08-19 00:00:00 = UTC 8-18 16:00:00 (恰在整点, 下一次=00:01)
    const start = new Date('2026-08-18T16:00:00Z')
    const r = nextFireTimes('0 0/01 * * * ?', 3, { start, timezone: 'Asia/Shanghai' })
    expect(r.ok).toBe(true)
    if (!r.ok) return
    // 北京 00:01 / 00:02 / 00:03 → UTC 16:01 / 16:02 / 16:03
    expect(r.times[0].toISOString()).toBe('2026-08-18T16:01:00.000Z')
    expect(r.times[1].toISOString()).toBe('2026-08-18T16:02:00.000Z')
    expect(r.times[2].toISOString()).toBe('2026-08-18T16:03:00.000Z')
  })

  it('不同时区: 同一 cron 表达式在 UTC 下时间不同', () => {
    // 起始: UTC 8-19 00:00 = 北京 8-19 08:00 (北京 02:00 已过)
    // 北京 02:00: 下次匹配 = 8-20 02:00 北京 = UTC 8-19 18:00
    // UTC  02:00: 下次匹配 = 8-19 02:00 UTC = 北京 8-19 10:00
    const start = new Date('2026-08-19T00:00:00Z')
    const rCst = nextFireTimes('0 0 2 * * ?', 1, { start, timezone: 'Asia/Shanghai' })
    const rUtc = nextFireTimes('0 0 2 * * ?', 1, { start, timezone: 'UTC' })
    expect(rCst.ok && rUtc.ok).toBe(true)
    if (!rCst.ok || !rUtc.ok) return
    expect(rCst.times[0].toISOString()).toBe('2026-08-19T18:00:00.000Z')
    expect(rUtc.times[0].toISOString()).toBe('2026-08-19T02:00:00.000Z')
  })

  it('默认 timezone=UTC (向后兼容)', () => {
    const start = new Date('2026-08-19T00:00:00Z')
    const r = nextFireTimes('0 0 2 * * ?', 1, { start })
    expect(r.ok).toBe(true)
    if (!r.ok) return
    expect(r.times[0].toISOString()).toBe('2026-08-19T02:00:00.000Z')
  })

  it('count=0 返回空数组', () => {
    const r = nextFireTimes('0 0 2 * * ?', 0, { timezone: 'Asia/Shanghai' })
    expect(r.ok).toBe(true)
    if (r.ok) expect(r.times).toHaveLength(0)
  })

  it('非法表达式返回错误', () => {
    const r = nextFireTimes('0 0 0 32 * ?', 3, { timezone: 'Asia/Shanghai' })
    expect(r.ok).toBe(false)
  })
})

describe('quartzCron / formatFireTime', () => {
  it('UTC date 按给定时区格式化', () => {
    // 触发点: 北京 8-19 02:00 = UTC 8-18 18:00
    const d = new Date('2026-08-18T18:00:00Z')
    expect(formatFireTime(d, 'Asia/Shanghai')).toBe('2026-08-19 02:00:00')
    expect(formatFireTime(d, 'UTC')).toBe('2026-08-18 18:00:00')
  })
})

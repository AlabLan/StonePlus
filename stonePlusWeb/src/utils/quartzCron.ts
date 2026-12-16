/**
 * Quartz cron 表达式解析 + 下次触发时间计算.
 *
 * <p>支持 6 字段 (秒 分 时 日 月 周) 和 7 字段 (秒 分 时 日 月 周 年) 两种 Quartz 格式;
 * 字段值语法: {@code *} / {@code 数字} / {@code a,b,c} / {@code a-b} / {@code a-b/n} / 步长 `step`.
 *
 * <p><b>不支持</b> Quartz 扩展 {@code L} / {@code W} / {@code LW} / {@code ?L} / {@code 1#2} 等.
 * {@code ?} (日/周互斥标记) 按 {@code *} 处理 (与大部分常见 cron 用法一致).
 *
 * <p>日 + 周 字段匹配: 任一字段匹配即触发 (Quartz 6 字段语义).
 *
 * <p>本工具刻意纯函数 + 零依赖 (仅 dayjs 用于输出格式化, 解析不依赖),
 * 避免引入 {@code cron-parser} / {@code cronstrue} 等第三方库.
 */
import { dayjs } from './datetime'

// ============== 解析 ==============

/**
 * 解析单段 cron 字段.
 *
 * @param value     字段值字符串 (e.g. "*" / "1,3" / "0-30/5")
 * @param min       最小值
 * @param max       最大值
 * @param aliases   可选英文别名 (e.g. 周 SUN=1..SAT=7), 段内每个 part 会先查表
 * @returns 匹配值集合, 按 max+1 长度 boolean 数组索引 (true=匹配); 解析失败返回 null
 */
function parseField(
  value: string,
  min: number,
  max: number,
  aliases?: Record<string, number>
): boolean[] | null {
  if (!value) return null
  // `?` 按 `*` 处理 (与 Quartz 6 字段日常用法一致)
  const normalized = value === '?' ? '*' : value
  const result = new Array<boolean>(max + 1).fill(false)

  for (const partRaw of normalized.split(',')) {
    const part = partRaw.trim()
    if (!part) return null

    // 步长: a-b/n 或 */n — 先切步长后做别名替换, 因为别名只替换范围部分
    let stepRange: string
    let step: number
    let hasSlash: boolean
    const slashIdx = part.indexOf('/')
    if (slashIdx >= 0) {
      hasSlash = true
      stepRange = part.slice(0, slashIdx)
      step = Number(part.slice(slashIdx + 1))
      if (!Number.isInteger(step) || step <= 0) return null
    } else {
      hasSlash = false
      stepRange = part
      step = 1
    }

    // 别名替换 (MON → 2): 仅替换完整 token, 不影响范围表达
    if (aliases) {
      const upper = stepRange.toUpperCase()
      if (upper in aliases) {
        stepRange = String(aliases[upper])
      } else if (upper.includes('-')) {
        // 范围: "MON-FRI"
        const [a, b] = upper.split('-')
        const aNum = aliases[a]
        const bNum = aliases[b]
        if (aNum !== undefined && bNum !== undefined) {
          stepRange = `${aNum}-${bNum}`
        }
      }
    }

    let rangeStart: number
    let rangeEnd: number
    if (stepRange === '*') {
      rangeStart = min
      rangeEnd = max
    } else {
      const dashIdx = stepRange.indexOf('-')
      if (dashIdx >= 0) {
        rangeStart = Number(stepRange.slice(0, dashIdx))
        rangeEnd = Number(stepRange.slice(dashIdx + 1))
      } else {
        const single = Number(stepRange)
        if (!Number.isInteger(single)) return null
        rangeStart = single
        // 有斜杠 = 步长递增 (a/n 等价 a,a+n,... 截止到 max), 即使 step=1
        // (e.g. "0/01" 等价 0..59 每分钟, 不是只有 0); 无斜杠 = 单值
        rangeEnd = hasSlash ? max : single
      }
    }
    if (!Number.isInteger(rangeStart) || !Number.isInteger(rangeEnd)) return null
    if (rangeStart < min || rangeEnd > max || rangeStart > rangeEnd) return null

    for (let i = rangeStart; i <= rangeEnd; i += step) {
      result[i] = true
    }
  }

  return result
}

/** 周 (1=Sun..7=Sat) 英文别名 */
const DAY_OF_WEEK_ALIASES: Record<string, number> = {
  SUN: 1, MON: 2, TUE: 3, WED: 4, THU: 5, FRI: 6, SAT: 7
}

/** 月 (1=Jan..12=Dec) 英文别名 */
const MONTH_ALIASES: Record<string, number> = {
  JAN: 1, FEB: 2, MAR: 3, APR: 4, MAY: 5, JUN: 6,
  JUL: 7, AUG: 8, SEP: 9, OCT: 10, NOV: 11, DEC: 12
}

export interface ParsedCron {
  /** [秒, 分, 时, 日, 月, 周, 年?], 年只在 7 字段时存在 */
  fields: boolean[][]
  /** 是否包含年字段 (7 字段) */
  hasYear: boolean
}

export type ParseResult = { ok: true; value: ParsedCron } | { ok: false; error: string }

/**
 * 解析 Quartz cron 表达式 (6 或 7 字段).
 *
 * <p>字段范围: 秒/分 0-59, 时 0-23, 日 1-31, 月 1-12, 周 1-7 (1=Sun, 7=Sat), 年 1970-2099.
 */
export function parseQuartzCron(expression: string): ParseResult {
  if (!expression || !expression.trim()) {
    return { ok: false, error: 'cron 表达式不能为空' }
  }
  const tokens = expression.trim().split(/\s+/)
  if (tokens.length !== 6 && tokens.length !== 7) {
    return { ok: false, error: `cron 必须是 6 或 7 段空格分隔, 当前 ${tokens.length} 段` }
  }

  const ranges: Array<[number, number]> = [
    [0, 59], // 秒
    [0, 59], // 分
    [0, 23], // 时
    [1, 31], // 日
    [1, 12], // 月
    [1, 7], // 周 (1=Sun)
    [1970, 2099] // 年
  ]

  const fields: boolean[][] = []
  for (let i = 0; i < tokens.length; i++) {
    // 第 6 段 (周) 传 DAY_OF_WEEK_ALIASES, 第 5 段 (月) 传 MONTH_ALIASES
    let aliases: Record<string, number> | undefined
    if (i === 4) aliases = MONTH_ALIASES
    else if (i === 5) aliases = DAY_OF_WEEK_ALIASES
    const parsed = parseField(tokens[i], ranges[i][0], ranges[i][1], aliases)
    if (!parsed) {
      return { ok: false, error: `第 ${i + 1} 段非法: "${tokens[i]}" (合法范围 ${ranges[i][0]}-${ranges[i][1]})` }
    }
    fields.push(parsed)
  }

  return { ok: true, value: { fields, hasYear: tokens.length === 7 } }
}

// ============== 匹配 ==============

/**
 * 判断 [min..max] 范围内是否全 true (字段全选).
 * <p>不能直接 arr.every(v => v) — result[0] 对范围 1-N 字段永远 false.
 */
function isAllTrueInRange(arr: boolean[], min: number, max: number): boolean {
  for (let i = min; i <= max; i++) {
    if (!arr[i]) return false
  }
  return true
}

/**
 * 判断 dayjs 时刻 (按 timezone 解释) 是否匹配 cron.
 * <p>cron 字段按 timezone 解释 (与后端 Quartz inTimeZone 一致);
 * dayjs 持 timezone 时 .second() / .hour() 等返回的是 timezone 下的本地时间字段.
 */
function matches(d: dayjs.Dayjs, parsed: ParsedCron): boolean {
  const [sec, min, hour, day, month, dow] = parsed.fields
  if (!sec[d.second()]) return false
  if (!min[d.minute()]) return false
  if (!hour[d.hour()]) return false
  if (!month[d.month() + 1]) return false

  // 日 + 周: Quartz 6 字段语义 — 一边为"全选" (合法范围内全 true) 时该字段被忽略,
  // 另一边必须匹配; 都不全选 → OR (任一匹配即触发); 都全选 → 等同"每天".
  const dayAllWild = isAllTrueInRange(day, 1, 31)
  const dowAllWild = isAllTrueInRange(dow, 1, 7)
  const dayOk = day[d.date()]
  // dayjs.day(): 0=Sun..6=Sat → 转 Quartz 1=Sun..7=Sat
  const dowQuartz = d.day() === 0 ? 1 : d.day() + 1
  const dowOk = dow[dowQuartz]

  if (dayAllWild && dowAllWild) {
    // 每天都触发
  } else if (dayAllWild && !dowAllWild) {
    if (!dowOk) return false
  } else if (!dayAllWild && dowAllWild) {
    if (!dayOk) return false
  } else {
    if (!dayOk && !dowOk) return false
  }

  if (parsed.hasYear && !parsed.fields[6][d.year()]) return false
  return true
}

// ============== 推进时间 ==============

/**
 * 给定起始时间 (UTC Date) + timezone, 返回下一次匹配的时间 (UTC Date).
 *
 * <p>实现: 1 秒步长扫描, 智能跳过 (按 timezone 解释):
 * <ul>
 *   <li>秒不匹配 → +1s (秒级 cron 必须 1 秒粒度)</li>
 *   <li>分不匹配 → 跳到下一分钟 0 秒</li>
 *   <li>时不匹配 → 跳到下一小时 0 分 0 秒</li>
 *   <li>日/月/年不匹配 → 跳到下一日 0 时 0 分 0 秒</li>
 * </ul>
 * 1 年范围 (366 * 86400) 上限保护, 防止表达式无解时死循环.
 */
function nextAfter(
  start: Date,
  parsed: ParsedCron,
  timezone: string,
  maxIterations = 366 * 86400
): Date {
  // 从 start 之后一秒开始 (避免刚好 start 命中)
  let candidate = dayjs(start).tz(timezone).add(1, 'second').startOf('second')
  let iter = 0

  while (iter < maxIterations) {
    iter++

    if (matches(candidate, parsed)) return candidate.toDate()

    const [secOk, minOk, hourOk, dayOk, monthOk, , yearOk] = parsed.fields

    // 智能跳过: 从小字段到大字段, 第一个不匹配的字段让其"归零并进位"
    if (!secOk[candidate.second()]) {
      candidate = candidate.add(1, 'second')
    } else if (!minOk[candidate.minute()]) {
      candidate = candidate.add(1, 'minute').startOf('minute')
    } else if (!hourOk[candidate.hour()]) {
      candidate = candidate.add(1, 'hour').startOf('hour')
    } else if (
      !dayOk[candidate.date()] ||
      !monthOk[candidate.month() + 1] ||
      (parsed.hasYear && !yearOk[candidate.year()])
    ) {
      // 日/月/年不匹配: 跳到下一天 0 时 0 分 0 秒
      candidate = candidate.add(1, 'day').startOf('day')
    } else {
      // 所有日期/时间字段都匹配, 但日+周 OR 失败 → +1 天
      candidate = candidate.add(1, 'day').startOf('day')
    }
  }
  throw new Error('达到最大迭代次数, 表达式可能无可匹配时间')
}

// ============== 公开 API ==============

export interface NextFireOptions {
  /** 起始时间 (UTC Date), 默认 new Date() */
  start?: Date
  /**
   * cron 解释时区 (IANA), 默认 'UTC'.
   * <p>cron 字段按此时区解释, 与后端 Quartz {@code CronScheduleBuilder.inTimeZone(timezone)} 一致.
   * 返回的 Date 始终是 UTC 时刻 (前端展示时按此 timezone 格式化).
   */
  timezone?: string
  /** 单次计算最大迭代次数, 默认 366*24*60*60 (1 年逐秒扫描) */
  maxIterations?: number
}

export type NextFireResult = { ok: true; times: Date[] } | { ok: false; error: string }

/**
 * 计算给定 cron 表达式在未来 count 次的触发时间.
 *
 * @param expression  Quartz cron 表达式 (6 或 7 段)
 * @param count       返回次数
 * @param options     起始时间 / 时区 / 最大迭代数
 * @returns 成功返回 Date 数组 (UTC); 失败返回错误信息
 */
export function nextFireTimes(
  expression: string,
  count: number,
  options?: NextFireOptions
): NextFireResult {
  if (count <= 0) return { ok: true, times: [] }
  const parsed = parseQuartzCron(expression)
  if (!parsed.ok) return { ok: false, error: parsed.error }

  const start = options?.start ?? new Date()
  const timezone = options?.timezone ?? 'UTC'
  const maxIter = options?.maxIterations ?? 366 * 24 * 60 * 60
  const times: Date[] = []
  let cursor = start
  for (let i = 0; i < count; i++) {
    try {
      const next = nextAfter(cursor, parsed.value, timezone, maxIter)
      times.push(next)
      cursor = next
    } catch (e) {
      return {
        ok: false,
        error: e instanceof Error ? e.message : '计算下次触发时间失败'
      }
    }
  }
  return { ok: true, times }
}

/**
 * 辅助: 把 UTC Date 用 dayjs + 给定时区格式化 (HH:mm:ss YYYY-MM-DD).
 */
export function formatFireTime(d: Date, timezone: string): string {
  return dayjs(d).tz(timezone).format('YYYY-MM-DD HH:mm:ss')
}

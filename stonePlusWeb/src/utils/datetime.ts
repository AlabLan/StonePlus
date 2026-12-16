import dayjs from 'dayjs'
import utc from 'dayjs/plugin/utc'
import timezone from 'dayjs/plugin/timezone'
import relativeTime from 'dayjs/plugin/relativeTime'
import 'dayjs/locale/zh-cn'

dayjs.extend(utc)
dayjs.extend(timezone)
dayjs.extend(relativeTime)
dayjs.locale('zh-cn')

export { dayjs }

/**
 * 后端 UTC ISO 字符串 → 用户指定时区的可读格式.
 * <p>后端 Jackson 配置统一输出 {@code "2026-07-15T03:14:25.123Z"}, dayjs.utc() 直接识别.
 *
 * @param iso 后端时间字段 (string / null / undefined / 非法字符串)
 * @param tz IANA 时区 (如 "Asia/Shanghai")
 * @param fmt dayjs 格式串
 */
export function formatUtc(iso: string | null | undefined, tz: string, fmt = 'YYYY-MM-DD HH:mm:ss'): string {
  if (!iso) return '-'
  const d = dayjs.utc(iso)
  if (!d.isValid()) return '-'
  return d.tz(tz).format(fmt)
}

/** 仅日期 (YYYY-MM-DD) */
export function formatUtcDate(iso: string | null | undefined, tz: string): string {
  return formatUtc(iso, tz, 'YYYY-MM-DD')
}

/** 用户本地时间 → 后端 UTC ISO (提交表单用) */
export function toUtcIso(localStr: string | null | undefined, tz: string): string | undefined {
  if (!localStr) return undefined
  return dayjs.tz(localStr, tz).utc().toISOString()
}

/**
 * el-date-picker 选中的 {@code Date} → 后端 UTC ISO.
 * <p>{@code Date} 是 absolute UTC moment, 无须再按 tz 重解释.
 * <p>直接 {@code date.toISOString()} 等价, 但包一层避免调用方写错成
 * {@code date.toISOString().slice(0, 19)} (丢失 Z 后被 dayjs 当成 wall-clock 字符串,
 * 在某些 el-date-picker 用法下会引入 8h 偏移).
 *
 * @param date 用户在 {@code tz} 时区看到的 wall-clock 时刻对应的 Date
 * @param tz 用户当前显示时区 (本仓库默认 {@code Asia/Shanghai})
 */
export function toUtcIsoFromDate(date: Date | null | undefined, tz: string): string | undefined {
  if (!date) return undefined
  // 把 Date 转成 tz 时区的 wall-clock 字符串, 再让 toUtcIso 走「wall-clock → UTC」路径.
  const wallClock = dayjs(date).tz(tz).format('YYYY-MM-DDTHH:mm:ss')
  return toUtcIso(wallClock, tz)
}

/** 相对时间 (如 "3 分钟前") */
export function fromNow(iso: string | null | undefined): string {
  if (!iso) return '-'
  return dayjs.utc(iso).fromNow()
}

/**
 * 起始时刻到现在的**时长**, 渲染为「3 天 4 小时」这类可读文本 (列表页"已运行"列用).
 * <p>
 * 与 {@link fromNow} 的分工: fromNow 答"多久**之前**"(时刻), 本函数答"持续了**多久**"(时长).
 * 两者在列表页相邻展示, 刻意用不同度量 — 同为"X 前"句式会让人分不清哪列在说什么.
 * <p>
 * 精度取舍 (列表页无需秒级, 但需要"刚重启过"可辨): 不足 1 分钟 → "小于 1 分钟";
 * 不足 1 小时精确到分钟; 不足 1 天精确到小时; 超过 1 天精确到天.
 * 尾项为 0 时省略 (如 "3 小时" 而非 "3 小时 0 分钟").
 * <p>
 * 起始时刻在未来 (主机时钟漂移) 时返回 "刚刚" — 不显示负数时长.
 *
 * @param iso 起始时刻 (后端 UTC ISO 字符串)
 */
export function formatDuration(iso: string | null | undefined): string {
  if (!iso) return '-'
  const start = dayjs.utc(iso)
  if (!start.isValid()) return '-'
  const totalMinutes = Math.floor(dayjs.utc().diff(start, 'minute'))
  if (totalMinutes < 0) return '刚刚'
  if (totalMinutes < 1) return '小于 1 分钟'
  if (totalMinutes < 60) return `${totalMinutes} 分钟`
  const totalHours = Math.floor(totalMinutes / 60)
  const minutes = totalMinutes % 60
  if (totalHours < 24) {
    return minutes > 0 ? `${totalHours} 小时 ${minutes} 分钟` : `${totalHours} 小时`
  }
  const days = Math.floor(totalHours / 24)
  const hours = totalHours % 24
  return hours > 0 ? `${days} 天 ${hours} 小时` : `${days} 天`
}

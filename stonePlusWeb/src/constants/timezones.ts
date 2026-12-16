/**
 * 常用时区列表 (运维场景覆盖 Asia / Europe / America).
 * <p>不在列表中的时区可在 dayjs 直接传 IANA 名 (如 "Australia/Sydney"), 但前端不提供 UI.
 */
export interface TimezoneOption {
  value: string
  label: string
}

export const TIMEZONES: ReadonlyArray<TimezoneOption> = [
  { value: 'Asia/Shanghai', label: '(UTC+8) 北京/上海/香港' },
  { value: 'Asia/Tokyo', label: '(UTC+9) 东京' },
  { value: 'Asia/Seoul', label: '(UTC+9) 首尔' },
  { value: 'Asia/Dubai', label: '(UTC+4) 迪拜' },
  { value: 'Asia/Kolkata', label: '(UTC+5:30) 加尔各答' },
  { value: 'Europe/London', label: '(UTC+0) 伦敦' },
  { value: 'Europe/Berlin', label: '(UTC+1) 柏林/巴黎' },
  { value: 'Europe/Moscow', label: '(UTC+3) 莫斯科' },
  { value: 'America/New_York', label: '(UTC-5) 纽约' },
  { value: 'America/Chicago', label: '(UTC-6) 芝加哥' },
  { value: 'America/Los_Angeles', label: '(UTC-8) 洛杉矶' },
  { value: 'UTC', label: '(UTC+0) UTC' }
]

export const DEFAULT_TIMEZONE = 'Asia/Shanghai'

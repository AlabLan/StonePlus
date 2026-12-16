<template>
  <el-tooltip
    v-if="showTooltip"
    :content="tooltipContent"
    placement="top"
    :show-after="300"
  >
    <span
      class="time-display"
      data-testid="time-display"
    >{{ display }}</span>
  </el-tooltip>
  <span
    v-else
    class="time-display"
    data-testid="time-display"
  >{{ display }}</span>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { dayjs } from '@/utils/datetime'
import { useSettingsStore } from '@/stores/settings'

const props = withDefaults(
  defineProps<{
    /**
     * 后端时间字段（UTC ISO，例如 `2026-07-19T03:14:25.123Z`）；null / undefined / 非法值显示 `-`.
     */
    iso: string | null | undefined
    /**
     * 绝对时间格式串. 仅用于未来时刻兜底 (时钟漂移) 与 tooltip 内容 —
     * 长期历史不再回退绝对时间 (2026-09-14 起: < 30d 「X 天前」/ < 365d 「X 个月前」/ 之后「X 年前」).
     */
    format?: string
    /**
     * 是否对有效时间显示 hover tooltip（绝对时间 + 当前时区）.
     */
    tooltip?: boolean
  }>(),
  { format: 'YYYY-MM-DD HH:mm:ss', tooltip: true }
)

/**
 * 相对时间粒度阶梯 (2026-09-14 扩展: 长期历史不再回退绝对时间 — 避免"6 天前 → 2026-09-07
 * 14:30:25"这种格式跳变, 且列宽可控).
 * <p>
 * < 5min 「刚刚」/ < 1h 「X 分钟前」/ < 24h 「X 小时前」/ < 30d 「X 天前」
 * / < 365d 「X 个月前」/ 之后「X 年前」.
 * <p>
 * 未来时刻 (diffMs < 0) 是唯一回退绝对时间的分支 — "时间在未来" 本身就是时钟漂移的
 * 诊断线索, 显示成相对反而掩盖异常.
 */
const MIN_TO_JUST_NOW = 5
const MS_MINUTE = 60_000
const MS_HOUR = 3_600_000
const MS_DAY = 86_400_000
/** 月按 30 天计, 年为 365 天 (12 × 30 = 360 ≠ 365 的固有偏差可接受, 与业界惯例一致) */
const MS_MONTH = 30 * MS_DAY
const MS_YEAR = 365 * MS_DAY

const settings = useSettingsStore()
const now = ref(dayjs())

let timer: ReturnType<typeof setInterval> | null = null

onMounted(() => {
  // 15s 推进一次 — 让「刚刚」自动跳到「1 分钟前」, 比 30s 更及时.
  timer = setInterval(() => {
    now.value = dayjs()
  }, 15_000)
})

onBeforeUnmount(() => {
  if (timer) clearInterval(timer)
})

const parsed = computed(() => {
  if (!props.iso) return null
  const d = dayjs.utc(props.iso)
  return d.isValid() ? d : null
})

const display = computed(() => {
  const t = parsed.value
  if (!t) return '-'
  const diffMs = now.value.diff(t)
  // 未来时刻 → 绝对时间 (时钟漂移诊断线索, 见上方常量注释)
  if (diffMs < 0) return t.tz(settings.timezone).format(props.format)
  if (diffMs < MIN_TO_JUST_NOW * MS_MINUTE) return '刚刚'
  if (diffMs < MS_HOUR) return `${Math.floor(diffMs / MS_MINUTE)} 分钟前`
  if (diffMs < MS_DAY) return `${Math.floor(diffMs / MS_HOUR)} 小时前`
  if (diffMs < MS_MONTH) return `${Math.floor(diffMs / MS_DAY)} 天前`
  if (diffMs < MS_YEAR) return `${Math.floor(diffMs / MS_MONTH)} 个月前`
  return `${Math.floor(diffMs / MS_YEAR)} 年前`
})

const tooltipContent = computed(() => {
  const t = parsed.value
  if (!t) return ''
  return `${t.tz(settings.timezone).format(props.format)} · ${settings.timezone}`
})

const showTooltip = computed(() => props.tooltip && parsed.value !== null)
</script>

<style scoped>
.time-display {
  white-space: nowrap;
}
</style>

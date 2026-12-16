<template>
  <div
    class="check-stats-card"
    data-testid="check-stats-card"
  >
    <div class="check-stats-card__header">
      <div>
        <div class="check-stats-card__title">
          账号 SSH 检测结果
        </div>
        <div class="check-stats-card__subtitle">
          {{ subtitleText }}
        </div>
      </div>
    </div>

    <div
      v-loading="loading"
      class="check-stats-card__body"
    >
      <div
        v-if="!stats || stats.totalCount === 0"
        class="check-stats-card__empty"
      >
        <EmptyState description="暂无纳管账号" />
      </div>
      <div
        v-else
        class="check-stats-card__charts"
      >
        <!-- 成功/失败 环形图 -->
        <div
          class="check-stats-card__donut"
          data-testid="check-stats-donut"
        >
          <v-chart
            class="check-stats-card__chart"
            :option="donutOption"
            autoresize
          />
          <div class="check-stats-card__legend">
            <div class="check-stats-card__legend-item">
              <span
                class="check-stats-card__dot"
                :style="{ background: SUCCESS_COLOR }"
              />
              <span>成功</span>
              <strong class="check-stats-card__value">{{ stats.successCount }}</strong>
            </div>
            <div class="check-stats-card__legend-item">
              <span
                class="check-stats-card__dot"
                :style="{ background: DANGER_COLOR }"
              />
              <span>失败</span>
              <strong class="check-stats-card__value">{{ stats.failedCount }}</strong>
            </div>
          </div>
        </div>

        <!-- 失败 7 分类横向柱状图 -->
        <div
          class="check-stats-card__bars"
          data-testid="check-stats-bars"
        >
          <v-chart
            class="check-stats-card__chart"
            :option="barOption"
            autoresize
          />
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import VChart from 'vue-echarts'
import { use } from 'echarts/core'
import { PieChart, BarChart } from 'echarts/charts'
import {
  GridComponent,
  LegendComponent,
  TitleComponent,
  TooltipComponent
} from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import EmptyState from '@/components/common/EmptyState.vue'
import {
  FAILURE_CATEGORY_META,
  FAILURE_CATEGORY_ORDER,
  type FailureCategory
} from '@/constants/enums'
import type { AccountCheckStatsVO } from '@/api/account'

use([
  PieChart,
  BarChart,
  GridComponent,
  LegendComponent,
  TitleComponent,
  TooltipComponent,
  CanvasRenderer
])

const props = withDefaults(
  defineProps<{
    stats: AccountCheckStatsVO | null
    loading?: boolean
    /** 统计范围: 'global' = 全平台, 或传 hostId */
    scope?: 'global' | string
  }>(),
  { scope: 'global', loading: false }
)

// 主题色 (与 styles/tokens.scss 对齐, 避开 :root 计算以保证 SSR/happy-dom 稳定)
const SUCCESS_COLOR = '#16865c'
const DANGER_COLOR = '#d63c3c'
const WARNING_COLOR = '#c97808'
const INFO_COLOR = '#909399'

const subtitleText = computed(() => {
  const hostPart =
    props.scope === 'global' || !props.scope ? '全部纳管账号' : `主机 ${props.scope} 下纳管账号`
  return `当前快照 · ${hostPart}`
})

const donutOption = computed(() => ({
  tooltip: {
    trigger: 'item',
    formatter: '{b}: {c} ({d}%)'
  },
  series: [
    {
      type: 'pie',
      radius: ['58%', '78%'],
      avoidLabelOverlap: false,
      label: { show: false },
      labelLine: { show: false },
      data: [
        { name: '成功', value: props.stats?.successCount ?? 0, itemStyle: { color: SUCCESS_COLOR } },
        { name: '失败', value: props.stats?.failedCount ?? 0, itemStyle: { color: DANGER_COLOR } }
      ]
    }
  ]
}))

const barOption = computed(() => {
  const stats = props.stats!
  // 按 FAILURE_CATEGORY_ORDER 顺序 (danger → warning → info), 从上到下显示
  const ordered: FailureCategory[] = [...FAILURE_CATEGORY_ORDER]
  const categories = ordered.map((k) => FAILURE_CATEGORY_META[k].label)
  // NOT_EXECUTED 等新分类后端统计 VO 暂无对应字段 → undefined, 兜底 0 (后续后端补字段后自动生效)
  const values = ordered.map(
    (k) => (stats[`${camelKey(k)}Count` as keyof AccountCheckStatsVO] as number | undefined) ?? 0
  )
  const colors = ordered.map((k) => {
    const tt = FAILURE_CATEGORY_META[k].tagType
    if (tt === 'danger') return DANGER_COLOR
    if (tt === 'warning') return WARNING_COLOR
    return INFO_COLOR
  })

  return {
    grid: { left: 90, right: 30, top: 10, bottom: 20, containLabel: false },
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      formatter: (params: { axisValueLabel: string; value: number }[]) =>
        `${params[0].axisValueLabel}: <strong>${params[0].value}</strong>`
    },
    xAxis: {
      type: 'value',
      minInterval: 1,
      axisLabel: { color: '#909399', fontSize: 11 },
      splitLine: { lineStyle: { color: '#eee' } }
    },
    yAxis: {
      type: 'category',
      data: categories,
      inverse: true, // danger 在最上面
      axisLine: { show: false },
      axisTick: { show: false },
      axisLabel: { color: '#606266', fontSize: 12 }
    },
    series: [
      {
        type: 'bar',
        data: values.map((v, i) => ({ value: v, itemStyle: { color: colors[i] } })),
        barWidth: 16,
        label: {
          show: true,
          position: 'right',
          color: '#606266',
          fontSize: 11,
          formatter: '{c}'
        }
      }
    ]
  }
})

/**
 * 把 enum key (AUTH_FAIL) 转 camelCase 后缀 (authFail), 用于拼字段名.
 * 注意: 后端 VO 字段是 authFailCount / networkErrorCount / tooManyAuthFailuresCount 等.
 */
function camelKey(k: FailureCategory): string {
  const parts = k.toLowerCase().split('_')
  return parts[0] + parts.slice(1).map((p) => p[0].toUpperCase() + p.slice(1)).join('')
}
</script>

<style scoped>
.check-stats-card {
  padding: var(--sp-space-3) var(--sp-space-4);
  background: var(--sp-surface, #fff);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-md, 8px);
}

.check-stats-card__header {
  margin-bottom: var(--sp-space-3);
}

.check-stats-card__title {
  font-weight: 650;
  color: var(--sp-text-primary);
}

.check-stats-card__subtitle {
  margin-top: var(--sp-space-1);
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-xs);
}

.check-stats-card__body {
  min-height: 180px;
}

.check-stats-card__empty {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 180px;
}

.check-stats-card__charts {
  display: grid;
  grid-template-columns: 220px 1fr;
  gap: var(--sp-space-4);
  align-items: center;
}

.check-stats-card__donut {
  display: flex;
  align-items: center;
  gap: var(--sp-space-3);
}

.check-stats-card__chart {
  width: 180px;
  height: 180px;
}

.check-stats-card__legend {
  display: flex;
  flex-direction: column;
  gap: var(--sp-space-2);
}

.check-stats-card__legend-item {
  display: flex;
  align-items: center;
  gap: var(--sp-space-2);
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-secondary);
}

.check-stats-card__dot {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  flex-shrink: 0;
}

.check-stats-card__value {
  margin-left: auto;
  font-family: var(--sp-font-mono);
  font-weight: 600;
  color: var(--sp-text-primary);
}

.check-stats-card__bars {
  min-width: 0;
}

@media (max-width: 768px) {
  .check-stats-card__charts {
    grid-template-columns: 1fr;
  }

  .check-stats-card__donut {
    justify-content: center;
  }
}
</style>
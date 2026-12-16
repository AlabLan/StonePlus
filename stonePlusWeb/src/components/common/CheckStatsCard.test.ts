import { describe, it, expect, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import CheckStatsCard from './CheckStatsCard.vue'
import EmptyState from './EmptyState.vue'
import type { AccountCheckStatsVO } from '@/api/account'

// happy-dom 不支持 canvas 2d context, ECharts 渲染会抛 clearRect null.
// stub VChart 替换为简单占位 div, 保留 props 数据传递, 让 props / 渲染逻辑分支能跑到.
vi.mock('vue-echarts', () => ({
  default: {
    name: 'VChart',
    template: '<div class="v-chart-stub" :data-option="JSON.stringify(option)"></div>',
    props: ['option', 'autoresize']
  }
}))

const FULL_STATS: AccountCheckStatsVO = {
  totalCount: 10,
  successCount: 7,
  failedCount: 3,
  authFailCount: 1,
  networkErrorCount: 1,
  tooManyAuthFailuresCount: 0,
  passwordExpiredCount: 0,
  connectTimeoutCount: 1,
  commandTimeoutCount: 0,
  unknownCount: 0
}

describe('CheckStatsCard', () => {
  it('renders_emptyState_when_stats_is_null', () => {
    const wrapper = mount(CheckStatsCard, {
      props: { stats: null, loading: false }
    })
    expect(wrapper.find('[data-testid="check-stats-card"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="check-stats-donut"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="check-stats-bars"]').exists()).toBe(false)
    expect(wrapper.findComponent(EmptyState).exists()).toBe(true)
  })

  it('renders_emptyState_when_totalCount_is_zero', () => {
    const wrapper = mount(CheckStatsCard, {
      props: {
        stats: { ...FULL_STATS, totalCount: 0, successCount: 0, failedCount: 0 },
        loading: false
      }
    })
    expect(wrapper.find('[data-testid="check-stats-donut"]').exists()).toBe(false)
    expect(wrapper.findComponent(EmptyState).exists()).toBe(true)
  })

  it('renders_donut_and_bars_when_stats_has_data', () => {
    const wrapper = mount(CheckStatsCard, {
      props: { stats: FULL_STATS, loading: false }
    })
    expect(wrapper.find('[data-testid="check-stats-donut"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="check-stats-bars"]').exists()).toBe(true)
  })

  it('subtitle_shows_global_when_scope_is_global', () => {
    const wrapper = mount(CheckStatsCard, {
      props: { stats: FULL_STATS, scope: 'global' }
    })
    expect(wrapper.text()).toContain('当前快照')
    expect(wrapper.text()).toContain('全部纳管账号')
  })

  it('subtitle_shows_hostId_when_scope_is_hostId', () => {
    const wrapper = mount(CheckStatsCard, {
      props: { stats: FULL_STATS, scope: '2081991567829356546' }
    })
    expect(wrapper.text()).toContain('当前快照')
    expect(wrapper.text()).toContain('主机 2081991567829356546 下纳管账号')
  })

  it('renders_success_and_failed_legend_values', () => {
    const wrapper = mount(CheckStatsCard, {
      props: { stats: FULL_STATS, loading: false }
    })
    const text = wrapper.text()
    expect(text).toContain('成功')
    expect(text).toContain('失败')
    // legend values rendered
    expect(text).toContain('7') // successCount
    expect(text).toContain('3') // failedCount
  })
})
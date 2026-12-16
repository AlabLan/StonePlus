import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import { createMemoryHistory, createRouter } from 'vue-router'
import HomeView from './HomeView.vue'
import { getWorkbenchOverview, type WorkbenchOverviewVO } from '@/api/workbench'

// happy-dom 不支持 canvas 2d context, ECharts 渲染会抛 clearRect null.
// stub VChart 替换为占位 div (HomeView 与 CheckStatsCard 内嵌的 v-chart 都被替换).
vi.mock('vue-echarts', () => ({
  default: {
    name: 'VChart',
    template: '<div class="v-chart-stub"></div>',
    props: ['option', 'autoresize']
  }
}))

vi.mock('@/api/workbench', () => ({ getWorkbenchOverview: vi.fn() }))

const overviewMock = vi.mocked(getWorkbenchOverview)

function buildOverview(): WorkbenchOverviewVO {
  return {
    host: {
      total: 12,
      statusDistribution: { UNVERIFIED: 3, VERIFIED: 8, FAILED: 1, DISABLED: 0 },
      // 六项采集维度分布: 每项之和 = total=12, 且都带「未采集」档 (非 VERIFIED 主机)
      manufacturerDistribution: { Huawei: 6, Inspur: 3, ZTE: 1, 'Yangtze Computing': 1, UNKNOWN: 1 },
      osVersionDistribution: { 'uos 20': 8, 'centos 7': 2, 'kylin V10': 1, UNKNOWN: 1 },
      archDistribution: { x86_64: 9, aarch64: 2, UNKNOWN: 1 },
      // 核数/内存/磁盘三张桶图的档位数量刻意**不按降序** (320_450G 是最多的一档),
      // 用来锁住"按档位顺序渲染"这条设计 —— 一旦有人改成按数量排序, 断言会红.
      coreBucketDistribution: { LE16: 1, '17_32': 2, '33_48': 4, '49_72': 3, GT72: 1, UNKNOWN: 1 },
      memoryBucketDistribution: { LT100G: 1, '100_200G': 2, '200_320G': 2, '320_450G': 4, GT450G: 2, UNKNOWN: 1 },
      diskBucketDistribution: { LT1T: 1, '1_10T': 2, '10_32T': 3, '32_64T': 3, GT64T: 2, UNKNOWN: 1 },
      createdTrend7d: [
        { day: '2026-08-22', count: 1 },
        { day: '2026-08-23', count: 0 },
        { day: '2026-08-24', count: 2 },
        { day: '2026-08-25', count: 1 },
        { day: '2026-08-26', count: 0 },
        { day: '2026-08-27', count: 3 },
        { day: '2026-08-28', count: 2 }
      ]
    },
    account: {
      total: 30,
      typeDistribution: { ROOT: 5, SUDO_NOPASS: 10, SUDO_PASS: 8, NORMAL: 7 },
      expiringWithin7d: 3,
      checkStats: {
        totalCount: 20,
        successCount: 17,
        failedCount: 3,
        authFailCount: 1,
        networkErrorCount: 0,
        tooManyAuthFailuresCount: 0,
        passwordExpiredCount: 1,
        connectTimeoutCount: 1,
        commandTimeoutCount: 0,
        unknownCount: 0
      },
      expiryBuckets: { expired: 1, stale: 1, within7d: 2, within30d: 4 },
      topAccountsByHost: [
        { name: '10.0.0.1', count: 8 },
        { name: '10.0.0.2', count: 6 }
      ]
    },
    process: {
      total: 15,
      stateDistribution: { DRAFT: 2, READY: 3, ACTIVE: 7, UNTRACKED: 1, STOPPED: 1, FAILED: 1 },
      topByHost: [
        { name: '10.0.0.1', count: 5 },
        { name: '10.0.0.2', count: 4 }
      ],
      topChangeCodes: [
        { name: 'START_MATCH_READY', count: 6 },
        { name: 'PROCESS_DIED', count: 2 }
      ]
    },
    systemd: {
      total: 0,
      stateDistribution: {},
      topByHost: [],
      topChangeCodes: []
    },
    task: {
      total: 120,
      statusDistribution: { PENDING: 1, RUNNING: 2, SUCCESS: 100, PARTIAL: 10, FAILED: 5, CANCELLED: 1, SKIPPED: 1 },
      triggerTypeDistribution: { MANUAL: 90, EVENT: 20, SCHEDULED: 10 },
      opNameDistribution: {
        checkSsh: 50,
        collectHostInfo: 30,
        getExpireTime: 20,
        resetExpiry: 10,
        processStart: 5,
        processStop: 3,
        processRestart: 1,
        processHealthCheck: 1
      },
      trend7d: [
        { day: '2026-08-22', count: 8 },
        { day: '2026-08-23', count: 12 },
        { day: '2026-08-24', count: 10 },
        { day: '2026-08-25', count: 15 },
        { day: '2026-08-26', count: 9 },
        { day: '2026-08-27', count: 11 },
        { day: '2026-08-28', count: 14 }
      ]
    }
  }
}

async function mountView() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/', component: HomeView }]
  })
  await router.push('/')
  await router.isReady()

  return mount(HomeView, {
    global: {
      plugins: [createPinia(), router, ElementPlus]
    }
  })
}

describe('HomeView workbench (四块面板总体统计)', () => {
  beforeEach(() => {
    overviewMock.mockResolvedValue(buildOverview())
  })

  it('renders_four_panels_with_host_kpis', async () => {
    const wrapper = await mountView()
    await flushPromises()

    expect(wrapper.find('[data-testid="wb-host-panel"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="wb-account-panel"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="wb-process-panel"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="wb-task-panel"]').exists()).toBe(true)

    expect(wrapper.get('[data-testid="host-total"]').text()).toContain('12')
    expect(wrapper.get('[data-testid="host-verified"]').text()).toContain('8')
    expect(wrapper.get('[data-testid="host-unverified"]').text()).toContain('3')
    expect(wrapper.get('[data-testid="host-failed"]').text()).toContain('1')
  })

  it('renders_eight_host_charts_covering_collected_asset_dimensions', async () => {
    const wrapper = await mountView()
    await flushPromises()

    const hostPanel = wrapper.get('[data-testid="wb-host-panel"]')
    const titles = hostPanel.findAll('.chart-card__title').map((n) => n.text())

    expect(titles).toEqual([
      '状态分布',
      '近 7 天新增',
      '厂商归属',
      '发行版 / 版本',
      'CPU 架构',
      'CPU 核数分布',
      '内存规格分布',
      '磁盘容量分布'
    ])
    expect(hostPanel.findAll('.v-chart-stub')).toHaveLength(8)
  })

  it('bucket_charts_stay_in_declared_bucket_order_not_sorted_by_count', async () => {
    const wrapper = await mountView()
    await flushPromises()

    const hostPanel = wrapper.get('[data-testid="wb-host-panel"]')
    const titles = hostPanel.findAll('.chart-card__title').map((n) => n.text())
    const options = hostPanel
      .findAllComponents({ name: 'VChart' })
      .map((c: { props: (key: string) => unknown }) => c.props('option') as { yAxis: { data: string[] } })

    const expected: Record<string, string[]> = {
      'CPU 核数分布': ['≤16 核', '17-32 核', '33-48 核', '49-72 核', '>72 核', '未采集'],
      '内存规格分布': ['<100G', '100-200G', '200-320G', '320-450G', '>450G', '未采集'],
      '磁盘容量分布': ['<1T', '1-10T', '10-32T', '32-64T', '>64T', '未采集']
    }

    for (const [title, axis] of Object.entries(expected)) {
      const idx = titles.indexOf(title)
      expect(idx).toBeGreaterThanOrEqual(0)
      // mock 里数量最多的档位是 320_450G / 33_48 / 32_64T —— 若被改成按数量排序, 顺序会立刻不同
      expect(options[idx].yAxis.data).toEqual(axis)
    }
  })

  it('renders_account_kpis_from_check_stats_and_expiring', async () => {
    const wrapper = await mountView()
    await flushPromises()

    expect(wrapper.get('[data-testid="account-total"]').text()).toContain('30')
    expect(wrapper.get('[data-testid="account-pass"]').text()).toContain('17')
    expect(wrapper.get('[data-testid="account-fail"]').text()).toContain('3')
    // KPI 7 天内临期 = expired + within7d, 不含 stale
    expect(wrapper.get('[data-testid="account-expiring"]').text()).toContain('3')
  })

  it('expiry_pie_has_stale_bucket_in_gray_not_counted_as_expired', async () => {
    const wrapper = await mountView()
    await flushPromises()

    type PieDatum = { name: string; value: number; itemStyle: { color: string } }
    const accountPanel = wrapper.get('[data-testid="wb-account-panel"]')
    const options = accountPanel.findAllComponents({ name: 'VChart' })
      .map((c: { props: (key: string) => unknown }) => c.props('option') as {
        series: { data: PieDatum[] }[] | undefined
      })
    const chart = options.find((o: { series?: { data: PieDatum[] }[] }) =>
      o?.series?.[0]?.data?.some((d: PieDatum) => d.name === '已过期'))
    expect(chart).toBeDefined()
    const data = chart!.series![0].data
    const stale = data.find((d: PieDatum) => d.name === '疑似过期(快照陈旧)')
    expect(stale).toBeDefined()
    expect(stale!.value).toBe(1)
    // 灰=待核实, 不与真实过期的红色抢语义
    const expired = data.find((d: PieDatum) => d.name === '已过期')!
    expect(stale!.itemStyle.color).not.toBe(expired.itemStyle.color)
  })

  it('process_kpi_pending_equals_ready_plus_untracked_and_failed_equals_failed', async () => {
    const wrapper = await mountView()
    await flushPromises()

    expect(wrapper.get('[data-testid="process-total"]').text()).toContain('15')
    expect(wrapper.get('[data-testid="process-active"]').text()).toContain('7')
    // 待处理 = READY(3) + UNTRACKED(1) = 4
    expect(wrapper.get('[data-testid="process-pending"]').text()).toContain('4')
    expect(wrapper.get('[data-testid="process-pending"]').text()).toContain('待启动')
    // 异常 = FAILED
    expect(wrapper.get('[data-testid="process-failed"]').text()).toContain('1')
  })

  it('renders_task_kpis_without_recent_execution_records', async () => {
    const wrapper = await mountView()
    await flushPromises()

    expect(wrapper.get('[data-testid="task-total"]').text()).toContain('120')
    // 进行中 = PENDING(1) + RUNNING(2) = 3
    expect(wrapper.get('[data-testid="task-active"]').text()).toContain('3')
    expect(wrapper.get('[data-testid="task-failed"]').text()).toContain('5')
    // 今日执行 = trend7d 最后一天
    expect(wrapper.get('[data-testid="task-today"]').text()).toContain('14')
    // 任务块不再有"最近执行记录"表格
    expect(wrapper.text()).not.toContain('最近执行记录')
  })

  it('shows_a_retryable_error_instead_of_stale_content', async () => {
    overviewMock.mockRejectedValueOnce(new Error('network unavailable'))

    const wrapper = await mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('工作台数据加载失败')
    expect(wrapper.get('[data-testid="overview-retry"]').text()).toContain('重新加载')
  })
})

import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus from 'element-plus'
import ProcessListView from './ProcessListView.vue'
import { pageProcesses, getProcessStateCounts } from '@/api/process'
import { queryOptions } from '@/api/options'
import type { ProcessManagedVO } from '@/api/process'
import type { PageResult } from '@/types/api'

vi.mock('@/api/process', () => ({
  pageProcesses: vi.fn(),
  deleteProcess: vi.fn(),
  startProcess: vi.fn(),
  stopProcess: vi.fn(),
  restartProcess: vi.fn(),
  healthCheckProcess: vi.fn(),
  confirmBindProcess: vi.fn(),
  getProcessStateCounts: vi.fn(),
  submitBatchOp: vi.fn()
}))
// 视图的主机/账号/标签映射已迁移 OPTIONS 通道 (SPEC_OPTION_CHANNEL §5.2) — mock 通道入口整包清空
vi.mock('@/api/options', () => ({
  queryOptions: vi.fn().mockResolvedValue([]),
  listOptionTypes: vi.fn()
}))

const pageProcessesMock = vi.mocked(pageProcesses)
const stateCountsMock = vi.mocked(getProcessStateCounts)
const queryOptionsMock = vi.mocked(queryOptions)

const activeRow = {
  id: 'p-1',
  name: 'nginx',
  businessState: 'ACTIVE',
  hostId: 'h-1',
  accountId: 'a-1',
  processStartTime: '2026-10-20T03:00:00Z',
  labelIds: []
} as unknown as ProcessManagedVO

/** 表头列名 → body 单元格文本 (经主表 DOM, 启动账号列渲染断言用) */
async function accountCellText(w: ReturnType<typeof mount>): Promise<string> {
  await flushPromises()
  const ths = w.findAll('.el-table__header-wrapper th')
  const idx = ths.findIndex((th) => th.text().includes('启动账号'))
  expect(idx).toBeGreaterThanOrEqual(0)
  const row = w.findAll('.el-table__body-wrapper tbody tr')[0]
  return row.findAll('td')[idx]!.text()
}

function pageResult(total: number, records: ProcessManagedVO[] = []): PageResult<ProcessManagedVO> {
  return { total, current: 1, size: 10, pages: total ? 1 : 0, records }
}

async function mountView() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/process/list', component: ProcessListView },
      { path: '/process/detail/:id', component: { template: '<div />' } },
      { path: '/process/import', component: { template: '<div />' } },
      { path: '/task/:id', component: { template: '<div />' } }
    ]
  })
  await router.push('/process/list')
  await router.isReady()
  setActivePinia(createPinia())
  const w = mount(ProcessListView, { global: { plugins: [router, ElementPlus] } })
  await flushPromises()
  return w
}

interface SortCtx {
  prop: string
  order: 'ascending' | 'descending' | null
}

/** 通过 el-table 真实事件通道触发排序 (验证模板绑定接线, 而非直调函数) */
async function emitSort(w: ReturnType<typeof mount>, ctx: SortCtx) {
  w.findComponent({ name: 'ElTable' }).vm.$emit('sort-change', ctx)
  await flushPromises()
}

function firstPageArg(w: ReturnType<typeof mount>): Record<string, unknown> {
  void w
  return pageProcessesMock.mock.calls.at(-1)![0] as Record<string, unknown>
}

describe('ProcessListView 已运行列远程排序 (2026-10-27)', () => {
  beforeEach(() => {
    pageProcessesMock.mockResolvedValue(pageResult(1, [activeRow]))
    stateCountsMock.mockResolvedValue({} as never)
  })

  it('已运行列是 custom 远程排序列, 由后端分页排序', async () => {
    const w = await mountView()
    const col = w
      .findAllComponents({ name: 'ElTableColumn' })
      .find((c) => c.props('label') === '已运行')
    expect(col).toBeTruthy()
    expect(col!.props('sortable')).toBe('custom')
  })

  it('降序 (首击): 下发 orderBy=uptime & asc=false, 且回第 1 页', async () => {
    const w = await mountView()
    pageProcessesMock.mockClear()
    // 先翻到第 3 页, 排序后必须回 1
    ;(w.vm as unknown as { page: { current: number } }).page.current = 3

    await emitSort(w, { prop: 'uptime', order: 'descending' })

    expect(firstPageArg(w)).toEqual(
      expect.objectContaining({ current: 1, size: 10, orderBy: 'uptime', asc: false })
    )
  })

  it('升序: 下发 orderBy=uptime & asc=true', async () => {
    const w = await mountView()
    pageProcessesMock.mockClear()

    await emitSort(w, { prop: 'uptime', order: 'ascending' })

    expect(firstPageArg(w)).toEqual(
      expect.objectContaining({ orderBy: 'uptime', asc: true })
    )
  })

  it('第三态取消排序: 不再携带 orderBy 参数 (后端回默认序)', async () => {
    const w = await mountView()
    await emitSort(w, { prop: 'uptime', order: 'descending' })
    pageProcessesMock.mockClear()

    await emitSort(w, { prop: 'uptime', order: null })

    const pageArg = firstPageArg(w)
    expect(pageArg.orderBy).toBeUndefined()
    expect(pageArg.asc).toBeUndefined()
  })

  it('排序切换不清筛选: keyword 等筛选条件原样保留', async () => {
    const w = await mountView()
    const vm = w.vm as unknown as {
      filter: { keyword: string; labelIds: string[] }
    }
    vm.filter.keyword = 'nginx'
    vm.filter.labelIds = ['l-1']
    pageProcessesMock.mockClear()

    await emitSort(w, { prop: 'uptime', order: 'ascending' })

    expect(pageProcessesMock.mock.calls[0][1]).toEqual(
      expect.objectContaining({ keyword: 'nginx', labelIds: ['l-1'] })
    )
    // 排序参数与筛选参数同请求共存
    expect(firstPageArg(w)).toEqual(expect.objectContaining({ orderBy: 'uptime' }))
  })

  it('「重置」一并取消排序 (回到默认序)', async () => {
    const w = await mountView()
    await emitSort(w, { prop: 'uptime', order: 'descending' })
    pageProcessesMock.mockClear()

    await (w.vm as unknown as { resetFilter: () => Promise<void> }).resetFilter()

    expect(firstPageArg(w).orderBy).toBeUndefined()
  })

  it('其他列的 sort-change 不触发重查 (只认 prop=uptime, handler 短路)', async () => {
    const w = await mountView()
    pageProcessesMock.mockClear()

    await emitSort(w, { prop: 'name', order: 'ascending' })

    expect(pageProcessesMock.mock.calls).toHaveLength(0)
  })

  it('分页栏 layout 含 total 与 sizes (全站统一 2026-10-27)', async () => {
    const w = await mountView()
    const pagination = w.findComponent({ name: 'ElPagination' })
    expect(pagination.props('layout')).toBe('total, sizes, prev, pager, next')
  })
})

describe('ProcessListView 监听端口筛选 (2026-11-10)', () => {
  beforeEach(() => {
    pageProcessesMock.mockResolvedValue(pageResult(1, [activeRow]))
    stateCountsMock.mockResolvedValue({} as never)
  })

  it('NONE: 未知(未监听)口径只下发 portFilter, 不带 port', async () => {
    const w = await mountView()
    const vm = w.vm as unknown as {
      filter: { portFilter: string; portNumber: string }
      reload: () => Promise<void>
    }
    vm.filter.portFilter = 'NONE'
    pageProcessesMock.mockClear()

    await vm.reload()

    expect(pageProcessesMock.mock.calls[0][1]).toEqual(
      expect.objectContaining({ portFilter: 'NONE' })
    )
    expect(pageProcessesMock.mock.calls[0][1]!.port).toBeUndefined()
  })

  it('EQ: 合法端口号归一化为数字随 port 下发', async () => {
    const w = await mountView()
    const vm = w.vm as unknown as {
      filter: { portFilter: string; portNumber: string }
      reload: () => Promise<void>
    }
    vm.filter.portFilter = 'EQ'
    vm.filter.portNumber = '8080'
    pageProcessesMock.mockClear()

    await vm.reload()

    expect(pageProcessesMock.mock.calls[0][1]).toEqual(
      expect.objectContaining({ portFilter: 'EQ', port: 8080 })
    )
  })

  it('EQ 端口号非法 (越界/非数字): 拦截本次查询不调接口', async () => {
    const w = await mountView()
    const vm = w.vm as unknown as {
      filter: { portFilter: string; portNumber: string }
      reload: () => Promise<void>
    }
    vm.filter.portFilter = 'EQ'
    vm.filter.portNumber = '99999'
    pageProcessesMock.mockClear()

    await vm.reload()
    expect(pageProcessesMock.mock.calls).toHaveLength(0)

    vm.filter.portNumber = 'abc'
    await vm.reload()
    expect(pageProcessesMock.mock.calls).toHaveLength(0)
  })

  it('「重置」清空端口筛选 (下发参数不含 portFilter)', async () => {
    const w = await mountView()
    const vm = w.vm as unknown as {
      filter: { portFilter: string }
      resetFilter: () => Promise<void>
    }
    vm.filter.portFilter = 'ANY'

    await vm.resetFilter()

    expect(vm.filter.portFilter).toBe('')
    expect(pageProcessesMock.mock.calls.at(-1)![1]!.portFilter).toBeUndefined()
  })
})

describe('ProcessListView 账号名 VO 直带 + 启动账号远程搜索 (2026-11-13)', () => {
  beforeEach(() => {
    pageProcessesMock.mockResolvedValue(pageResult(1, [activeRow]))
    stateCountsMock.mockResolvedValue({} as never)
    queryOptionsMock.mockResolvedValue([])
  })

  it('启动账号列渲染 VO 直带的 username, 不再查全局字典 (2026-11-13 字典截断事故修复)', async () => {
    pageProcessesMock.mockResolvedValue(pageResult(1, [
      { ...activeRow, username: 'deploy-user' } as unknown as ProcessManagedVO
    ]))
    const w = await mountView()
    expect(await accountCellText(w)).toBe('deploy-user')
  })

  it('username 缺失 (归属账号已删) → 显示 -, 不裸渲染 accountId', async () => {
    const w = await mountView()
    expect(await accountCellText(w)).toBe('-')
    expect(w.text()).not.toContain('a-1')
  })

  it('远程搜索: 输入关键词按 keyword 查 options 通道 (不传 size — 传任一即翻分页形态; 展示截 50)', async () => {
    queryOptionsMock.mockResolvedValue([
      { id: 'a-9', label: 'app-user', subLabel: '10.1.1.9', attrs: {} }
    ] as never)
    const w = await mountView()
    queryOptionsMock.mockClear()

    await (w.vm as unknown as { searchAccountCandidates: (q: string) => Promise<void> })
      .searchAccountCandidates('app')

    expect(queryOptionsMock).toHaveBeenCalledWith('account', { keyword: 'app' })
    const candidates = (w.vm as unknown as { accountCandidates: { id: string }[] }).accountCandidates
    expect(candidates.map((c) => c.id)).toContain('a-9')
  })

  it('已选值不在新候选里时经 ids 通道回填并入候选 (label 不丢成裸 id)', async () => {
    queryOptionsMock.mockImplementation(async (_type: string, params?: { ids?: string[] }) => {
      if (params?.ids) return [{ id: 'a-1', label: 'kept-user', subLabel: '10.1.1.1', attrs: {} }] as never
      return [] as never
    })
    const w = await mountView()
    ;(w.vm as unknown as { filter: { accountId: string } }).filter.accountId = 'a-1'

    await (w.vm as unknown as { searchAccountCandidates: (q: string) => Promise<void> })
      .searchAccountCandidates('nomatch')

    expect(queryOptionsMock).toHaveBeenCalledWith('account', expect.objectContaining({ ids: ['a-1'] }))
    const candidates = (w.vm as unknown as { accountCandidates: { id: string }[] }).accountCandidates
    expect(candidates.map((c) => c.id)).toContain('a-1')
  })
})

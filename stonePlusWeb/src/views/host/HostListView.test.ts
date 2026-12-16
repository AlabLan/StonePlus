import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus, { ElMessageBox } from 'element-plus'
import HostListView from './HostListView.vue'
import { pageHosts, deleteHost, collectHostInfoSingle } from '@/api/host'
import type { HostVO, TaskVO } from '@/api'
import type { PageResult } from '@/types/api'

vi.mock('@/api/host', () => ({
  pageHosts: vi.fn(),
  deleteHost: vi.fn(),
  collectHostInfoSingle: vi.fn(),
  // 给默认实现而不是裸 vi.fn(): 组件在 onMounted 里就 .then() 它, 返回 undefined 会炸
  getHostFilterOptions: vi.fn(() => Promise.resolve({ arch: [], osVersions: [] }))
}))
// 标签下拉已迁移 OPTIONS 通道 (SPEC_OPTION_CHANNEL §5.2) — mock 通道入口整包清空
vi.mock('@/api/options', () => ({
  queryOptions: vi.fn().mockResolvedValue([]),
  listOptionTypes: vi.fn()
}))

const pageHostsMock = vi.mocked(pageHosts)
const deleteHostMock = vi.mocked(deleteHost)
const collectMock = vi.mocked(collectHostInfoSingle)

const host: HostVO = {
  id: 'h-1',
  ip: '10.0.1.10',
  hostname: 'web-01',
  sshPort: 22,
  osType: 'Ubuntu 22.04',
  status: 'VERIFIED',
  createdSource: 'MANUAL',
  lastCollectedAt: '2026-07-19T03:00:00Z'
} as unknown as HostVO

function pageResult<T>(total: number, records: T[] = []): PageResult<T> {
  return { total, current: 1, size: 10, pages: total ? 1 : 0, records }
}

async function mountView() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/host/list', component: HostListView },
      { path: '/host/detail/:id', component: { template: '<div>detail</div>' } }
    ]
  })
  await router.push('/host/list')
  await router.isReady()
  setActivePinia(createPinia())
  const wrapper = mount(HostListView, { global: { plugins: [router, ElementPlus] } })
  await flushPromises()
  return wrapper
}

describe('HostListView row actions (detail + more dropdown)', () => {
  beforeEach(() => {
    pageHostsMock.mockResolvedValue(pageResult(1, [host]))
    deleteHostMock.mockResolvedValue(undefined)
    collectMock.mockResolvedValue({ id: 'task-1' } as unknown as TaskVO)
  })

  it('renders the detail link visible per row', async () => {
    const w = await mountView()
    const detailBtns = w.findAll('.el-button')
    expect(detailBtns.some((b) => b.text().includes('详情'))).toBe(true)
  })

  it('exposes a "更多" dropdown trigger next to the detail link', async () => {
    const w = await mountView()
    const trigger = w.find('[aria-label="更多操作"]')
    expect(trigger.exists()).toBe(true)
    expect(trigger.text()).toContain('更多')
  })

  it('wraps the row actions in a flex container so "详情" and "更多" share one baseline', async () => {
    const w = await mountView()
    const actions = w.find('.row-actions')
    expect(actions.exists()).toBe(true)
    expect(actions.text()).toContain('详情')
    expect(actions.text()).toContain('更多')
  })

  it('clicking the trigger opens a dropdown with three actions', async () => {
    const w = await mountView()
    await w.find('[aria-label="更多操作"]').trigger('click')
    await flushPromises()
    // Element Plus dropdown renders into document.body via Popper.
    const items = document.body.querySelectorAll('.el-dropdown-menu__item')
    const labels = Array.from(items).map((el) => (el.textContent ?? '').trim())
    expect(labels).toEqual(expect.arrayContaining(['采集', '编辑', '删除']))
  })

  it('the delete item is visually separated via el-dropdown separator', async () => {
    const w = await mountView()
    await w.find('[aria-label="更多操作"]').trigger('click')
    await flushPromises()
    // Element Plus `divided` 单独渲染一个 separator <li class="el-dropdown-menu__item--divided">,
    // 它位于"删除"项之前, 视觉上把危险动作与普通动作隔开.
    const separator = document.body.querySelector('[role="separator"].el-dropdown-menu__item--divided')
    expect(separator, 'a divided separator should exist before the delete item').toBeTruthy()
  })

  it('dropdown command "collect" invokes collectHostInfoSingle', async () => {
    const w = await mountView()
    await w.find('[aria-label="更多操作"]').trigger('click')
    await flushPromises()
    const items = Array.from(document.body.querySelectorAll('.el-dropdown-menu__item')) as HTMLElement[]
    const collectItem = items.find((el) => (el.textContent ?? '').trim() === '采集')
    expect(collectItem).toBeTruthy()
    collectItem!.click()
    await flushPromises()
    expect(collectMock).toHaveBeenCalledWith('h-1')
  })

  it('dropdown command "edit" opens the host form dialog', async () => {
    const w = await mountView()
    await w.find('[aria-label="更多操作"]').trigger('click')
    await flushPromises()
    const items = Array.from(document.body.querySelectorAll('.el-dropdown-menu__item')) as HTMLElement[]
    const editItem = items.find((el) => (el.textContent ?? '').trim() === '编辑')!
    editItem.click()
    await flushPromises()
    // 内部 state: formVisible = true, editingHost = host
    expect((w.vm as unknown as { formVisible: boolean }).formVisible).toBe(true)
    expect((w.vm as unknown as { editingHost: { id: string } }).editingHost.id).toBe('h-1')
  })

  it('dropdown command "delete" requires a second confirmation then calls deleteHost', async () => {
    const w = await mountView()
    await w.find('[aria-label="更多操作"]').trigger('click')
    await flushPromises()

    // ElMessageBox 在 happy-dom 下是 async service, 直接 spy 接管.
    const confirmSpy = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)

    const items = Array.from(document.body.querySelectorAll('.el-dropdown-menu__item')) as HTMLElement[]
    const deleteItem = items.find((el) => (el.textContent ?? '').trim() === '删除')!
    deleteItem.click()
    await flushPromises()

    expect(confirmSpy).toHaveBeenCalled()
    expect(deleteHostMock).toHaveBeenCalledWith('h-1')
  })

  it('架构与发行版筛选拆成精确参数下发 (组合串 uos|20 → osDistribution + osVersion 两个字段)', async () => {
    const w = await mountView()
    pageHostsMock.mockClear()

    const vm = w.vm as unknown as {
      filter: { arch: string; osVersionKey: string }
      reload: () => Promise<void>
    }
    vm.filter.arch = 'x86_64'
    vm.filter.osVersionKey = 'uos|20'
    await vm.reload()

    // 组合串必须在请求层拆开 —— 后端要的是两个精确等值参数, 不是一个 "uos|20"
    expect(pageHostsMock).toHaveBeenCalledWith(
      { current: 1, size: 10 },
      expect.objectContaining({ arch: 'x86_64', osDistribution: 'uos', osVersion: '20' })
    )
  })

  it('未选架构/发行版时不下发这两个参数 (空串不能变成 arch="")', async () => {
    const w = await mountView()
    pageHostsMock.mockClear()

    await (w.vm as unknown as { reload: () => Promise<void> }).reload()

    const params = pageHostsMock.mock.calls[0][1] as Record<string, unknown>
    expect(params.arch).toBeUndefined()
    expect(params.osDistribution).toBeUndefined()
    expect(params.osVersion).toBeUndefined()
  })
})

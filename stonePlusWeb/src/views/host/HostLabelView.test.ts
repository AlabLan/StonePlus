import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import ElementPlus, { ElMessageBox } from 'element-plus'
import HostLabelView from './HostLabelView.vue'
import {
  pageHostLabels,
  deleteHostLabel
} from '@/api/hostLabel'
import type { HostLabelVO } from '@/api'
import type { PageResult } from '@/types/api'

vi.mock('@/api/hostLabel', () => ({
  pageHostLabels: vi.fn(),
  deleteHostLabel: vi.fn(),
  createHostLabel: vi.fn(),
  updateHostLabel: vi.fn()
}))

const pageMock = vi.mocked(pageHostLabels)
const deleteMock = vi.mocked(deleteHostLabel)

const label: HostLabelVO = {
  id: 'l-1',
  labelName: '生产环境',
  labelDesc: '线上主机',
  color: '#246bfd',
  createTime: '2026-07-19T03:00:00Z'
} as unknown as HostLabelVO

function pageResult<T>(total: number, records: T[] = []): PageResult<T> {
  return { total, current: 1, size: 10, pages: total ? 1 : 0, records }
}

async function mountView() {
  setActivePinia(createPinia())
  const wrapper = mount(HostLabelView, { global: { plugins: [ElementPlus] } })
  await flushPromises()
  return wrapper
}

describe('HostLabelView row actions (more dropdown only)', () => {
  beforeEach(() => {
    pageMock.mockResolvedValue(pageResult(1, [label]))
    deleteMock.mockResolvedValue(undefined)
  })

  it('renders the "更多" dropdown trigger', async () => {
    const w = await mountView()
    const trigger = w.find('[aria-label="更多操作"]')
    expect(trigger.exists()).toBe(true)
    expect(trigger.text()).toContain('更多')
  })

  it('dropdown contains 编辑 + 删除 (delete with divided)', async () => {
    const w = await mountView()
    await w.find('[aria-label="更多操作"]').trigger('click')
    await flushPromises()
    const items = Array.from(document.body.querySelectorAll('.el-dropdown-menu__item'))
    const labels = items.map((el) => (el.textContent ?? '').trim())
    expect(labels).toEqual(expect.arrayContaining(['编辑', '删除']))
    const separator = document.body.querySelector(
      '[role="separator"].el-dropdown-menu__item--divided'
    )
    expect(separator).toBeTruthy()
  })

  it('编辑 command opens the dialog with the editing flag set', async () => {
    const w = await mountView()
    await w.find('[aria-label="更多操作"]').trigger('click')
    await flushPromises()
    const items = Array.from(document.body.querySelectorAll('.el-dropdown-menu__item')) as HTMLElement[]
    const editItem = items.find((el) => (el.textContent ?? '').trim() === '编辑')!
    editItem.click()
    await flushPromises()
    expect((w.vm as unknown as { isEdit: boolean }).isEdit).toBe(true)
    expect((w.vm as unknown as { dialogVisible: boolean }).dialogVisible).toBe(true)
  })

  it('删除 command runs ElMessageBox.confirm then deleteHostLabel', async () => {
    const w = await mountView()
    await w.find('[aria-label="更多操作"]').trigger('click')
    await flushPromises()

    const confirmSpy = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)

    const items = Array.from(document.body.querySelectorAll('.el-dropdown-menu__item')) as HTMLElement[]
    const deleteItem = items.find((el) => (el.textContent ?? '').trim() === '删除')!
    deleteItem.click()
    await flushPromises()

    expect(confirmSpy).toHaveBeenCalled()
    expect(deleteMock).toHaveBeenCalledWith('l-1')
  })
})

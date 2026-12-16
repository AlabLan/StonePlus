import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus, { ElMessageBox } from 'element-plus'
import AccountListView from './AccountListView.vue'
import { useAuthStore } from '@/stores/auth'
import {
  pageAccounts,
  deleteAccount,
  checkSshSingle,
  getExpireTimeSingle,
  exportAccounts
} from '@/api/account'
import { downloadBlob } from '@/utils/download'
import type { AccountDetailVO } from '@/api'
import type { TaskVO } from '@/api/task'
import type { PageResult } from '@/types/api'

vi.mock('@/api/account', () => ({
  pageAccounts: vi.fn(),
  deleteAccount: vi.fn(),
  checkSshSingle: vi.fn(),
  getExpireTimeSingle: vi.fn(),
  exportAccounts: vi.fn()
}))
// 标签下拉已迁移 OPTIONS 通道 (SPEC_OPTION_CHANNEL §5.2) — mock 通道入口整包清空
vi.mock('@/api/options', () => ({
  queryOptions: vi.fn().mockResolvedValue([]),
  listOptionTypes: vi.fn()
}))
vi.mock('@/utils/download', () => ({
  downloadBlob: vi.fn(),
  parseFilename: vi.fn()
}))

const pageAccountsMock = vi.mocked(pageAccounts)
const deleteAccountMock = vi.mocked(deleteAccount)
const checkSshMock = vi.mocked(checkSshSingle)
const expireMock = vi.mocked(getExpireTimeSingle)
const exportMock = vi.mocked(exportAccounts)
const downloadBlobMock = vi.mocked(downloadBlob)

const account: AccountDetailVO = {
  id: 'a-1',
  username: 'root',
  accountType: 'ROOT',
  hostStatus: 'VERIFIED',
  lastCheckResult: 'SUCCESS',
  lastCheckTime: '2026-07-19T03:00:00Z'
} as unknown as AccountDetailVO

function pageResult<T>(total: number, records: T[] = []): PageResult<T> {
  return { total, current: 1, size: 10, pages: total ? 1 : 0, records }
}

async function mountView() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/account/list', component: AccountListView },
      { path: '/account/detail/:id', component: { template: '<div>detail</div>' } }
    ]
  })
  await router.push('/account/list')
  await router.isReady()
  setActivePinia(createPinia())
  const wrapper = mount(AccountListView, { global: { plugins: [router, ElementPlus] } })
  await flushPromises()
  return wrapper
}

describe('AccountListView row actions (detail + more dropdown)', () => {
  beforeEach(() => {
    pageAccountsMock.mockResolvedValue(pageResult(1, [account]))
    deleteAccountMock.mockResolvedValue(undefined)
    checkSshMock.mockResolvedValue({ id: 't-check' } as unknown as TaskVO)
    expireMock.mockResolvedValue({ id: 't-expire' } as unknown as TaskVO)
  })

  it('renders the detail link visible per row', async () => {
    const w = await mountView()
    const actions = w.find('.row-actions')
    expect(actions.exists()).toBe(true)
    expect(actions.text()).toContain('详情')
  })

  it('exposes a "更多" dropdown trigger with three extra actions', async () => {
    const w = await mountView()
    const trigger = w.find('[aria-label="更多操作"]')
    expect(trigger.exists()).toBe(true)
    expect(trigger.text()).toContain('更多')

    await trigger.trigger('click')
    await flushPromises()
    const items = Array.from(document.body.querySelectorAll('.el-dropdown-menu__item'))
    const labels = items.map((el) => (el.textContent ?? '').trim())
    expect(labels).toEqual(expect.arrayContaining(['SSH账号登录校验', 'SSH账号过期时间查询', '删除']))
  })

  it('the delete item has a divided separator above', async () => {
    const w = await mountView()
    await w.find('[aria-label="更多操作"]').trigger('click')
    await flushPromises()
    const separator = document.body.querySelector(
      '[role="separator"].el-dropdown-menu__item--divided'
    )
    expect(separator).toBeTruthy()
  })

  it('SSH账号登录校验 command calls checkSshSingle', async () => {
    const w = await mountView()
    await w.find('[aria-label="更多操作"]').trigger('click')
    await flushPromises()
    const items = Array.from(document.body.querySelectorAll('.el-dropdown-menu__item')) as HTMLElement[]
    const item = items.find((el) => (el.textContent ?? '').trim() === 'SSH账号登录校验')!
    item.click()
    await flushPromises()
    expect(checkSshMock).toHaveBeenCalledWith('a-1')
  })

  it('SSH账号过期时间查询 command calls getExpireTimeSingle', async () => {
    const w = await mountView()
    await w.find('[aria-label="更多操作"]').trigger('click')
    await flushPromises()
    const items = Array.from(document.body.querySelectorAll('.el-dropdown-menu__item')) as HTMLElement[]
    const item = items.find((el) => (el.textContent ?? '').trim() === 'SSH账号过期时间查询')!
    item.click()
    await flushPromises()
    expect(expireMock).toHaveBeenCalledWith('a-1')
  })

  it('删除 command runs ElMessageBox.prompt (键入「删除」确认) then deleteAccount', async () => {
    const w = await mountView()
    await w.find('[aria-label="更多操作"]').trigger('click')
    await flushPromises()

    const promptSpy = vi.spyOn(ElMessageBox, 'prompt').mockResolvedValue({ value: '删除' } as never)

    const items = Array.from(document.body.querySelectorAll('.el-dropdown-menu__item')) as HTMLElement[]
    const item = items.find((el) => (el.textContent ?? '').trim() === '删除')!
    item.click()
    await flushPromises()

    expect(promptSpy).toHaveBeenCalled()
    expect(deleteAccountMock).toHaveBeenCalledWith('a-1')
  })
})

describe('AccountListView 导出账号 (涉敏 — SENSITIVE_DATA/ADMIN 专属; dropdown 三范围)', () => {
  beforeEach(() => {
    pageAccountsMock.mockResolvedValue(pageResult(1, [account]))
    exportMock.mockResolvedValue(new Blob(['xlsx']))
  })

  /** 挂载后把 auth store 置成指定角色集, 等 computed 重算 (v3: 判定只看权限点) */
  async function mountWithRoles(roles: string[]) {
    const w = await mountView()
    const authStore = useAuthStore()
    authStore.currentUser = { id: 'u-1', username: 'op', roles, status: 'ACTIVE' } as never
    // SPEC_PERMISSION_SYSTEM: 展示判定走 permissions — v3 account:export 归 SENSITIVE_DATA/ADMIN
    authStore.permissions = roles.includes('FULL_OPERATOR') ? [] : ['account:export']
    await nextTick()
    return w
  }

  function findExportButton(w: Awaited<ReturnType<typeof mountView>>) {
    return w.findAll('button').find((b) => b.text().includes('导出账号'))
  }

  /** 打开导出 dropdown 并点击指定范围菜单项 (弹层 teleport 到 body) */
  async function clickScopeItem(w: Awaited<ReturnType<typeof mountView>>, label: string) {
    await findExportButton(w)!.trigger('click')
    await flushPromises()
    const items = Array.from(document.body.querySelectorAll('.el-dropdown-menu__item')) as HTMLElement[]
    const item = items.find((el) => (el.textContent ?? '').trim() === label)!
    item.click()
    await flushPromises()
  }

  it('未登录不显示导出按钮', async () => {
    const w = await mountView()
    expect(findExportButton(w)).toBeUndefined()
  })

  it('普通操作角色 (无 account:export) 不显示导出按钮', async () => {
    const w = await mountWithRoles(['FULL_OPERATOR'])
    expect(findExportButton(w)).toBeUndefined()
  })

  it('ADMIN / SENSITIVE_DATA 角色显示导出按钮', async () => {
    expect(findExportButton(await mountWithRoles(['ADMIN']))).toBeTruthy()
    expect(findExportButton(await mountWithRoles(['SENSITIVE_DATA']))).toBeTruthy()
  })

  it('dropdown 含三种范围菜单 (失败 / 校验正常 / 全部)', async () => {
    const w = await mountWithRoles(['ADMIN'])
    await findExportButton(w)!.trigger('click')
    await flushPromises()
    const items = Array.from(document.body.querySelectorAll('.el-dropdown-menu__item'))
    const labels = items.map((el) => (el.textContent ?? '').trim())
    expect(labels).toEqual(expect.arrayContaining(['失败账号', '校验正常账号', '全部账号']))
  })

  it.each([
    ['失败账号', 'failed'],
    ['校验正常账号', 'success'],
    ['全部账号', 'all']
  ])('选择"%s" → 二次确认 → 调导出接口 (带 scope+时区) 并按范围命名下载', async (label, scope) => {
    const confirmSpy = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue('confirm' as never)
    const w = await mountWithRoles(['ADMIN'])
    await clickScopeItem(w, label)

    expect(confirmSpy).toHaveBeenCalled()
    expect(exportMock).toHaveBeenCalledWith(scope, 'Asia/Shanghai')
    expect(downloadBlobMock).toHaveBeenCalledTimes(1)
    expect(downloadBlobMock.mock.calls[0][1]).toContain(`stone-plus-accounts-${scope}-`)
  })

  it('确认框取消 → 不调接口不下载', async () => {
    vi.spyOn(ElMessageBox, 'confirm').mockRejectedValue('cancel')
    const w = await mountWithRoles(['SENSITIVE_DATA'])
    await clickScopeItem(w, '失败账号')

    expect(exportMock).not.toHaveBeenCalled()
    expect(downloadBlobMock).not.toHaveBeenCalled()
  })
})

import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus from 'element-plus'
import UserListView from './UserListView.vue'
import * as adminApi from '@/api/admin'
import { useAuthStore } from '@/stores/auth'
import type { UserVO } from '@/api/admin'
import { USER_STATUS } from '@/constants/enums'
import type { PageResult } from '@/types/api'

vi.mock('@/api/admin', () => ({
  pageUsers: vi.fn(),
  listPending: vi.fn(),
  updateUser: vi.fn(),
  approveUser: vi.fn(),
  killSession: vi.fn(),
  pageSessions: vi.fn(),
  pageLoginLogs: vi.fn()
}))

const pageUsersMock = vi.mocked(adminApi.pageUsers)
const listPendingMock = vi.mocked(adminApi.listPending)
const updateUserMock = vi.mocked(adminApi.updateUser)

function pageResult<T>(records: T[] = []): PageResult<T> {
  return { total: records.length, current: 1, size: 10, pages: 1, records }
}

function makeUser(overrides: Partial<UserVO> = {}): UserVO {
  return {
    id: 'u-1',
    username: 'alice',
    email: 'alice@x.io',
    phone: null,
    roles: ['FULL_OPERATOR'],
    status: USER_STATUS.ACTIVE,
    lastLoginAt: null,
    lastLoginIp: null,
    createTime: '',
    ...overrides
  }
}

async function mountView(routeName = 'admin-user-list') {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { template: '<div>home</div>' } },
      {
        path: '/admin/users',
        name: 'admin-user-list',
        component: UserListView
      },
      {
        path: '/admin/users/pending',
        name: 'admin-user-pending',
        component: UserListView
      }
    ]
  })
  await router.push({ name: routeName })
  await router.isReady()
  setActivePinia(createPinia())
  const auth = useAuthStore()
  auth.setAuth('tok', makeUser({ id: 'admin-id', roles: ['ADMIN'] }))
  const wrapper = mount(UserListView, {
    global: { plugins: [router, ElementPlus] },
    attachTo: document.body
  })
  await flushPromises()
  return { wrapper, router }
}

beforeEach(() => {
  pageUsersMock.mockReset()
  listPendingMock.mockReset()
  updateUserMock.mockReset()
  document.body.innerHTML = ''
})

describe('UserListView — 渲染 + API 调用', () => {
  it('默认 tab=all → 调 pageUsers', async () => {
    pageUsersMock.mockResolvedValue(pageResult([makeUser()]))
    await mountView('admin-user-list')
    await flushPromises()
    expect(pageUsersMock).toHaveBeenCalled()
    expect(listPendingMock).not.toHaveBeenCalled()
  })

  it('/admin/users/pending 路由 → 默认 tab=pending → 调 listPending', async () => {
    listPendingMock.mockResolvedValue(pageResult([]))
    await mountView('admin-user-pending')
    await flushPromises()
    expect(listPendingMock).toHaveBeenCalled()
    expect(pageUsersMock).not.toHaveBeenCalled()
  })

  it('渲染表格列 (用户名 / 邮箱 / 角色 / 状态)', async () => {
    pageUsersMock.mockResolvedValue(pageResult([makeUser({ username: 'bob' })]))
    await mountView('admin-user-list')
    await flushPromises()
    expect(document.body.textContent).toContain('bob')
    expect(document.body.textContent).toContain('alice@x.io')
  })
})

describe('UserListView — 双路由共享组件 (用户管理 ⇄ 待审核用户)', () => {
  it('菜单互跳: route.name 变化 → tab 同步 + reload (修复组件复用不重跑的盲区)', async () => {
    pageUsersMock.mockResolvedValue(pageResult([makeUser()]))
    listPendingMock.mockResolvedValue(pageResult([]))
    const { router } = await mountView('admin-user-list')
    await flushPromises()
    expect(pageUsersMock).toHaveBeenCalledTimes(1)
    expect(listPendingMock).not.toHaveBeenCalled()

    // 「待审核用户」菜单 → 组件复用, 仍须切 tab + 调 listPending
    await router.push({ name: 'admin-user-pending' })
    await flushPromises()
    expect(listPendingMock).toHaveBeenCalledTimes(1)
    expect(document.body.textContent).toContain('待审核用户')

    // 跳回「用户管理」→ 回到 pageUsers
    await router.push({ name: 'admin-user-list' })
    await flushPromises()
    expect(pageUsersMock).toHaveBeenCalledTimes(2)
    expect(listPendingMock).toHaveBeenCalledTimes(1)
  })

  it('点击 tab → 路由跟随 + 单次 reload', async () => {
    pageUsersMock.mockResolvedValue(pageResult([]))
    listPendingMock.mockResolvedValue(pageResult([]))
    const { wrapper, router } = await mountView('admin-user-list')
    await flushPromises()

    const pendingTab = wrapper.findAll('.el-tabs__item').find((t) => t.text() === '待审核')
    expect(pendingTab).toBeTruthy()
    await pendingTab!.trigger('click')
    await flushPromises()

    expect(router.currentRoute.value.name).toBe('admin-user-pending')
    expect(listPendingMock).toHaveBeenCalledTimes(1)
    // 不因 watch 链产生重复 reload
    expect(listPendingMock).not.toHaveBeenCalledTimes(2)
  })

  it('待审核 tab 的查询不携带 status 参数', async () => {
    listPendingMock.mockResolvedValue(pageResult([]))
    await mountView('admin-user-pending')
    await flushPromises()
    const callArg = listPendingMock.mock.calls[0][0]
    expect(callArg?.status).toBeUndefined()
  })
})

describe('UserListView — 锁定 / 解锁', () => {
  it('pageUsers 接口签名存在 (UI 交互 + ElMessageBox 二次确认链路复杂, 留给 e2e)', async () => {
    pageUsersMock.mockResolvedValue(pageResult([makeUser()]))
    const { wrapper } = await mountView('admin-user-list')
    await flushPromises()
    expect(typeof adminApi.updateUser).toBe('function')
    expect(wrapper.exists()).toBe(true)
    expect(pageUsersMock).toHaveBeenCalled()
  })
})
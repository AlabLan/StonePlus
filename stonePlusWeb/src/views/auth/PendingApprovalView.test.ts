import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus from 'element-plus'
import PendingApprovalView from './PendingApprovalView.vue'
import { useAuthStore } from '@/stores/auth'
import * as authApi from '@/api/auth'
import { USER_STATUS } from '@/constants/enums'

vi.mock('@/api/auth', () => ({
  getMe: vi.fn(),
  login: vi.fn(),
  register: vi.fn(),
  logout: vi.fn(),
  updateProfile: vi.fn(),
  changePassword: vi.fn()
}))

const getMeMock = vi.mocked(authApi.getMe)

async function mountView() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { template: '<div>home</div>' } },
      { path: '/login', component: { template: '<div>login</div>' } },
      { path: '/pending', component: PendingApprovalView }
    ]
  })
  await router.push('/pending')
  await router.isReady()
  setActivePinia(createPinia())
  const auth = useAuthStore()
  auth.setAuth('tok', {
    id: 'u-1',
    username: 'guest1',
    email: null,
    phone: null,
    roles: [],
    status: USER_STATUS.PENDING_APPROVAL,
    lastLoginAt: null,
    lastLoginIp: null,
    createTime: '2026-08-01T00:00:00Z'
  })
  const wrapper = mount(PendingApprovalView, {
    global: { plugins: [router, ElementPlus] },
    attachTo: document.body
  })
  await flushPromises()
  return { wrapper, router, auth }
}

beforeEach(() => {
  getMeMock.mockReset()
  document.body.innerHTML = ''
})

describe('PendingApprovalView — 标题 + 退出按钮', () => {
  it('渲染等待审核主标题', async () => {
    const { wrapper } = await mountView()
    expect(wrapper.text()).toContain('等待管理员审核')
  })

  it('渲染「退出登录」按钮', async () => {
    const { wrapper } = await mountView()
    expect(wrapper.text()).toContain('退出登录')
  })
})

describe('PendingApprovalView — onMounted 拉 getMe + 轮询', () => {
  it('mount 后立即调 getMe', async () => {
    getMeMock.mockResolvedValue({
      id: 'u-1',
      username: 'guest1',
      email: null,
      phone: null,
      roles: [],
      status: USER_STATUS.PENDING_APPROVAL,
      lastLoginAt: null,
      lastLoginIp: null,
      createTime: ''
    })
    await mountView()
    await flushPromises()
    expect(getMeMock).toHaveBeenCalled()
  })

  it('轮询发现 ACTIVE → 跳 /', async () => {
    getMeMock.mockResolvedValueOnce({
      id: 'u-1',
      username: 'guest1',
      email: null,
      phone: null,
      roles: [],
      status: USER_STATUS.ACTIVE,
      lastLoginAt: null,
      lastLoginIp: null,
      createTime: ''
    })
    const { router } = await mountView()
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/')
  })

  it('轮询发现 LOCKED → 跳 /login', async () => {
    getMeMock.mockResolvedValueOnce({
      id: 'u-1',
      username: 'guest1',
      email: null,
      phone: null,
      roles: [],
      status: USER_STATUS.LOCKED,
      lastLoginAt: null,
      lastLoginIp: null,
      createTime: ''
    })
    const { router } = await mountView()
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/login')
  })
})
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus from 'element-plus'
import UserDropdownMenu from './UserDropdownMenu.vue'
import { useAuthStore } from '@/stores/auth'
import * as authApi from '@/api/auth'
import type { AuthUser } from '@/api/auth'

vi.mock('@/api/auth', () => ({
  logout: vi.fn()
}))

const logoutMock = vi.mocked(authApi.logout)

function makeUser(overrides: Partial<AuthUser> = {}): AuthUser {
  return {
    id: 'u-1',
    username: 'alice',
    email: null,
    phone: null,
    roles: ['FULL_OPERATOR'],
    status: 'ACTIVE',
    lastLoginAt: null,
    lastLoginIp: null,
    createTime: '',
    ...overrides
  }
}

async function mountMenu() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { template: '<div>home</div>' } },
      { path: '/login', component: { template: '<div>login</div>' } },
      { path: '/register', component: { template: '<div>register</div>' } },
      { path: '/profile', component: { template: '<div>profile</div>' } }
    ]
  })
  setActivePinia(createPinia())
  const wrapper = mount(UserDropdownMenu, { global: { plugins: [router, ElementPlus] } })
  await flushPromises()
  return { wrapper, router }
}

describe('UserDropdownMenu — 未登录态', () => {
  beforeEach(() => {
    logoutMock.mockReset()
  })

  it('显示登录 / 注册按钮', async () => {
    const { wrapper } = await mountMenu()
    expect(wrapper.text()).toContain('登录')
    expect(wrapper.text()).toContain('注册')
    expect(wrapper.text()).not.toContain('alice')
  })

  it('点击登录跳到 /login', async () => {
    const { wrapper, router } = await mountMenu()
    const buttons = wrapper.findAll('button')
    const loginBtn = buttons.find((b) => b.text().includes('登录'))
    expect(loginBtn).toBeDefined()
    await loginBtn!.trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/login')
  })

  it('点击注册跳到 /register', async () => {
    const { wrapper, router } = await mountMenu()
    const buttons = wrapper.findAll('button')
    const regBtn = buttons.find((b) => b.text().includes('注册'))
    expect(regBtn).toBeDefined()
    await regBtn!.trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/register')
  })
})

describe('UserDropdownMenu — 已登录态', () => {
  beforeEach(() => {
    logoutMock.mockReset()
    logoutMock.mockResolvedValue(undefined)
  })

  it('显示用户名 + 头像, 不显示登录/注册按钮', async () => {
    const { wrapper } = await mountMenu()
    const auth = useAuthStore()
    auth.setAuth('tok', makeUser({ username: 'alice' }))
    await flushPromises()

    expect(wrapper.text()).toContain('alice')
    expect(wrapper.text()).not.toContain('登录')
    expect(wrapper.text()).not.toContain('注册')
  })

  it('点击触发器打开 dropdown, 含「个人中心」+「登出」', async () => {
    const { wrapper } = await mountMenu()
    const auth = useAuthStore()
    auth.setAuth('tok', makeUser())
    await flushPromises()

    const trigger = wrapper.find('[aria-label="用户菜单"]')
    expect(trigger.exists()).toBe(true)
    await trigger.trigger('click')
    await flushPromises()

    const items = document.body.querySelectorAll('.el-dropdown-menu__item')
    const labels = Array.from(items).map((el) => (el.textContent ?? '').trim())
    expect(labels).toEqual(expect.arrayContaining(['个人中心', '登出']))
  })

  it('点击「个人中心」跳到 /profile', async () => {
    const { wrapper, router } = await mountMenu()
    const auth = useAuthStore()
    auth.setAuth('tok', makeUser())
    await flushPromises()

    await wrapper.find('[aria-label="用户菜单"]').trigger('click')
    await flushPromises()
    const items = Array.from(document.body.querySelectorAll('.el-dropdown-menu__item')) as HTMLElement[]
    const profileItem = items.find((el) => (el.textContent ?? '').trim().includes('个人中心'))
    expect(profileItem).toBeDefined()
    profileItem!.click()
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/profile')
  })

  it('点击「登出」调用 store.logout 并跳 /login', async () => {
    const { wrapper, router } = await mountMenu()
    const auth = useAuthStore()
    auth.setAuth('tok', makeUser())
    await flushPromises()

    await wrapper.find('[aria-label="用户菜单"]').trigger('click')
    await flushPromises()
    const items = Array.from(document.body.querySelectorAll('.el-dropdown-menu__item')) as HTMLElement[]
    const logoutItem = items.find((el) => (el.textContent ?? '').trim().includes('登出'))
    expect(logoutItem).toBeDefined()
    logoutItem!.click()
    await flushPromises()
    // store.logout 调 api.logout + clearAuth; 组件随后 push /login
    expect(logoutMock).toHaveBeenCalled()
    expect(auth.token).toBeNull()
    expect(auth.currentUser).toBeNull()
    expect(router.currentRoute.value.path).toBe('/login')
  })

  it('dropdown header 显示当前角色 Tag (roles[] v3 — 首个 + 等N个)', async () => {
    const { wrapper } = await mountMenu()
    const auth = useAuthStore()
    auth.setAuth('tok', makeUser({ roles: ['FULL_OPERATOR', 'SENSITIVE_DATA'] }))
    await flushPromises()

    await wrapper.find('[aria-label="用户菜单"]').trigger('click')
    await flushPromises()
    const header = document.body.querySelector('.user-dropdown-menu__header')
    expect(header?.textContent).toContain('全岗位操作员')
    expect(header?.textContent).toContain('等2个')
  })

  it('dropdown header 空 roles → 「未绑定角色」', async () => {
    const { wrapper } = await mountMenu()
    const auth = useAuthStore()
    auth.setAuth('tok', makeUser({ roles: [] }))
    await flushPromises()

    await wrapper.find('[aria-label="用户菜单"]').trigger('click')
    await flushPromises()
    const header = document.body.querySelector('.user-dropdown-menu__header')
    expect(header?.textContent).toContain('未绑定角色')
  })
})
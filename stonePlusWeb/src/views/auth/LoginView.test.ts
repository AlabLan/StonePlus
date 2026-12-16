import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus from 'element-plus'
import LoginView from './LoginView.vue'
import * as authApi from '@/api/auth'
import { useAuthStore } from '@/stores/auth'

vi.mock('@/api/auth', () => ({
  login: vi.fn(),
  getMe: vi.fn(),
  logout: vi.fn(),
  register: vi.fn(),
  updateProfile: vi.fn(),
  changePassword: vi.fn()
}))

const loginMock = vi.mocked(authApi.login)
const getMeMock = vi.mocked(authApi.getMe)

async function mountLogin(routeQuery: Record<string, string> = {}) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { template: '<div>home</div>' } },
      { path: '/login', component: LoginView },
      { path: '/register', component: { template: '<div>register</div>' } }
    ]
  })
  await router.push({ path: '/login', query: routeQuery })
  await router.isReady()
  setActivePinia(createPinia())
  const wrapper = mount(LoginView, {
    global: { plugins: [router, ElementPlus] },
    attachTo: document.body
  })
  await flushPromises()
  return { wrapper, router }
}

beforeEach(() => {
  loginMock.mockReset()
  getMeMock.mockReset()
  document.body.innerHTML = ''
})

describe('LoginView — 渲染', () => {
  it('渲染品牌区 + 表单', async () => {
    await mountLogin()
    expect(document.body.textContent).toContain('StonePlus')
    expect(document.body.textContent).toContain('更稳的基础设施')
    expect(document.body.textContent).toContain('登录')
  })

  it('「立即注册」链接跳到 /register', async () => {
    const { wrapper, router } = await mountLogin()
    const buttons = wrapper.findAll('button')
    const registerLink = buttons.find((b) => b.text().includes('立即注册'))
    expect(registerLink).toBeDefined()
    await registerLink!.trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/register')
  })
})

describe('LoginView — 提交流', () => {
  it('成功 → 调 auth.login + auth.fetchMe + push next (默认 /)', async () => {
    const { router } = await mountLogin()
    loginMock.mockResolvedValue({
      token: 'tok',
      userId: 'u-1',
      username: 'alice',
      roles: ['FULL_OPERATOR'],
      status: 'ACTIVE',
      permissions: ['workbench:view']
    })
    getMeMock.mockResolvedValue({
      id: 'u-1',
      username: 'alice',
      email: null,
      phone: null,
      roles: ['FULL_OPERATOR'],
      status: 'ACTIVE',
      lastLoginAt: null,
      lastLoginIp: null,
      createTime: ''
    })
    const inputs = document.body.querySelectorAll('.login-view input')
    setNativeValue(inputs[0] as HTMLInputElement, 'alice')
    setNativeValue(inputs[1] as HTMLInputElement, 'pwd123456')
    await flushPromises()
    const submitBtn = document.body.querySelector(
      '.login-view button.el-button--primary'
    ) as HTMLButtonElement
    submitBtn.click()
    await flushPromises()
    expect(loginMock).toHaveBeenCalledWith({ username: 'alice', password: 'pwd123456' })
    expect(getMeMock).toHaveBeenCalled()
    expect(router.currentRoute.value.path).toBe('/')
  })

  it('成功且 next 查询参数存在 → 跳 next', async () => {
    const { router } = await mountLogin({ next: '/admin/users' })
    loginMock.mockResolvedValue({
      token: 'tok',
      userId: 'u-1',
      username: 'alice',
      roles: ['FULL_OPERATOR'],
      status: 'ACTIVE',
      permissions: ['workbench:view']
    })
    getMeMock.mockResolvedValue({
      id: 'u-1',
      username: 'alice',
      email: null,
      phone: null,
      roles: ['FULL_OPERATOR'],
      status: 'ACTIVE',
      lastLoginAt: null,
      lastLoginIp: null,
      createTime: ''
    })
    const inputs = document.body.querySelectorAll('.login-view input')
    setNativeValue(inputs[0] as HTMLInputElement, 'alice')
    setNativeValue(inputs[1] as HTMLInputElement, 'pwd123456')
    await flushPromises()
    const submitBtn = document.body.querySelector(
      '.login-view button.el-button--primary'
    ) as HTMLButtonElement
    submitBtn.click()
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/admin/users')
  })

  it('API 失败 → 不跳转, 由 useErrorHandler 弹 toast', async () => {
    loginMock.mockRejectedValue(new Error('用户名或密码错误'))
    await mountLogin()
    const inputs = document.body.querySelectorAll('.login-view input')
    setNativeValue(inputs[0] as HTMLInputElement, 'alice')
    setNativeValue(inputs[1] as HTMLInputElement, 'pwd123456')
    await flushPromises()
    const submitBtn = document.body.querySelector(
      '.login-view button.el-button--primary'
    ) as HTMLButtonElement
    submitBtn.click()
    await flushPromises()
    // store 未设置 token (login 失败不 setAuth)
    const auth = useAuthStore()
    expect(auth.token).toBeNull()
  })
})

function setNativeValue(input: HTMLInputElement, value: string) {
  const setter = Object.getOwnPropertyDescriptor(
    window.HTMLInputElement.prototype,
    'value'
  )?.set
  setter?.call(input, value)
  input.dispatchEvent(new Event('input', { bubbles: true }))
  input.dispatchEvent(new Event('blur', { bubbles: true }))
}
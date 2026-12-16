import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus from 'element-plus'
import RegisterView from './RegisterView.vue'
import * as authApi from '@/api/auth'

vi.mock('@/api/auth', () => ({
  register: vi.fn(),
  login: vi.fn(),
  getMe: vi.fn(),
  logout: vi.fn(),
  updateProfile: vi.fn(),
  changePassword: vi.fn()
}))

const registerMock = vi.mocked(authApi.register)

async function mountView() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { template: '<div>home</div>' } },
      { path: '/login', component: { template: '<div>login</div>' } },
      { path: '/register', component: RegisterView }
    ]
  })
  await router.push('/register')
  await router.isReady()
  setActivePinia(createPinia())
  const wrapper = mount(RegisterView, {
    global: { plugins: [router, ElementPlus] },
    attachTo: document.body
  })
  await flushPromises()
  return { wrapper, router }
}

beforeEach(() => {
  registerMock.mockReset()
  document.body.innerHTML = ''
})

describe('RegisterView — 渲染', () => {
  it('渲染品牌区 + 表单字段', async () => {
    await mountView()
    expect(document.body.textContent).toContain('StonePlus')
    expect(document.body.textContent).toContain('注册')
    const inputs = document.body.querySelectorAll('.register-view input')
    // username + password + confirm + email + phone = 5
    expect(inputs.length).toBe(5)
  })

  it('「立即登录」链接跳到 /login', async () => {
    const { wrapper, router } = await mountView()
    const buttons = wrapper.findAll('button')
    const loginLink = buttons.find((b) => b.text().includes('立即登录'))
    expect(loginLink).toBeDefined()
    await loginLink!.trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/login')
  })
})

describe('RegisterView — 提交契约', () => {
  it('合法表单 → 调 register(...) + 跳 /login', async () => {
    registerMock.mockResolvedValue({
      id: 'u-1',
      username: 'bob',
      email: 'b@x.io',
      phone: null,
      roles: [],
      status: 'PENDING_APPROVAL',
      lastLoginAt: null,
      lastLoginIp: null,
      createTime: ''
    })
    const { router } = await mountView()
    const inputs = document.body.querySelectorAll('.register-view input')
    setNativeValue(inputs[0] as HTMLInputElement, 'bob')
    setNativeValue(inputs[1] as HTMLInputElement, 'password123')
    setNativeValue(inputs[2] as HTMLInputElement, 'password123')
    setNativeValue(inputs[3] as HTMLInputElement, 'b@x.io')
    setNativeValue(inputs[4] as HTMLInputElement, '13800000000')
    await flushPromises()
    const submitBtn = document.body.querySelector(
      '.register-view button.el-button--primary'
    ) as HTMLButtonElement
    submitBtn.click()
    await flushPromises()
    expect(registerMock).toHaveBeenCalledWith({
      username: 'bob',
      password: 'password123',
      email: 'b@x.io',
      phone: '13800000000'
    })
    expect(router.currentRoute.value.path).toBe('/login')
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
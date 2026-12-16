import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus from 'element-plus'
import ProfileView from './ProfileView.vue'
import { useAuthStore } from '@/stores/auth'
import * as authApi from '@/api/auth'
import { USER_STATUS } from '@/constants/enums'

vi.mock('@/api/auth', () => ({
  updateProfile: vi.fn(),
  changePassword: vi.fn(),
  getMe: vi.fn(),
  login: vi.fn(),
  register: vi.fn(),
  logout: vi.fn()
}))

const updateProfileMock = vi.mocked(authApi.updateProfile)
const changePasswordMock = vi.mocked(authApi.changePassword)

async function mountView(roles: string[] = ['FULL_OPERATOR']) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { template: '<div>home</div>' } },
      { path: '/login', component: { template: '<div>login</div>' } },
      { path: '/profile', component: ProfileView },
      { path: '/admin/users', component: { template: '<div>admin</div>' } }
    ]
  })
  await router.push('/profile')
  await router.isReady()
  setActivePinia(createPinia())
  const auth = useAuthStore()
  auth.setAuth('tok', {
    id: 'u-1',
    username: 'alice',
    email: 'alice@x.io',
    phone: '13800000000',
    roles,
    status: USER_STATUS.ACTIVE,
    lastLoginAt: '2026-08-01T00:00:00Z',
    lastLoginIp: '127.0.0.1',
    createTime: '2026-07-01T00:00:00Z'
    // SPEC_PERMISSION_SYSTEM: 管理后台入口按 admin:user:manage 判定 (ADMIN 种子持有)
  }, roles.includes('ADMIN') ? ['admin:user:manage'] : [])
  const wrapper = mount(ProfileView, {
    global: { plugins: [router, ElementPlus] },
    attachTo: document.body
  })
  await flushPromises()
  return { wrapper, router, auth }
}

beforeEach(() => {
  updateProfileMock.mockReset()
  changePasswordMock.mockReset()
  document.body.innerHTML = ''
})

describe('ProfileView — 渲染', () => {
  it('渲染基本信息 + 改密卡片', async () => {
    await mountView()
    expect(document.body.textContent).toContain('个人中心')
    expect(document.body.textContent).toContain('alice')
    expect(document.body.textContent).toContain('基本信息')
    expect(document.body.textContent).toContain('修改密码')
  })

  it('ADMIN 用户看到进入管理后台入口', async () => {
    await mountView(['ADMIN'])
    expect(document.body.textContent).toContain('进入用户管理后台')
  })

  it('非 ADMIN 用户不显示管理入口', async () => {
    await mountView(['FULL_OPERATOR'])
    expect(document.body.textContent).not.toContain('进入用户管理后台')
  })
})

describe('ProfileView — 改 profile', () => {
  it('点击保存 → 调 updateProfile + 跳 /login', async () => {
    updateProfileMock.mockResolvedValue({
      id: 'u-1',
      username: 'alice',
      email: 'new@x.io',
      phone: null,
      roles: ['FULL_OPERATOR'],
      status: USER_STATUS.ACTIVE,
      lastLoginAt: null,
      lastLoginIp: null,
      createTime: ''
    })
    const { router } = await mountView()
    // 找保存按钮 — 第一个 el-button--primary
    const saveBtns = document.body.querySelectorAll(
      '.profile-view button.el-button--primary'
    )
    expect(saveBtns.length).toBeGreaterThan(0)
    ;(saveBtns[0] as HTMLButtonElement).click()
    await flushPromises()
    expect(updateProfileMock).toHaveBeenCalled()
    expect(router.currentRoute.value.path).toBe('/login')
  })
})

describe('ProfileView — 改密码', () => {
  it('点击修改密码 → 调 changePassword + 跳 /login', async () => {
    changePasswordMock.mockResolvedValue({
      id: 'u-1',
      username: 'alice',
      email: null,
      phone: null,
      roles: ['FULL_OPERATOR'],
      status: USER_STATUS.ACTIVE,
      lastLoginAt: null,
      lastLoginIp: null,
      createTime: ''
    })
    const { router } = await mountView()
    const saveBtns = document.body.querySelectorAll(
      '.profile-view button.el-button--primary'
    )
    // 第二个 primary 按钮是改密的
    ;(saveBtns[1] as HTMLButtonElement).click()
    await flushPromises()
    expect(changePasswordMock).toHaveBeenCalled()
    expect(router.currentRoute.value.path).toBe('/login')
  })
})
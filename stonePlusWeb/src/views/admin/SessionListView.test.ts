import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus from 'element-plus'
import SessionListView from './SessionListView.vue'
import * as adminApi from '@/api/admin'
import { useAuthStore } from '@/stores/auth'
import type { SessionVO } from '@/api/admin'
import type { PageResult } from '@/types/api'

vi.mock('@/api/admin', () => ({
  pageSessions: vi.fn(),
  killSession: vi.fn(),
  pageUsers: vi.fn(),
  listPending: vi.fn(),
  updateUser: vi.fn(),
  approveUser: vi.fn(),
  pageLoginLogs: vi.fn()
}))

const pageSessionsMock = vi.mocked(adminApi.pageSessions)

function makeSession(overrides: Partial<SessionVO> = {}): SessionVO {
  return {
    sessionId: 's-1',
    maskedToken: 'abcd1234',
    userId: 'u-1',
    username: 'alice',
    roles: ['FULL_OPERATOR'],
    ip: '127.0.0.1',
    device: 'PC',
    browser: 'Chrome',
    os: 'macOS',
    loginAt: '2026-08-01T00:00:00Z',
    logoutAt: '2026-08-01T01:00:00Z',
    logoutReason: 'USER_LOGOUT',
    ...overrides
  }
}

async function mountView() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/admin/sessions', component: SessionListView }
    ]
  })
  await router.push('/admin/sessions')
  await router.isReady()
  setActivePinia(createPinia())
  const auth = useAuthStore()
  auth.setAuth('tok', {
    id: 'admin-id',
    username: 'admin',
    email: null,
    phone: null,
    roles: ['ADMIN'],
    status: 'ACTIVE',
    lastLoginAt: null,
    lastLoginIp: null,
    createTime: ''
  })
  const wrapper = mount(SessionListView, {
    global: { plugins: [router, ElementPlus] },
    attachTo: document.body
  })
  await flushPromises()
  return { wrapper, router }
}

beforeEach(() => {
  pageSessionsMock.mockReset()
  document.body.innerHTML = ''
})

describe('SessionListView — 渲染 + API', () => {
  it('mount → 调 pageSessions', async () => {
    pageSessionsMock.mockResolvedValue({
      total: 0,
      current: 1,
      size: 10,
      pages: 0,
      records: [] as SessionVO[]
    } as PageResult<SessionVO>)
    await mountView()
    expect(pageSessionsMock).toHaveBeenCalled()
  })

  it('渲染用户名 / IP / masked token', async () => {
    pageSessionsMock.mockResolvedValue({
      total: 1,
      current: 1,
      size: 10,
      pages: 1,
      records: [makeSession({ username: 'bob', ip: '10.0.1.1' })]
    } as PageResult<SessionVO>)
    await mountView()
    await flushPromises()
    expect(document.body.textContent).toContain('bob')
    expect(document.body.textContent).toContain('10.0.1.1')
    expect(document.body.textContent).toContain('abcd1234')
  })
})
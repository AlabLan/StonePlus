import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus from 'element-plus'
import ServiceReferencedAccountView from './ServiceReferencedAccountView.vue'
import { pageServiceReferencedAccounts, type ServiceReferencedAccountVO } from '@/api/account'
import type { PageResult } from '@/types/api'

vi.mock('@/api/account', () => ({
  pageServiceReferencedAccounts: vi.fn(),
  checkSshBatch: vi.fn(),
  resetExpirySingle: vi.fn()
}))

const pageMock = vi.mocked(pageServiceReferencedAccounts)

const futureIso = (hoursLater: number) => new Date(Date.now() + hoursLater * 3600_000).toISOString()

function buildRow(
  ip: string,
  level: 1 | 3 | 6,
  overrides: Partial<ServiceReferencedAccountVO> = {}
): ServiceReferencedAccountVO {
  const account = level === 1
    ? { lastCheckResult: 'FAILED', lastCheckCategory: 'AUTH_FAIL' }
    : level === 3
      ? { passwordExpireTime: new Date(Date.now() - 3600_000).toISOString() }
      : { lastCheckResult: 'SUCCESS', passwordExpireTime: futureIso(90 * 24) }
  return {
    account: { id: `a-${ip}`, ip, username: 'app', accountType: 'NORMAL', ...account },
    activeServiceCount: level === 1 ? 3 : 1,
    totalServiceCount: level === 1 ? 3 : 1,
    services: [],
    orphanServices: [],
    ...overrides
  } as unknown as ServiceReferencedAccountVO
}

async function mountView(rows: ServiceReferencedAccountVO[]) {
  pageMock.mockResolvedValue({ total: rows.length, current: 1, size: 10, pages: 1, records: rows } as PageResult<ServiceReferencedAccountVO>)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: ServiceReferencedAccountView },
      { path: '/account/detail/:id', component: { template: '<div>detail</div>' } },
      { path: '/process/detail/:id', component: { template: '<div>detail</div>' } },
      { path: '/task/:id', component: { template: '<div>task</div>' } },
      { path: '/op/change-password', component: { template: '<div>pwd</div>' } }
    ]
  })
  await router.push('/')
  await router.isReady()
  setActivePinia(createPinia())
  const wrapper = mount(ServiceReferencedAccountView, { global: { plugins: [router, ElementPlus] } })
  await flushPromises()
  return wrapper
}

describe('ServiceReferencedAccountView — 风险口径渲染', () => {
  beforeEach(() => pageMock.mockReset())

  it('默认只看有风险：等级 6 被过滤，等级 1 排前且展示「密码错误」', async () => {
    const wrapper = await mountView([
      buildRow('10.0.0.6', 6),
      buildRow('10.0.0.3', 3),
      buildRow('10.0.0.1', 1)
    ])
    const text = wrapper.text()
    expect(text).toContain('10.0.0.1')
    expect(text).toContain('密码错误')
    expect(text).not.toContain('10.0.0.6')
    expect(text.indexOf('10.0.0.1')).toBeLessThan(text.indexOf('10.0.0.3'))
  })

  it('快照过期 + 查询失败: 降级「疑似过期(快照陈旧)」, 不显示确定「已过期」', async () => {
    const row = buildRow('10.0.0.3', 3)
    row.account = {
      ...row.account,
      passwordExpireTime: new Date(Date.now() - 3600_000).toISOString(),
      lastExpireQueryFailed: true,
      lastExpireQueryTime: new Date(Date.now() - 7200_000).toISOString()
    }
    const wrapper = await mountView([row])
    const texts = wrapper.findAll('.el-tag').map((t) => t.text())
    expect(texts).toContain('疑似过期(快照陈旧)')
    expect(texts).not.toContain('已过期')
    expect(texts).toContain('查询失败')
  })

  it('页级 orphanServices 展开提示账号已删除的服务数', async () => {
    const wrapper = await mountView([
      buildRow('10.0.0.1', 1, {
        orphanServices: [{
          id: 'p-1', name: 'orphan-app', businessState: 'STOPPED',
          hostIp: '10.0.0.9', username: null, accountDeleted: true
        }]
      })
    ])
    expect(wrapper.text()).toContain('1 个服务引用了已删除的账号')
  })

  it('引用服务列为「活跃数 / 全部数」', async () => {
    const wrapper = await mountView([buildRow('10.0.0.1', 1)])
    expect(wrapper.text()).toContain('3 / 3')
  })
})

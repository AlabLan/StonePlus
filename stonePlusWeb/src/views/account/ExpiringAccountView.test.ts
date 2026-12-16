import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus from 'element-plus'
import ExpiringAccountView from './ExpiringAccountView.vue'
import { pageExpiringAccounts, type AccountDetailVO } from '@/api/account'
import type { PageResult } from '@/types/api'

vi.mock('@/api/account', () => ({
  pageExpiringAccounts: vi.fn(),
  resetExpiryBatch: vi.fn()
}))

const pageExpiringMock = vi.mocked(pageExpiringAccounts)

function pageResult<T>(total: number, records: T[] = []): PageResult<T> {
  return { total, current: 1, size: 10, pages: total ? 1 : 0, records }
}

/** 相对时间构造, 避免用例被真实日期钉死 */
const pastIso = (hoursAgo: number) => new Date(Date.now() - hoursAgo * 3600_000).toISOString()
const futureIso = (hoursLater: number) => new Date(Date.now() + hoursLater * 3600_000).toISOString()

function buildRow(overrides: Partial<AccountDetailVO>): AccountDetailVO {
  return {
    id: 'a-1',
    username: 'app',
    accountType: 'NORMAL',
    passwordExpireTime: futureIso(90),
    passwordExpirePending: false,
    ...overrides
  } as unknown as AccountDetailVO
}

async function mountView(rows: AccountDetailVO[]) {
  pageExpiringMock.mockResolvedValue(pageResult(rows.length, rows))
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: ExpiringAccountView },
      { path: '/account/detail/:id', component: { template: '<div>detail</div>' } }
    ]
  })
  await router.push('/')
  await router.isReady()
  setActivePinia(createPinia())
  const wrapper = mount(ExpiringAccountView, { global: { plugins: [router, ElementPlus] } })
  await flushPromises()
  return wrapper
}

function tagTexts(wrapper: Awaited<ReturnType<typeof mountView>>): string[] {
  return wrapper.findAll('.el-tag').map((t) => t.text())
}

describe('ExpiringAccountView 密码过期时间列 tag 分层 (实测层 vs 快照层)', () => {
  beforeEach(() => {
    pageExpiringMock.mockReset()
  })

  it('主机实测 (PASSWORD_EXPIRED): 结果「失败」+ 中文分类「密码过期」两段式, 与快照列并存不替代', async () => {
    const row = buildRow({
      lastCheckResult: 'FAILED',
      lastCheckCategory: 'PASSWORD_EXPIRED',
      lastCheckTime: pastIso(2)
    })
    const wrapper = await mountView([row])

    const texts = tagTexts(wrapper)
    expect(texts).toContain('失败')
    expect(texts).toContain('密码过期')
    expect(texts).not.toContain('PASSWORD_EXPIRED')
    // 与账号清单页同口径: StatusTag 走 light, 结果 danger / 分类 warning
    const failTag = wrapper.findAll('.el-tag').find((t) => t.text() === '失败')!
    const categoryTag = wrapper.findAll('.el-tag').find((t) => t.text() === '密码过期')!
    expect(failTag.classes()).toContain('el-tag--danger')
    expect(categoryTag.classes()).toContain('el-tag--warning')
    // 分列后两列各自独立: 快照列照常给 "N 天后", 实测列给两段式 —— 矛盾并排 = 快照已过时的证据
    const daysTag = wrapper.findAll('.el-tag').find((t) => t.text().endsWith('天后'))
    expect(daysTag).toBeDefined()
    expect((failTag.element as HTMLElement).closest('td'))
      .not.toBe((daysTag!.element as HTMLElement).closest('td'))
  })

  it('快照已过期 (无实测信号): 空心「已过期」, 不用深色', async () => {
    const row = buildRow({ passwordExpireTime: pastIso(24) })
    const wrapper = await mountView([row])

    const tag = wrapper.findAll('.el-tag').find((t) => t.text() === '已过期')
    expect(tag).toBeDefined()
    expect(tag!.classes()).toContain('el-tag--plain')
    expect(tag!.classes()).not.toContain('el-tag--dark')
  })

  it('快照未过期: 「N 天后」空心 tag', async () => {
    const wrapper = await mountView([buildRow({})])
    expect(tagTexts(wrapper).some((t) => t.endsWith('天后'))).toBe(true)
  })

  it('快照过期 + AUTH_FAIL(改密): 降级「疑似过期(快照陈旧)」，不显示确定「已过期」', async () => {
    const wrapper = await mountView([buildRow({
      passwordExpireTime: pastIso(24),
      lastCheckResult: 'FAILED',
      lastCheckCategory: 'AUTH_FAIL',
      lastCheckTime: pastIso(2)
    })])
    const texts = tagTexts(wrapper)
    expect(texts).toContain('疑似过期(快照陈旧)')
    expect(texts).not.toContain('已过期')
    // 内联可信度仍在; 实测层照样给密码错误
    expect(texts).toContain('密码错误')
  })

  it('快照过期 + 查询失败: 降级「疑似过期(快照陈旧)」', async () => {
    const wrapper = await mountView([buildRow({
      passwordExpireTime: pastIso(24),
      lastExpireQueryFailed: true,
      lastExpireQueryTime: pastIso(5)
    })])
    const texts = tagTexts(wrapper)
    expect(texts).toContain('疑似过期(快照陈旧)')
    expect(texts).not.toContain('已过期')
    expect(texts).toContain('查询失败')
  })

  it('快照过期 + PASSWORD_EXPIRED(真实过期): 保持「已过期」，不降级', async () => {
    const wrapper = await mountView([buildRow({
      passwordExpireTime: pastIso(24),
      lastCheckResult: 'FAILED',
      lastCheckCategory: 'PASSWORD_EXPIRED',
      lastCheckTime: pastIso(2)
    })])
    const texts = tagTexts(wrapper)
    expect(texts).toContain('已过期')
    expect(texts).not.toContain('疑似过期(快照陈旧)')
  })

  it('存密失效 (AUTH_FAIL): 「失败」+ 中文「密码错误」两段式, 不显示英文原始串, 与快照 tag 并存', async () => {
    const wrapper = await mountView([
      buildRow({ lastCheckResult: 'FAILED', lastCheckCategory: 'AUTH_FAIL', lastCheckTime: pastIso(1) })
    ])

    const texts = tagTexts(wrapper)
    expect(texts).toContain('失败')
    expect(texts).toContain('密码错误')
    expect(texts).not.toContain('AUTH_FAIL')
    expect(texts.some((t) => t.endsWith('天后'))).toBe(true)
  })

  it('最近一次过期查询失败: 「查询失败」空心 tag', async () => {
    const wrapper = await mountView([
      buildRow({ lastExpireQueryFailed: true, lastExpireQueryTime: pastIso(5) })
    ])
    expect(tagTexts(wrapper)).toContain('查询失败')
  })

  it('待同步 tag 保持现状', async () => {
    const wrapper = await mountView([buildRow({ passwordExpirePending: true })])
    expect(tagTexts(wrapper)).toContain('待同步')
  })

  it('最近校验成功 (SUCCESS): 结果「成功」单 tag, 无分类标签, 与快照 tag 并存', async () => {
    const wrapper = await mountView([
      buildRow({ lastCheckResult: 'SUCCESS', lastCheckTime: pastIso(1) })
    ])
    const texts = tagTexts(wrapper)
    expect(texts).toContain('成功')
    expect(texts).not.toContain('失败')
    expect(texts.some((t) => t.endsWith('天后'))).toBe(true)
  })

  it('未校验 (无 lastCheckTime): 灰字「未校验」, 不出现任何校验标签', async () => {
    const wrapper = await mountView([buildRow({})])
    expect(wrapper.text()).toContain('未校验')
    const texts = tagTexts(wrapper)
    expect(texts).not.toContain('成功')
    expect(texts).not.toContain('失败')
  })
})

import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import AccountCheckStatus from './AccountCheckStatus.vue'
import type { AccountDetailVO } from '@/api/account'

/**
 * 四页（账号清单 / 账号详情 / 临期账号 / 服务引用账号）共用的校验状态渲染口径。
 * 锁定两段式（结果 + 中文分类）、未校验灰字、不使用英文原始枚举串。
 */
function buildAccount(overrides: Partial<AccountDetailVO>): AccountDetailVO {
  return { id: 'a-1', ...overrides } as AccountDetailVO
}

function render(account: AccountDetailVO) {
  return mount(AccountCheckStatus, {
    props: { account },
    global: { plugins: [ElementPlus] }
  })
}

function tags(wrapper: ReturnType<typeof render>): { text: string; classes: string[] }[] {
  return wrapper.findAll('.el-tag').map((t) => ({ text: t.text(), classes: t.classes() }))
}

describe('AccountCheckStatus — 四页统一校验状态口径', () => {
  it('未校验（无 lastCheckTime）：灰字「未校验」，无标签，不伪装成正常', () => {
    const w = render(buildAccount({ lastCheckResult: undefined }))
    expect(w.text()).toContain('未校验')
    expect(tags(w)).toHaveLength(0)
  })

  it('成功：仅「成功」标签（success light），无分类标签', () => {
    const w = render(buildAccount({ lastCheckTime: '2026-07-19T03:00:00Z', lastCheckResult: 'SUCCESS' }))
    const list = tags(w)
    expect(list.map((t) => t.text)).toEqual(['成功'])
    expect(list[0].classes).toContain('el-tag--success')
    expect(list[0].classes).not.toContain('el-tag--dark')
  })

  it('失败 + AUTH_FAIL：「失败」+「密码错误」两段式，绝不显示 AUTH_FAIL 原始串', () => {
    const w = render(buildAccount({
      lastCheckTime: '2026-07-19T03:00:00Z',
      lastCheckResult: 'FAILED',
      lastCheckCategory: 'AUTH_FAIL'
    }))
    const list = tags(w)
    expect(list.map((t) => t.text)).toEqual(['失败', '密码错误'])
    expect(list[0].classes).toContain('el-tag--danger')
    expect(w.text()).not.toContain('AUTH_FAIL')
  })

  it('失败 + PASSWORD_EXPIRED：结果 danger + 分类 warning，中文映射', () => {
    const w = render(buildAccount({
      lastCheckTime: '2026-07-19T03:00:00Z',
      lastCheckResult: 'FAILED',
      lastCheckCategory: 'PASSWORD_EXPIRED'
    }))
    const list = tags(w)
    expect(list.map((t) => t.text)).toEqual(['失败', '密码过期'])
    expect(list[1].classes).toContain('el-tag--warning')
    expect(w.text()).not.toContain('PASSWORD_EXPIRED')
  })

  it('失败 + 其他分类（NETWORK_ERROR）：同样走中文映射', () => {
    const w = render(buildAccount({
      lastCheckTime: '2026-07-19T03:00:00Z',
      lastCheckResult: 'FAILED',
      lastCheckCategory: 'NETWORK_ERROR'
    }))
    expect(tags(w).map((t) => t.text)).toEqual(['失败', '网络错误'])
  })

  it('account 为空对象 safe：灰字未校验，不抛异常', () => {
    const w = render({} as AccountDetailVO)
    expect(w.text()).toContain('未校验')
  })
})

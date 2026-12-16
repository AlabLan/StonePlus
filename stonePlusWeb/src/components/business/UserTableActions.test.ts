import { describe, expect, it } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import UserTableActions from './UserTableActions.vue'
import type { UserVO } from '@/api/admin'

function makeUser(overrides: Partial<UserVO> = {}): UserVO {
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

async function mountActions(user: UserVO, currentUserId = 'u-other') {
  const wrapper = mount(UserTableActions, {
    props: { user, currentUserId },
    global: { plugins: [ElementPlus] }
  })
  await flushPromises()
  return wrapper
}

async function dropdownItems(w: VueWrapper) {
  await w.find('[aria-label="更多操作"]').trigger('click')
  await flushPromises()
  return Array.from(document.body.querySelectorAll('.el-dropdown-menu__item')) as HTMLElement[]
}

describe('UserTableActions — 结构', () => {
  it('ACTIVE 用户渲染「详情」+「更多 ▾」按钮', async () => {
    const w = await mountActions(makeUser())
    expect(w.text()).toContain('详情')
    expect(w.find('[aria-label="更多操作"]').exists()).toBe(true)
  })

  it('PENDING_APPROVAL 用户首要动作是「审批」(非「详情」)', async () => {
    const w = await mountActions(makeUser({ status: 'PENDING_APPROVAL' }))
    expect(w.text()).toContain('审批')
    expect(w.text()).not.toContain('详情')
  })

  it('点击 trigger 打开 dropdown, 含新 v3 项 (调整角色已退役)', async () => {
    const w = await mountActions(makeUser())
    const items = await dropdownItems(w)
    const labels = Array.from(items).map((el) => (el.textContent ?? '').trim())
    expect(labels).toEqual(
      expect.arrayContaining(['编辑', '分配角色', '查看实际权限', '重置密码'])
    )
    expect(labels).not.toContain('调整角色')
    // 锁定项 label 取决于 status — ACTIVE → 锁定
    expect(labels.some((l) => l.includes('锁定'))).toBe(true)
  })
})

describe('UserTableActions — toggleLabel 按 status 变化', () => {
  it('PENDING_APPROVAL → "拒绝注册"', async () => {
    const w = await mountActions(makeUser({ status: 'PENDING_APPROVAL' }))
    const items = await dropdownItems(w)
    const lockItem = items.find((el) => (el.textContent ?? '').includes('拒绝注册'))
    expect(lockItem).toBeDefined()
  })

  it('LOCKED → "解锁"', async () => {
    const w = await mountActions(makeUser({ status: 'LOCKED' }))
    const items = await dropdownItems(w)
    const lockItem = items.find((el) => (el.textContent ?? '').includes('解锁'))
    expect(lockItem).toBeDefined()
  })
})

describe('UserTableActions — 自杀类禁用 (currentUserId === user.id)', () => {
  it('分配角色 disabled (v3: 自己分配自己角色后端兜底, 前端先行置灰)', async () => {
    const user = makeUser({ id: 'me' })
    const w = await mountActions(user, 'me')
    const items = await dropdownItems(w)
    const roleItem = items.find((el) => (el.textContent ?? '').includes('分配角色'))
    expect(roleItem?.classList.contains('is-disabled')).toBe(true)
  })

  it('锁定 / 解锁 disabled (当前用户锁自己)', async () => {
    const user = makeUser({ id: 'me', status: 'ACTIVE' })
    const w = await mountActions(user, 'me')
    const items = await dropdownItems(w)
    const lockItem = items.find((el) => (el.textContent ?? '').includes('锁定'))
    expect(lockItem?.classList.contains('is-disabled')).toBe(true)
  })

  it('编辑 / 重置密码始终 enabled (改自己允许, 但后端会兜底)', async () => {
    const user = makeUser({ id: 'me' })
    const w = await mountActions(user, 'me')
    const items = await dropdownItems(w)
    const editItem = items.find((el) => (el.textContent ?? '').includes('编辑'))
    const resetItem = items.find((el) => (el.textContent ?? '').includes('重置密码'))
    expect(editItem?.classList.contains('is-disabled')).toBe(false)
    expect(resetItem?.classList.contains('is-disabled')).toBe(false)
  })
})

describe('UserTableActions — 命令发出', () => {
  it('点击「编辑」发 edit 事件', async () => {
    const user = makeUser({ username: 'bob' })
    const w = await mountActions(user)
    const items = await dropdownItems(w)
    items.find((el) => (el.textContent ?? '').includes('编辑'))!.click()
    await flushPromises()
    const events = w.emitted()
    expect(events.edit).toBeTruthy()
    expect((events.edit![0] as UserVO[])[0]!.username).toBe('bob')
  })

  it('点击「分配角色」发 assignRoles 事件', async () => {
    const w = await mountActions(makeUser())
    const items = await dropdownItems(w)
    items.find((el) => (el.textContent ?? '').includes('分配角色'))!.click()
    await flushPromises()
    expect(w.emitted().assignRoles).toBeTruthy()
  })

  it('点击「查看实际权限」发 viewPerms 事件', async () => {
    const w = await mountActions(makeUser())
    const items = await dropdownItems(w)
    items.find((el) => (el.textContent ?? '').includes('查看实际权限'))!.click()
    await flushPromises()
    expect(w.emitted().viewPerms).toBeTruthy()
  })

  it('点击「重置密码」发 resetPassword 事件', async () => {
    const w = await mountActions(makeUser())
    const items = await dropdownItems(w)
    items.find((el) => (el.textContent ?? '').includes('重置密码'))!.click()
    await flushPromises()
    expect(w.emitted().resetPassword).toBeTruthy()
  })

  it('点击「锁定」(ACTIVE 状态) 发 toggleLock 事件', async () => {
    const w = await mountActions(makeUser({ status: 'ACTIVE' }))
    const items = await dropdownItems(w)
    items.find((el) => (el.textContent ?? '').includes('锁定'))!.click()
    await flushPromises()
    expect(w.emitted().toggleLock).toBeTruthy()
  })

  it('点击「审批」(PENDING_APPROVAL 首要动作) 发 approve 事件', async () => {
    const user = makeUser({ username: 'pending-bob', status: 'PENDING_APPROVAL' })
    const w = await mountActions(user)
    const approveBtn = w.findAll('button').find((b) => b.text().includes('审批'))
    expect(approveBtn).toBeDefined()
    await approveBtn!.trigger('click')
    await flushPromises()
    const events = w.emitted()
    expect(events.approve).toBeTruthy()
    expect((events.approve![0] as UserVO[])[0]!.username).toBe('pending-bob')
  })
})

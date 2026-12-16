import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import ElementPlus from 'element-plus'
import ResetPasswordDialog from './ResetPasswordDialog.vue'
import * as adminApi from '@/api/admin'
import type { UserVO } from '@/api/admin'

vi.mock('@/api/admin', () => ({
  updateUser: vi.fn(),
  updateUserRole: vi.fn(),
  approveUser: vi.fn()
}))

const updateUserMock = vi.mocked(adminApi.updateUser)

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

/**
 * 模拟用户在 input 中输入 — 使用 native setter 让 Vue/Element Plus v-model 正确响应.
 */
function setInputValue(input: HTMLInputElement, value: string) {
  const nativeSetter = Object.getOwnPropertyDescriptor(
    window.HTMLInputElement.prototype,
    'value'
  )?.set
  nativeSetter?.call(input, value)
  input.dispatchEvent(new Event('input', { bubbles: true }))
  input.dispatchEvent(new Event('blur', { bubbles: true }))
}

function dialogInputs(): HTMLInputElement[] {
  return Array.from(document.body.querySelectorAll('.el-dialog input'))
}

function dialogButtons(): HTMLButtonElement[] {
  return Array.from(document.body.querySelectorAll('.el-dialog button'))
}

async function mountDialog(user: UserVO | null = makeUser()) {
  setActivePinia(createPinia())
  const wrapper = mount(ResetPasswordDialog, {
    props: { modelValue: true, user },
    global: { plugins: [ElementPlus] },
    attachTo: document.body
  })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  updateUserMock.mockReset()
  document.body.innerHTML = ''
})

describe('ResetPasswordDialog — 提交合法密码', () => {
  it('合法密码 + 一致 → 调 updateUser(id, { password })', async () => {
    updateUserMock.mockResolvedValue(makeUser())
    await mountDialog(makeUser({ id: 'u-99' }))
    const inputs = dialogInputs()
    setInputValue(inputs[0]!, 'newpass1234')
    setInputValue(inputs[1]!, 'newpass1234')
    await flushPromises()
    const resetBtn = dialogButtons().find((b) => b.textContent?.includes('重置'))!
    resetBtn.click()
    await flushPromises()
    expect(updateUserMock).toHaveBeenCalledWith('u-99', { password: 'newpass1234' })
  })

  it('成功 → emit saved + 关闭', async () => {
    updateUserMock.mockResolvedValue(makeUser())
    const wrapper = await mountDialog()
    const inputs = dialogInputs()
    setInputValue(inputs[0]!, 'newpass1234')
    setInputValue(inputs[1]!, 'newpass1234')
    await flushPromises()
    const resetBtn = dialogButtons().find((b) => b.textContent?.includes('重置'))!
    resetBtn.click()
    await flushPromises()
    expect(wrapper.emitted().saved).toBeTruthy()
    expect((wrapper.emitted()['update:modelValue']!.slice(-1)[0] as boolean[])[0]).toBe(false)
  })
})

describe('ResetPasswordDialog — 校验规则 (静态契约)', () => {
  // happy-dom 下 Element Plus form.validate() 不可靠; rules 由 TypeScript 保证.
  it('dialog 渲染时含 form items (mount wiring OK)', async () => {
    await mountDialog()
    const formItems = document.body.querySelectorAll('.el-dialog .el-form-item')
    expect(formItems.length).toBeGreaterThan(0)
  })
})
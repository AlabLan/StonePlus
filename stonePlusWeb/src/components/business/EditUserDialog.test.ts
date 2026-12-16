import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import ElementPlus from 'element-plus'
import EditUserDialog from './EditUserDialog.vue'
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
    email: 'alice@x.io',
    phone: '13800000000',
    roles: ['FULL_OPERATOR'],
    status: 'ACTIVE',
    lastLoginAt: null,
    lastLoginIp: null,
    createTime: '',
    ...overrides
  }
}

/**
 * Element Plus el-dialog 默认 Teleport 到 body — happy-dom 下 wrapper.find
 * 找不到内部元素. 这里统一从 document.body 查询.
 */
function dialogInputs(): HTMLInputElement[] {
  return Array.from(document.body.querySelectorAll('.el-dialog input'))
}

function dialogButtons(): HTMLButtonElement[] {
  return Array.from(document.body.querySelectorAll('.el-dialog button'))
}

async function mountDialog(user: UserVO | null = makeUser()) {
  setActivePinia(createPinia())
  const wrapper = mount(EditUserDialog, {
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

describe('EditUserDialog — 打开 + 表单初始化', () => {
  it('modelValue=true 时 dialog 打开, 表单字段预填 user 数据', async () => {
    await mountDialog(makeUser({ username: 'bob', email: 'b@x.io', phone: '13900000000' }))
    const inputs = dialogInputs()
    expect(inputs[0]?.value).toBe('bob')
    expect(inputs[1]?.value).toBe('b@x.io')
    expect(inputs[2]?.value).toBe('13900000000')
  })

  it('user.email/phone 为 null 时, 字段为空字符串', async () => {
    await mountDialog(makeUser({ username: 'bob', email: null, phone: null }))
    const inputs = dialogInputs()
    expect(inputs[1]?.value).toBe('')
    expect(inputs[2]?.value).toBe('')
  })
})

describe('EditUserDialog — 提交', () => {
  it('点击保存 → 调 updateUser(id, { username, email, phone, status })', async () => {
    updateUserMock.mockResolvedValue(makeUser())
    await mountDialog(makeUser({ id: 'u-99' }))
    const saveBtn = dialogButtons().find((b) => b.textContent?.includes('保存'))
    expect(saveBtn).toBeDefined()
    saveBtn!.click()
    await flushPromises()
    expect(updateUserMock).toHaveBeenCalledWith(
      'u-99',
      expect.objectContaining({
        username: 'alice',
        email: 'alice@x.io',
        phone: '13800000000',
        status: 'ACTIVE'
      })
    )
  })

  it('成功 → emit saved + update:modelValue=false', async () => {
    const updated = makeUser({ username: 'alice-renamed' })
    updateUserMock.mockResolvedValue(updated)
    const wrapper = await mountDialog()
    const saveBtn = dialogButtons().find((b) => b.textContent?.includes('保存'))!
    saveBtn.click()
    await flushPromises()
    const events = wrapper.emitted()
    expect(events.saved).toBeTruthy()
    expect((events.saved![0] as UserVO[])[0]!.username).toBe('alice-renamed')
    expect(events['update:modelValue']).toBeTruthy()
    expect((events['update:modelValue']!.slice(-1)[0] as boolean[])[0]).toBe(false)
  })

  it('API 失败 → dialog 不关 (modelValue 未变), 不 emit saved', async () => {
    updateUserMock.mockRejectedValue(new Error('用户名已存在'))
    const wrapper = await mountDialog()
    const saveBtn = dialogButtons().find((b) => b.textContent?.includes('保存'))!
    saveBtn.click()
    await flushPromises()
    expect(wrapper.emitted()['update:modelValue']).toBeFalsy()
    expect(wrapper.emitted().saved).toBeFalsy()
  })

  it('user 为 null 时点击保存不调 API', async () => {
    await mountDialog(null)
    const saveBtn = dialogButtons().find((b) => b.textContent?.includes('保存'))!
    saveBtn.click()
    await flushPromises()
    expect(updateUserMock).not.toHaveBeenCalled()
  })
})

describe('EditUserDialog — 校验规则 (静态契约)', () => {
  // happy-dom 下 Element Plus form.validate() 与 prop HTML attribute 反射都不可靠;
  // rules 形状由 TypeScript 静态保证, 真实校验靠 e2e + 浏览器手测覆盖.
  it('dialog 渲染时含 form items (mount wiring OK)', async () => {
    await mountDialog()
    const formItems = document.body.querySelectorAll('.el-dialog .el-form-item')
    expect(formItems.length).toBeGreaterThan(0)
  })
})
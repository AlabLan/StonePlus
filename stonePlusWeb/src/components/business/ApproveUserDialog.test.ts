import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import ElementPlus from 'element-plus'
import ApproveUserDialog from './ApproveUserDialog.vue'
import * as adminApi from '@/api/admin'
import * as permApi from '@/api/permission'
import type { RoleVO } from '@/api/permission'

vi.mock('@/api/admin', () => ({
  approveUser: vi.fn()
}))
vi.mock('@/api/permission', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/api/permission')>()),
  listRoles: vi.fn()
}))

const approveUserMock = vi.mocked(adminApi.approveUser)
const listRolesMock = vi.mocked(permApi.listRoles)

const ROLE_OPTIONS: RoleVO[] = [
  { id: 'r-0', code: 'ADMIN', name: '超管', description: '', builtin: true, status: 1, createTime: '' },
  { id: 'r-1', code: 'FULL_OPERATOR', name: '全岗位操作员', description: '8 岗位并集', builtin: true, status: 1, createTime: '' },
  { id: 'r-2', code: 'OPS_READONLY', name: '只读运维', description: '', builtin: true, status: 1, createTime: '' },
  { id: 'r-3', code: 'MY_CUSTOM', name: '我的自定义', description: '', builtin: false, status: 1, createTime: '' }
]

function makeUser() {
  return {
    id: 'u-99',
    username: 'pend-guy',
    email: 'p@x.io',
    phone: null,
    roles: [],
    status: 'PENDING_APPROVAL' as const,
    lastLoginAt: null,
    lastLoginIp: null,
    createTime: ''
  }
}

async function mountDialog() {
  setActivePinia(createPinia())
  const wrapper = mount(ApproveUserDialog, {
    props: { modelValue: true, user: makeUser() },
    global: { plugins: [ElementPlus] },
    attachTo: document.body
  })
  await flushPromises()
  return wrapper
}

function submitButton(): HTMLButtonElement {
  return Array.from(document.body.querySelectorAll('.el-dialog button')).find(
    (b) => (b as HTMLElement).textContent?.includes('通过')
  ) as HTMLButtonElement
}

async function openSelectAndPick(labelIncludes: string) {
  const options = Array.from(
    document.body.querySelectorAll('.el-select-dropdown__item')
  ) as HTMLElement[]
  const opt = options.find((el) => (el.textContent ?? '').includes(labelIncludes))
  expect(opt).toBeDefined()
  opt!.click()
  await flushPromises()
}

beforeEach(() => {
  approveUserMock.mockReset()
  listRolesMock.mockReset()
  listRolesMock.mockResolvedValue(ROLE_OPTIONS)
  document.body.innerHTML = ''
})

describe('ApproveUserDialog — v3 角色多选', () => {
  it('打开时从 /admin/permission/roles 拉角色清单', async () => {
    await mountDialog()
    expect(listRolesMock).toHaveBeenCalled()
  })

  it('ADMIN 选项置灰 (不可通过审批分配, 40_021 前端先行)', async () => {
    const w = await mountDialog()
    await w.find('.el-select').trigger('click')
    await flushPromises()
    const options = Array.from(
      document.body.querySelectorAll('.el-select-dropdown__item')
    ) as HTMLElement[]
    const adminOpt = options.find((el) => (el.textContent ?? '').includes('超管 (ADMIN)'))
    expect(adminOpt).toBeDefined()
    expect(adminOpt!.classList.contains('is-disabled')).toBe(true)
  })

  it('默认空数组提交 — v3 允许零权限 ACTIVE', async () => {
    approveUserMock.mockResolvedValue({ ...makeUser(), status: 'ACTIVE' })
    const w = await mountDialog()
    submitButton().click()
    await flushPromises()
    expect(approveUserMock).toHaveBeenCalledWith('u-99', { roles: [] })
    expect(w.emitted().saved).toBeTruthy()
  })

  it('选择两个角色后提交带 roles 数组', async () => {
    approveUserMock.mockResolvedValue({
      ...makeUser(),
      status: 'ACTIVE',
      roles: ['FULL_OPERATOR', 'MY_CUSTOM']
    })
    const w = await mountDialog()
    await w.find('.el-select').trigger('click')
    await flushPromises()
    await openSelectAndPick('全岗位操作员 (FULL_OPERATOR)')
    await openSelectAndPick('我的自定义 (MY_CUSTOM)')
    submitButton().click()
    await flushPromises()
    expect(approveUserMock).toHaveBeenCalledWith('u-99', {
      roles: expect.arrayContaining(['FULL_OPERATOR', 'MY_CUSTOM'])
    })
    expect((approveUserMock.mock.calls[0]![1] as { roles: string[] }).roles).toHaveLength(2)
  })

  it('角色清单加载失败 → 展示错误 alert + 提交禁用', async () => {
    listRolesMock.mockRejectedValue(new Error('boom'))
    const w = await mountDialog()
    await flushPromises()
    expect(w.text()).toContain('boom')
    expect(submitButton().disabled).toBe(true)
  })
})

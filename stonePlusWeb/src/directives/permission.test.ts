import { beforeEach, describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { createPinia, setActivePinia } from 'pinia'

import { checkPermission, vPermission } from './permission'
import { useAuthStore } from '@/stores/auth'
import type { AuthUser } from '@/api/auth'

function makeUser(overrides: Partial<AuthUser> = {}): AuthUser {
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

const Probe = defineComponent({
  template: `
    <div>
      <button id="p-view" v-permission="'account:password:view'">看明文密码</button>
      <button id="p-any" v-permission:any="['account:export', 'account:password:view']">高敏导出</button>
      <button id="p-array-single" v-permission="['host:view']">数组不带 any</button>
      <button id="plain">总是可见</button>
    </div>
  `
})

function mountProbe(perms: string[]) {
  const pinia = createPinia()
  setActivePinia(pinia)
  const auth = useAuthStore()
  auth.setAuth('tok', makeUser(), perms)
  return mount(Probe, { global: { plugins: [pinia], directives: { permission: vPermission } } })
}

describe('v-permission 指令 — 挂载期移除', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
  })

  it('持有权限点 → 元素保留; 未持有 → 元素被移除', () => {
    const w = mountProbe(['account:password:view'])
    expect(w.find('#p-view').exists()).toBe(true)
    expect(w.find('#plain').exists()).toBe(true)

    const w2 = mountProbe(['host:view'])
    expect(w2.find('#p-view').exists()).toBe(false)
    expect(w2.find('#plain').exists()).toBe(true)
  })

  it('any 模式 — 命中任一即保留, 全部未命中则移除', () => {
    expect(mountProbe(['account:export']).find('#p-any').exists()).toBe(true)
    expect(mountProbe(['account:password:view']).find('#p-any').exists()).toBe(true)
    expect(mountProbe(['host:view']).find('#p-any').exists()).toBe(false)
    expect(mountProbe([]).find('#p-any').exists()).toBe(false)
  })

  it('无 any 参数时数组值不视为单权限点 → 移除 (用法约束)', () => {
    expect(mountProbe(['host:view']).find('#p-array-single').exists()).toBe(false)
  })
})

describe('checkPermission — 纯函数', () => {
  const has = (perm: string) => ['a:b', 'c:d'].includes(perm)

  it('单编码: 持有一次通过; 空值/非字符串 false', () => {
    expect(checkPermission({ value: 'a:b' }, has)).toBe(true)
    expect(checkPermission({ value: 'x:y' }, has)).toBe(false)
    expect(checkPermission({ value: '' }, has)).toBe(false)
    expect(checkPermission({ value: [] }, has)).toBe(false)
  })

  it('any: 数组任一命中; 单字符串也支持', () => {
    expect(checkPermission({ value: ['x:y', 'c:d'], arg: 'any' }, has)).toBe(true)
    expect(checkPermission({ value: ['x:y', 'z:w'], arg: 'any' }, has)).toBe(false)
    expect(checkPermission({ value: 'a:b', arg: 'any' }, has)).toBe(true)
    expect(checkPermission({ value: [], arg: 'any' }, has)).toBe(false)
  })
})

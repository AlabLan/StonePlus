import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import UserAvatar from './UserAvatar.vue'

describe('UserAvatar — 颜色哈希 + 首字母', () => {
  it('用 username 第一字符作为内容 (英文取大写)', () => {
    const w = mount(UserAvatar, { props: { username: 'alice' } })
    expect(w.text()).toBe('A')
  })

  it('中文用户名取第一个字符', () => {
    const w = mount(UserAvatar, { props: { username: '张三' } })
    expect(w.text()).toBe('张')
  })

  it('空 username 显示占位字符', () => {
    const w = mount(UserAvatar, { props: { username: '' } })
    expect(w.text()).toBe('?')
  })

  it('同一 username 总是生成同一背景色 (确定性哈希)', () => {
    const w1 = mount(UserAvatar, { props: { username: 'alice' } })
    const w2 = mount(UserAvatar, { props: { username: 'alice' } })
    const bg1 = w1.find('.user-avatar').attributes('style')
    const bg2 = w2.find('.user-avatar').attributes('style')
    expect(bg1).toBe(bg2)
    expect(bg1).toMatch(/background-color:/)
  })

  it('不同 username 大概率生成不同颜色', () => {
    const colors = new Set<string>()
    for (const name of ['alice', 'bob', 'carol', 'dave', 'eve']) {
      const w = mount(UserAvatar, { props: { username: name } })
      const style = w.find('.user-avatar').attributes('style') ?? ''
      const match = style.match(/background-color:\s*([^;]+)/)
      if (match) colors.add(match[1])
    }
    expect(colors.size).toBeGreaterThan(1)
  })

  it('默认 size = 32', () => {
    const w = mount(UserAvatar, { props: { username: 'alice' } })
    expect(w.find('.user-avatar').attributes('style')).toMatch(/width:\s*32px/)
  })

  it('自定义 size 应用到 width / height', () => {
    const w = mount(UserAvatar, { props: { username: 'alice', size: 48 } })
    expect(w.find('.user-avatar').attributes('style')).toMatch(/width:\s*48px/)
    expect(w.find('.user-avatar').attributes('style')).toMatch(/height:\s*48px/)
  })
})
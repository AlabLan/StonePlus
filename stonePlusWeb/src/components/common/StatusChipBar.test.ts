import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import StatusChipBar from './StatusChipBar.vue'

const META = {
  READY: { label: '待绑定', tagType: 'warning' },
  UNTRACKED: { label: '追踪丢失', tagType: 'danger' },
  ACTIVE: { label: '运行中', tagType: 'success' },
  STOPPED: { label: '已停止', tagType: 'info' }
}

const COUNTS = { READY: 4, UNTRACKED: 2, ACTIVE: 31, STOPPED: 12 }

describe('StatusChipBar 状态统计条', () => {
  it('按 meta 键序渲染「全部」+ 各状态 chip, 数量正确', () => {
    const wrapper = mount(StatusChipBar, {
      props: { meta: META, counts: COUNTS, modelValue: '' }
    })
    const chips = wrapper.findAll('.chip')
    expect(chips).toHaveLength(5) // 全部 + 4 状态
    expect(chips[0].text()).toContain('全部')
    expect(chips[0].text()).toContain('49') // 4+2+31+12
    expect(chips[1].text()).toContain('待绑定')
    expect(chips[1].text()).toContain('4')
    expect(chips[3].text()).toContain('运行中')
  })

  it('counts=null 加载中: 数量位显示 -, 不隐藏', () => {
    const wrapper = mount(StatusChipBar, {
      props: { meta: META, counts: null, modelValue: '' }
    })
    expect(wrapper.find('.status-chip-bar').exists()).toBe(true)
    expect(wrapper.findAll('.chip__count').every((c) => c.text() === '-')).toBe(true)
  })

  it('总数 = 0: 整条隐藏 (列表空态承担引导)', () => {
    const wrapper = mount(StatusChipBar, {
      props: {
        meta: META,
        counts: { READY: 0, UNTRACKED: 0, ACTIVE: 0, STOPPED: 0 },
        modelValue: ''
      }
    })
    expect(wrapper.find('.status-chip-bar').exists()).toBe(false)
  })

  it('点击 chip → emit 该状态 key; 再点已选 → emit 空串回「全部」', async () => {
    const wrapper = mount(StatusChipBar, {
      props: { meta: META, counts: COUNTS, modelValue: '' }
    })
    await wrapper.findAll('.chip')[1].trigger('click') // 待绑定
    expect(wrapper.emitted('update:modelValue')?.[0]).toEqual(['READY'])

    await wrapper.setProps({ modelValue: 'READY' })
    await wrapper.findAll('.chip')[1].trigger('click')
    expect(wrapper.emitted('update:modelValue')?.[1]).toEqual([''])
  })

  it('点「全部」→ emit 空串', async () => {
    const wrapper = mount(StatusChipBar, {
      props: { meta: META, counts: COUNTS, modelValue: 'READY' }
    })
    await wrapper.findAll('.chip')[0].trigger('click')
    expect(wrapper.emitted('update:modelValue')?.[0]).toEqual([''])
  })

  it('选中态 class 跟随 modelValue; 数量 0 的 chip 带 is-zero 弱化', () => {
    const wrapper = mount(StatusChipBar, {
      props: { meta: META, counts: { ...COUNTS, STOPPED: 0 }, modelValue: 'ACTIVE' }
    })
    const chips = wrapper.findAll('.chip')
    expect(chips[3].classes()).toContain('is-active') // 运行中
    expect(chips[0].classes()).not.toContain('is-active')
    expect(chips[4].classes()).toContain('is-zero') // 已停止 = 0
    expect(chips[4].classes()).toContain('chip--info')
  })
})

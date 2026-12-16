import { defineComponent, h, type VNode, type VNodeChild } from 'vue'
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import type { ConditionNode, PolicyLineView } from '@/api/permission'
import { rendererFor, RENDERERS, tokenRowClass } from './policyRenderers'

function line(overrides: Partial<PolicyLineView>): PolicyLineView {
  return {
    sub: 'r:AUDITOR',
    obj: 'account:view',
    rule: 'no_rule',
    eft: 'allow',
    _display: {
      subKind: 'ROLE',
      subName: '审计员',
      objName: '账号查看',
      objWildcard: 'NONE',
      condition: null
    },
    ...overrides
  }
}

const withCondition: ConditionNode = {
  type: 'COMPOSITE',
  logic: 'AND',
  children: [{ type: 'SIMPLE', attr: 'env.hourOfDay', operator: 'GE', value: 9 }]
}

function mountChild(child: VNodeChild) {
  return mount(
    defineComponent({
      setup: () => () => h('div', [child as VNode])
    })
  )
}

describe('policyRenderers — 注册表分发 (SPEC §5)', () => {
  it('四个已知 token 已注册, 未知 token 返回 null (调用方 mono 兜底)', () => {
    expect(Object.keys(RENDERERS).sort()).toEqual(['eft', 'obj', 'rule', 'sub'])
    expect(rendererFor('sub')).toBeTypeOf('function')
    expect(rendererFor('v3')).toBeNull()
  })
})

describe('policyRenderers — rule 渲染器 (SPEC §5)', () => {
  it('no_rule 淡显 "—"', () => {
    const w = mountChild(RENDERERS.rule(line({})))
    expect(w.find('.policy-cell__no-rule').exists()).toBe(true)
    expect(w.text()).toBe('—')
    expect(w.find('.policy-cell__mono').exists()).toBe(false)
  })

  it('Aviator 表达式 → mono 文本, 无 condition 时不出 ABAC chip', () => {
    const w = mountChild(RENDERERS.rule(line({ rule: 'hour>=9' })))
    expect(w.find('.policy-cell__mono').text()).toBe('hour>=9')
    expect(w.find('.policy-cell__cond-chip').exists()).toBe(false)
  })

  it('带 condition → mono + ABAC chip (popover 只读树载体)', () => {
    const w = mountChild(
      RENDERERS.rule(
        line({
          rule: 'evalRule(...)',
          _display: {
            subKind: 'ROLE',
            subName: '审计员',
            objName: '账号查看',
            objWildcard: 'NONE',
            condition: withCondition
          }
        })
      )
    )
    expect(w.find('.policy-cell__mono').text()).toBe('evalRule(...)')
    expect(w.find('.policy-cell__cond-chip').text()).toBe('ABAC')
  })
})

describe('policyRenderers — eft 渲染器与 deny 行强调', () => {
  it('allow → success tag', () => {
    const w = mountChild(RENDERERS.eft(line({ eft: 'allow' })))
    expect(w.find('.el-tag--success').exists()).toBe(true)
  })

  it('deny → danger tag + 行强调 class 命中注册表', () => {
    const w = mountChild(RENDERERS.eft(line({ eft: 'deny' })))
    expect(w.find('.el-tag--danger').exists()).toBe(true)
    expect(tokenRowClass('eft', line({ eft: 'deny' }))).toBe('policy-row--deny')
    expect(tokenRowClass('eft', line({ eft: 'allow' }))).toBe('')
    expect(tokenRowClass('v3', line({}))).toBe('')
  })
})

describe('policyRenderers — sub/obj 富化', () => {
  it('sub: 角色 tag + 角色名 + mono 原值', () => {
    const w = mountChild(RENDERERS.sub(line({})))
    expect(w.text()).toContain('角色')
    expect(w.text()).toContain('审计员')
    expect(w.find('.policy-cell__mono').text()).toBe('r:AUDITOR')
  })

  it('sub: 用户已删 (subName null) → 标"已删除"', () => {
    const w = mountChild(
      RENDERERS.sub(
        line({
          sub: 'u:42',
          _display: {
            subKind: 'USER',
            subName: null,
            objName: null,
            objWildcard: 'NONE',
            condition: null
          }
        })
      )
    )
    expect(w.text()).toContain('用户')
    expect(w.find('.policy-cell__sub-name--deleted').exists()).toBe(true)
  })

  it('obj: 中文名 + 全局通配徽标', () => {
    const w = mountChild(
      RENDERERS.obj(
        line({
          obj: '*',
          _display: {
            subKind: 'ROLE',
            subName: '超管',
            objName: null,
            objWildcard: 'GLOBAL',
            condition: null
          }
        })
      )
    )
    expect(w.find('.policy-cell__mono').text()).toBe('*')
    expect(w.text()).toContain('全局通配')
  })
})

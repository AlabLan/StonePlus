import { describe, expect, it } from 'vitest'
import { diffSummary, normalizeChangeType, roleCodeOf } from './draftDiff'
import type { DraftDiffItem } from '@/api/permission'

const item = (changeType: string, sub = 'r:USER'): DraftDiffItem => ({
  changeType,
  subCode: sub,
  objCode: 'host:view',
  ruleExpr: 'no_rule',
  eft: 'allow'
})

describe('diffSummary', () => {
  it('统计 ADD / REMOVE / MODIFY', () => {
    const s = diffSummary([item('ADD'), item('ADD'), item('REMOVE'), item('MODIFY')])
    expect(s).toEqual({ add: 2, remove: 1, modify: 1, total: 4 })
  })

  it('空列表全 0', () => {
    expect(diffSummary([])).toEqual({ add: 0, remove: 0, modify: 0, total: 0 })
  })

  it('未知 changeType 不计入 (防御枚举扩展)', () => {
    const s = diffSummary([item('ADD'), item('FUTURE_TYPE')])
    expect(s).toEqual({ add: 1, remove: 0, modify: 0, total: 1 })
  })
})

describe('normalizeChangeType / roleCodeOf', () => {
  it('三种合法类型归一, 其余 null', () => {
    expect(normalizeChangeType('ADD')).toBe('ADD')
    expect(normalizeChangeType('REMOVE')).toBe('REMOVE')
    expect(normalizeChangeType('MODIFY')).toBe('MODIFY')
    expect(normalizeChangeType('add')).toBeNull()
    expect(normalizeChangeType(undefined)).toBeNull()
  })

  it('roleCodeOf 剥 r: 前缀, 无前缀原样', () => {
    expect(roleCodeOf('r:POWER_USER')).toBe('POWER_USER')
    expect(roleCodeOf('USER')).toBe('USER')
    expect(roleCodeOf(undefined)).toBe('')
  })
})

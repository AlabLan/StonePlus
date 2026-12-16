import { describe, expect, it } from 'vitest'
import type { PolicyLineView } from '@/api/permission'
import {
  buildPolicyColumns,
  diffKeyOf,
  diffKindOfKey,
  diffRowClass,
  groupColumnOf,
  tokenValueOf
} from './policyColumns'

const line: PolicyLineView = {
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
  }
}

describe('policyColumns — 模型驱动列 (SPEC §5)', () => {
  it('列序 = policyTokens 序', () => {
    const cols = buildPolicyColumns(['sub', 'obj', 'rule', 'eft'])
    expect(cols.map((c) => c.token)).toEqual(['sub', 'obj', 'rule', 'eft'])
  })

  it('已知 token 映射中文副表头', () => {
    const cols = buildPolicyColumns(['sub', 'obj', 'rule', 'eft'])
    expect(cols.map((c) => c.labelZh)).toEqual(['主体', '权限点', '规则', '效果'])
  })

  it('未知 token 降级 mono 兜底: labelZh = token 本身 (模型演进零改动跟随)', () => {
    const cols = buildPolicyColumns(['sub', 'obj', 'v3', 'eft'])
    expect(cols[2]).toMatchObject({ token: 'v3', labelZh: 'v3', groupable: false })
  })

  it('sub 为分组列, 其余不分组', () => {
    const cols = buildPolicyColumns(['sub', 'obj', 'rule', 'eft'])
    expect(groupColumnOf(cols)?.token).toBe('sub')
    expect(cols.filter((c) => !c.groupable)).toHaveLength(3)
  })

  it('tokenValueOf 按 token 名取行原值', () => {
    expect(tokenValueOf(line, 'sub')).toBe('r:AUDITOR')
    expect(tokenValueOf(line, 'eft')).toBe('allow')
    expect(tokenValueOf(line, 'v3')).toBe('')
  })

  it('diffKeyOf = "sub|obj" (policyTokens 前两项 join, 与后端 keyOf 同口径)', () => {
    expect(diffKeyOf(line, ['sub', 'obj', 'rule', 'eft'])).toBe('r:AUDITOR|account:view')
  })
})

describe('policyColumns — diff 染色类映射 (SPEC §5)', () => {
  const diff = {
    added: ['r:A|x'],
    removed: ['r:B|y'],
    modified: ['r:C|z']
  }

  it('键 → ADD/REMOVE/MODIFY 三态', () => {
    expect(diffKindOfKey('r:A|x', diff)).toBe('ADD')
    expect(diffKindOfKey('r:B|y', diff)).toBe('REMOVE')
    expect(diffKindOfKey('r:C|z', diff)).toBe('MODIFY')
  })

  it('未命中键 / diff 为 null → null (无染色)', () => {
    expect(diffKindOfKey('r:D|w', diff)).toBeNull()
    expect(diffKindOfKey('r:A|x', null)).toBeNull()
    expect(diffKindOfKey('r:A|x', undefined)).toBeNull()
  })

  it('三态 → 行 class 映射', () => {
    expect(diffRowClass('ADD')).toBe('policy-row--add')
    expect(diffRowClass('REMOVE')).toBe('policy-row--remove')
    expect(diffRowClass('MODIFY')).toBe('policy-row--modify')
    expect(diffRowClass(null)).toBe('')
  })
})

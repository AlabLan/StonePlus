import { describe, expect, it } from 'vitest'
import type { GLineView, PolicyLineView } from '@/api/permission'
import { buildPolicyText, TEXT_VIEW_FOOTER } from './policyText'

const TOKENS = ['sub', 'obj', 'rule', 'eft']

const line = (sub: string, obj: string, rule = 'no_rule'): PolicyLineView => ({
  sub,
  obj,
  rule,
  eft: 'allow',
  _display: {
    subKind: 'ROLE',
    subName: null,
    objName: null,
    objWildcard: 'NONE',
    condition: null
  }
})

const gLine: GLineView = {
  subject: 'u:3',
  role: 'r:AUDITOR',
  kind: 'USER_BINDING',
  _display: { userName: '张三', subjectName: null, roleName: '审计员' }
}

describe('policyText — 文本视图构建 (SPEC §5 / PV7)', () => {
  it('p 行按 policyTokens 序 join (p, sub, obj, rule, eft)', () => {
    const text = buildPolicyText({
      scopeLabel: '生效',
      policyTokens: TOKENS,
      lines: [line('r:AUDITOR', 'account:view', "hour>=9")],
      g: []
    })
    expect(text).toContain('p, r:AUDITOR, account:view, hour>=9, allow')
  })

  it('列序随 model 演进跟随 (token 序 = join 序)', () => {
    const text = buildPolicyText({
      scopeLabel: '生效',
      policyTokens: ['eft', 'sub'],
      lines: [line('r:A', 'x')],
      g: []
    })
    expect(text).toContain('p, allow, r:A')
  })

  it('g 行分节 join (g, subject, role)', () => {
    const text = buildPolicyText({
      scopeLabel: '生效',
      policyTokens: TOKENS,
      lines: [],
      g: [gLine]
    })
    expect(text).toContain('[g]')
    expect(text).toContain('g, u:3, r:AUDITOR')
  })

  it('g === null (快照口径): 不放 [g] 行, 如实注释占位', () => {
    const text = buildPolicyText({
      scopeLabel: '快照预览',
      policyTokens: TOKENS,
      lines: [],
      g: null
    })
    expect(text).not.toContain('[g]')
    expect(text).toContain('g 不含于本口径')
  })

  it('页脚固定声明「仅供审阅归档，不可回导」', () => {
    const text = buildPolicyText({
      scopeLabel: '差异',
      policyTokens: TOKENS,
      lines: [],
      g: []
    })
    expect(TEXT_VIEW_FOOTER).toBe('仅供审阅归档，不可回导')
    expect(text).toContain(TEXT_VIEW_FOOTER)
  })

  it('头部标注口径与来源 note', () => {
    const text = buildPolicyText({
      scopeLabel: '草稿',
      policyTokens: TOKENS,
      lines: [],
      g: [],
      note: '实时策略视图'
    })
    expect(text).toContain('口径: 草稿 · 实时策略视图')
  })
})

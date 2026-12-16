import type { GLineView, PolicyLineView } from '@/api/permission'
import { tokenValueOf } from './policyColumns'

/**
 * 文本视图构建 (SPEC_POLICY_INSPECTOR §0.3 PV7 / §4.1).
 *
 * <p>单向出口: 由结构化数据按 token 序客户端 join (p 分节 / g 分节),
 * 仅供审阅归档 —— StaticListAdapter 不走 CSV 解析 (逗号切列会撕裂含逗号的
 * Aviator rule), 因此页脚固定声明「不可回导」, 不承诺自己都解析不了的交换格式.
 */

/** 页脚声明 (PV7; 单测锚定). */
export const TEXT_VIEW_FOOTER = '仅供审阅归档，不可回导'

export interface PolicyTextInput {
  /** 口径/来源标签 (如 "生效" / "草稿" / "差异" / "快照预览"). */
  scopeLabel: string
  /** model.policyTokens — 列序 = token 序 (PV3). */
  policyTokens: readonly string[]
  lines: readonly PolicyLineView[]
  /** null = 快照口径 (PV5: g 恒 null, 如实空节). */
  g: readonly GLineView[] | null
  /** 生成时点的额外说明 (快照名 / checksum / 备注, 可空). */
  note?: string | null
}

/** 按 token 序 join 一行: "p, sub原值, obj原值, rule原值, eft原值". */
function joinPolicyLine(line: PolicyLineView, policyTokens: readonly string[]): string {
  return ['p', ...policyTokens.map((t) => tokenValueOf(line, t))].join(', ')
}

/** "g, subject, role". */
function joinGLine(line: GLineView): string {
  return ['g', line.subject, line.role].join(', ')
}

export function buildPolicyText(input: PolicyTextInput): string {
  const header = [
    '# StonePlus Casbin 策略视图 (文本)',
    `# 口径: ${input.scopeLabel}${input.note ? ` · ${input.note}` : ''}`,
    ''
  ]
  const pSection = ['[p]', ...input.lines.map((l) => joinPolicyLine(l, input.policyTokens)), '']
  const gLines = input.g ?? []
  const gSection =
    input.g == null
      ? ['# g 不含于本口径 (快照 g 恒 null — D10: g 直改直生效, 不进快照)', '']
      : ['[g]', ...gLines.map(joinGLine), '']
  const footer = [
    `# ${TEXT_VIEW_FOOTER}`,
    '# 结构化视图是唯一权威; 文本为单向导出拼接, 含逗号的规则表达式无法回导解析',
    ''
  ]
  return [...header, ...pSection, ...gSection, ...footer].join('\n')
}

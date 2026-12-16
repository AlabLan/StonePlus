import type { PolicyDiff, PolicyLineView } from '@/api/permission'

/**
 * policy-view 列定义生成器 (SPEC_POLICY_INSPECTOR §4.2 / PV3).
 *
 * <p>模型 (model.conf policyTokens) 是列定义的唯一真相源:
 * 列序 = token 序, 主表头 = token mono, 副表头 = 中文标签; 未知 token 降级 mono 兜底
 * (模型演进加列时视图零改动自动跟随).
 *
 * <p><b>注意</b>: 本文件与 policyRenderers.ts 是组件族内<b>唯一允许出现
 * sub/obj/rule/eft 字面量</b>的两处 (注册表集中模式), 其余组件一律经
 * 本文件的列定义 / token 访问器间接取值.
 */

export interface PolicyColumnDef {
  /** model.conf token 名 (列主表头). */
  token: string
  /** 中文副表头; 未知 token 兜底 = token 本身. */
  labelZh: string
  /** 分组列标记 ([p] 分区按此列折叠分组; 当前模型 = sub). */
  groupable: boolean
}

/** token → 中文副表头 (已知 token; 未知走兜底). */
const TOKEN_LABELS: Record<string, string> = {
  sub: '主体',
  obj: '权限点',
  rule: '规则',
  eft: '效果'
}

/** 可作分组键的 token 集合 (SPEC §4.2: 按 p.sub 分组折叠). */
const GROUP_TOKENS = new Set(['sub'])

/** 列 = policyTokens.map(token) — 列序严格等于 token 序. */
export function buildPolicyColumns(policyTokens: readonly string[]): PolicyColumnDef[] {
  return policyTokens.map((token) => ({
    token,
    labelZh: TOKEN_LABELS[token] ?? token,
    groupable: GROUP_TOKENS.has(token)
  }))
}

/** 分组列 (找不到 = 不分组, 单列兜底). */
export function groupColumnOf(columns: readonly PolicyColumnDef[]): PolicyColumnDef | null {
  return columns.find((c) => c.groupable) ?? null
}

/** 按 token 名取行原值 (token 键 = casbin 原值照抄; 非字符串/缺失兜底空串). */
export function tokenValueOf(line: PolicyLineView, token: string): string {
  const value = (line as unknown as Record<string, unknown>)[token]
  if (typeof value === 'string') return value
  return value == null ? '' : String(value)
}

/**
 * 行级 diff 键 (PV6, 与后端 keyOf 同口径): "sub|obj" = policyTokens 前两项 join.
 */
export function diffKeyOf(line: PolicyLineView, policyTokens: readonly string[]): string {
  return policyTokens
    .slice(0, 2)
    .map((t) => tokenValueOf(line, t))
    .join('|')
}

// ============== diff 行级三态 (PV6: 后端预计算键集, 前端只染色不重算) ==============

export type DiffRowKind = 'ADD' | 'REMOVE' | 'MODIFY'

/** 键 → 三态 (added 绿 / removed 红 / modified 黄); 未命中 = 无差异. */
export function diffKindOfKey(key: string, diff: PolicyDiff | null | undefined): DiffRowKind | null {
  if (!diff) return null
  if (diff.added?.includes(key)) return 'ADD'
  if (diff.removed?.includes(key)) return 'REMOVE'
  if (diff.modified?.includes(key)) return 'MODIFY'
  return null
}

/** 三态 → 行染色 class (样式定义在 CasbinPolicyView.vue 统一提供). */
const DIFF_ROW_CLASSES: Record<DiffRowKind, string> = {
  ADD: 'policy-row--add',
  REMOVE: 'policy-row--remove',
  MODIFY: 'policy-row--modify'
}

export function diffRowClass(kind: DiffRowKind | null): string {
  return kind ? DIFF_ROW_CLASSES[kind] : ''
}

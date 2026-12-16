import { h, type VNodeChild } from 'vue'
import { ElPopover, ElTag } from 'element-plus'
import ConditionNodeText from './ConditionNodeText.vue'
import type { PolicyLineView } from '@/api/permission'

/**
 * policy-view 单元格渲染器注册表 (SPEC_POLICY_INSPECTOR §4.2 / PV3).
 *
 * <p>token 名 → 渲染函数; 未注册 token 由调用方降级 mono 文本兜底
 * (模型演进零改动跟随). 本文件与 policyColumns.ts 是组件族内<b>唯一允许
 * 出现 sub/obj/rule/eft 字面量</b>的两处.
 *
 * <p>富化取料一律来自 {@code _display} 子对象, token 键永不混入派生数据.
 */

export type PolicyCellRenderer = (line: PolicyLineView) => VNodeChild

function monoSpan(text: string, extraClass = ''): VNodeChild {
  return h('span', { class: ['policy-cell__mono', extraClass].filter(Boolean).join(' ') }, text)
}

// ---- sub: 角色/用户 tag + 富化名 (用户已删 → null 显式标"已删除") ----
function renderSub(line: PolicyLineView): VNodeChild {
  const d = line._display
  const children: VNodeChild[] = [
    h(
      ElTag,
      { size: 'small', effect: 'plain', type: d.subKind === 'USER' ? 'warning' : 'primary' },
      () => (d.subKind === 'USER' ? '用户' : '角色')
    ),
    h(
      'span',
      { class: d.subName == null ? 'policy-cell__sub-name policy-cell__sub-name--deleted' : 'policy-cell__sub-name' },
      d.subName == null ? '已删除' : d.subName
    ),
    monoSpan(line.sub, 'policy-cell__dim')
  ]
  return h('span', { class: 'policy-cell__line' }, children)
}

// ---- obj: 中文名 + mono + 通配徽标 (TAIL 尾部通配 / GLOBAL 全局通配) ----
function renderObj(line: PolicyLineView): VNodeChild {
  const d = line._display
  const children: VNodeChild[] = []
  if (d.objName) children.push(h('span', { class: 'policy-cell__obj-name' }, d.objName))
  children.push(monoSpan(line.obj, d.objName ? 'policy-cell__dim' : ''))
  if (d.objWildcard === 'GLOBAL') {
    children.push(h(ElTag, { size: 'small', type: 'danger', effect: 'plain' }, () => '全局通配'))
  } else if (d.objWildcard === 'TAIL') {
    children.push(h(ElTag, { size: 'small', type: 'warning', effect: 'plain' }, () => '尾部通配'))
  }
  return h('span', { class: 'policy-cell__line' }, children)
}

// ---- rule: no_rule 淡显 / Aviator mono + ConditionNode 只读树 popover ----
function renderRule(line: PolicyLineView): VNodeChild {
  if (!line.rule || line.rule === 'no_rule') {
    return h('span', { class: 'policy-cell__no-rule' }, '—')
  }
  const expr = monoSpan(line.rule)
  const condition = line._display?.condition
  if (!condition) return expr
  return h('span', { class: 'policy-cell__line' }, [
    expr,
    h(
      ElPopover,
      {
        trigger: 'hover',
        width: 440,
        popperClass: 'policy-view__condition-popover'
      },
      {
        reference: () =>
          h(
            'span',
            { class: 'policy-cell__cond-chip' },
            'ABAC'
          ),
        default: () => h(ConditionNodeText, { node: condition })
      }
    )
  ])
}

// ---- eft: allow / deny tag ----
function renderEft(line: PolicyLineView): VNodeChild {
  const deny = line.eft === 'deny'
  return h(
    ElTag,
    { size: 'small', effect: 'plain', type: deny ? 'danger' : 'success' },
    () => line.eft || '—'
  )
}

/** token 名 → 渲染函数 (PV3 注册表分发). */
export const RENDERERS: Record<string, PolicyCellRenderer> = {
  sub: renderSub,
  obj: renderObj,
  rule: renderRule,
  eft: renderEft
}

/** 未注册 token → null (调用方 mono 原文兜底). */
export function rendererFor(token: string): PolicyCellRenderer | null {
  return RENDERERS[token] ?? null
}

// ---- 行强调注册表 (deny 行底色强调; 与单元格渲染分离, 供表格 row-class 消费) ----

type RowRule = (line: PolicyLineView) => string | null

const ROW_RULES: Record<string, RowRule> = {
  eft: (line) => (line.eft === 'deny' ? 'policy-row--deny' : null)
}

/** 本行经由 token 注册表命中的强调 class (无命中 = 空串). */
export function tokenRowClass(token: string, line: PolicyLineView): string {
  return ROW_RULES[token]?.(line) ?? ''
}

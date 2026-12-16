import type { DraftDiffItem } from '@/api/permission'

/**
 * 草稿 diff 展示层纯逻辑 (SPEC_PERMISSION_SYSTEM §5 /draft/diff).
 */

export const DIFF_CHANGE_TYPES = ['ADD', 'REMOVE', 'MODIFY'] as const
export type DiffChangeType = (typeof DIFF_CHANGE_TYPES)[number]

export interface DiffSummary {
  add: number
  remove: number
  modify: number
  total: number
}

/** diff 汇总 (发布确认 / 状态栏徽标共用). */
export function diffSummary(items: readonly DraftDiffItem[]): DiffSummary {
  const summary: DiffSummary = { add: 0, remove: 0, modify: 0, total: 0 }
  for (const item of items) {
    switch (normalizeChangeType(item.changeType)) {
      case 'ADD':
        summary.add++
        break
      case 'REMOVE':
        summary.remove++
        break
      case 'MODIFY':
        summary.modify++
        break
    }
  }
  summary.total = summary.add + summary.remove + summary.modify
  return summary
}

/** 未知 changeType 安全降级 (防御后端枚举扩展). */
export function normalizeChangeType(changeType: string | undefined): DiffChangeType | null {
  if (changeType === 'ADD' || changeType === 'REMOVE' || changeType === 'MODIFY') return changeType
  return null
}

/** 角色码剥 r: 前缀 (diff item 的 subCode 是 r:{code} 主体). */
export function roleCodeOf(subCode: string | undefined): string {
  if (!subCode) return ''
  return subCode.startsWith('r:') ? subCode.slice(2) : subCode
}

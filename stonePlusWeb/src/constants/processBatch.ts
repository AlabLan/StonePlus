import type { ProcessBatchOp } from '@/api/process'
import { PROCESS_BUSINESS_STATE, type ProcessBusinessState } from './enums'

/**
 * 服务批量操作元数据 (2026-10-27) — 操作条 / 已选抽屉 / 确认弹窗共用.
 *
 * <p>
 * <b>候选状态矩阵必须与后端
 * {@code process/ops/ProcessBatchSupport} 冻结矩阵逐字一致</b>
 * (后端为单一真相源 — 提交侧/执行侧都会再校验; 本表只影响
 * "操作条计数 / 列表预筛 / 勾选可用性", 不一致最多造成提交时 skipped).
 * <ul>
 *     <li>bind: DRAFT/READY/UNTRACKED (FAILED 排除 — 批量自动强绑可能掩盖真实故障)</li>
 *     <li>start: DRAFT/STOPPED/FAILED/UNTRACKED (均需包含特征)</li>
 *     <li>stop: 仅 ACTIVE</li>
 *     <li>restart: ACTIVE/READY/STOPPED/FAILED</li>
 * </ul>
 * <b>单批上限 100</b> 与后端 {@code stone-plus.process.batch-max-items} 对齐.
 */

/** 单批上限 (与后端 batch-max-items 默认值一致) */
export const PROCESS_BATCH_MAX_ITEMS = 100

/** 批量停止观察档位 (0/20 两档, 默认不观察 — 2026-10-26 产品决策, 冻结决策 #4) */
export const PROCESS_BATCH_OBSERVE_SECONDS_DEFAULT = 0
export const PROCESS_BATCH_OBSERVE_SECONDS_OBSERVE = 20

export interface ProcessBatchOpMeta {
  key: ProcessBatchOp
  /** 操作条 / 按钮文案 */
  label: string
  /** 确认弹窗标题动词 (提交批量X) */
  actionLabel: string
  /** 候选业务态 (与后端冻结矩阵一致) */
  candidateStates: ProcessBusinessState[]
  /** 是否要求包含特征非空 (bind/start; 无特征草稿在表格里禁选) */
  requirePatterns: boolean
  /** chip 语义色 (StatusTag tagType 语言) */
  tagType: 'primary' | 'success' | 'warning' | 'info'
  /** 操作条悬停说明 (候选态白话) */
  help: string
}

export const PROCESS_BATCH_OP_META: Record<ProcessBatchOp, ProcessBatchOpMeta> = {
  bind: {
    key: 'bind',
    label: '自动绑定',
    actionLabel: '自动绑定',
    candidateStates: [
      PROCESS_BUSINESS_STATE.DRAFT,
      PROCESS_BUSINESS_STATE.READY,
      PROCESS_BUSINESS_STATE.UNTRACKED
    ],
    requirePatterns: true,
    tagType: 'primary',
    help: '对未绑定/追踪丢失的服务跑特征匹配：命中唯一进程自动绑定，多候选或未命中会在任务里标出'
  },
  start: {
    key: 'start',
    label: '批量启动',
    actionLabel: '启动',
    candidateStates: [
      PROCESS_BUSINESS_STATE.DRAFT,
      PROCESS_BUSINESS_STATE.STOPPED,
      PROCESS_BUSINESS_STATE.FAILED,
      PROCESS_BUSINESS_STATE.UNTRACKED
    ],
    requirePatterns: true,
    tagType: 'success',
    help: '启动选中的服务（草稿/已停止/失败/追踪丢失）；启动前发现进程已在运行时会转待绑定，不会重复拉起'
  },
  stop: {
    key: 'stop',
    label: '批量停止',
    actionLabel: '停止',
    candidateStates: [PROCESS_BUSINESS_STATE.ACTIVE],
    requirePatterns: false,
    tagType: 'warning',
    help: '停止选中的运行中服务（默认优雅停止，可选强制）'
  },
  restart: {
    key: 'restart',
    label: '批量重启',
    actionLabel: '重启',
    candidateStates: [
      PROCESS_BUSINESS_STATE.ACTIVE,
      PROCESS_BUSINESS_STATE.READY,
      PROCESS_BUSINESS_STATE.STOPPED,
      PROCESS_BUSINESS_STATE.FAILED
    ],
    requirePatterns: false,
    tagType: 'info',
    help: '先停止再启动选中的服务（草稿/追踪丢失无唯一进程可重启）'
  }
} as const

/** 操作条渲染顺序 (bind → start → stop → restart) */
export const PROCESS_BATCH_OP_ORDER: ProcessBatchOp[] = ['bind', 'start', 'stop', 'restart']

/**
 * chip 计数 = 该操作候选态计数求和 (来源 getProcessStateCounts 全局分布,
 * 不受关键字/标签筛选影响 — 与清单页 StatusChipBar 同口径).
 */
export function batchOpCount(
  op: ProcessBatchOp,
  counts: Record<string, number> | null
): number {
  if (!counts) return 0
  return PROCESS_BATCH_OP_META[op].candidateStates.reduce(
    (sum, s) => sum + (counts[s] ?? 0),
    0
  )
}

/** 行是否为该操作候选 (含特征要求; patterns 空的草稿对 bind/start 禁选) */
export function isBatchCandidate(
  op: ProcessBatchOp,
  row: { businessState?: string; matchPatterns?: readonly string[] | null }
): boolean {
  const meta = PROCESS_BATCH_OP_META[op]
  if (!meta.candidateStates.includes(row.businessState as ProcessBusinessState)) return false
  if (meta.requirePatterns && !(row.matchPatterns && row.matchPatterns.length > 0)) return false
  return true
}

/**
 * 只按业务态判定候选 — 服务台账实例行用的变体 (2026-11-28):
 * TopoInstanceVO 不携带 matchPatterns, requirePatterns (bind/start) 无法前端判定,
 * 无特征的行交后端提交侧 skipped 兜底 (后端为单一真相源, 本地多拦只会误伤).
 */
export function batchCandidateByState(
  op: ProcessBatchOp,
  businessState?: string
): boolean {
  return PROCESS_BATCH_OP_META[op].candidateStates.includes(businessState as ProcessBusinessState)
}

/**
 * 状态 tag 候选角标 (2026-10-27 用户确认的"状态区分"方案):
 * 在状态列里直接区分"最近一次特征匹配的候选数", 不加列、不动 6 态状态机.
 *
 * 数据源 lastMatchCount 由保存特征/启动/批量绑定统一刷新 —
 * 批量绑定后未达成的服务业务态不变, 角标变成 候选 0 / 候选 N 即是结果.
 *
 * 仅对绑定的三个候选态 (DRAFT/READY/UNTRACKED) 显示:
 * ACTIVE 恒唯一、STOPPED/FAILED 的 lastMatchCount 是上次启动的陈旧快照,
 * 显示反而误导. null (从未匹配) 不出角标.
 *
 * 候选 1 用中性 info 而非 success 绿 (2026-10-27 review P6):
 * DRAFT + 绿「候选 1」易被读成"已绑定/运行中" — 角标语义是
 * "能绑但还没绑" (最近一次匹配的候选数), 不是绑定状态.
 */
export interface MatchCountBadge {
  text: string
  type: 'info' | 'success' | 'warning' | 'danger'
}

const MATCH_COUNT_BADGE_STATES: readonly string[] = [
  PROCESS_BUSINESS_STATE.DRAFT,
  PROCESS_BUSINESS_STATE.READY,
  PROCESS_BUSINESS_STATE.UNTRACKED
]

export function matchCountBadge(
  businessState?: string,
  lastMatchCount?: number | null
): MatchCountBadge | null {
  if (!businessState || !MATCH_COUNT_BADGE_STATES.includes(businessState)) return null
  if (lastMatchCount == null) return null
  if (lastMatchCount === 0) {
    return { text: '候选 0', type: 'danger' }
  }
  if (lastMatchCount === 1) {
    return { text: '候选 1', type: 'info' }
  }
  return { text: `候选 ${lastMatchCount}`, type: 'warning' }
}

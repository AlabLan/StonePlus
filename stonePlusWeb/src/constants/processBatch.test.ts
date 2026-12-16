import { describe, expect, it } from 'vitest'
import {
  PROCESS_BATCH_MAX_ITEMS,
  PROCESS_BATCH_OP_META,
  batchCandidateByState,
  batchOpCount,
  isBatchCandidate,
  matchCountBadge
} from './processBatch'

/**
 * 批量操作元数据单测 — 核心是锁"候选状态矩阵"与后端
 * process/ops/ProcessBatchSupport 冻结矩阵一致 (冻结决策 #7).
 */
describe('processBatch 候选矩阵', () => {
  it('bind: DRAFT/READY/UNTRACKED, FAILED 排除', () => {
    expect(PROCESS_BATCH_OP_META.bind.candidateStates).toEqual([
      'DRAFT',
      'READY',
      'UNTRACKED'
    ])
  })

  it('start: DRAFT/STOPPED/FAILED/UNTRACKED', () => {
    expect(PROCESS_BATCH_OP_META.start.candidateStates).toEqual([
      'DRAFT',
      'STOPPED',
      'FAILED',
      'UNTRACKED'
    ])
  })

  it('stop: 仅 ACTIVE', () => {
    expect(PROCESS_BATCH_OP_META.stop.candidateStates).toEqual(['ACTIVE'])
  })

  it('restart: ACTIVE/READY/STOPPED/FAILED (DRAFT/UNTRACKED 拒)', () => {
    expect(PROCESS_BATCH_OP_META.restart.candidateStates).toEqual([
      'ACTIVE',
      'READY',
      'STOPPED',
      'FAILED'
    ])
  })

  it('bind/start 要求包含特征, stop/restart 不要求', () => {
    expect(PROCESS_BATCH_OP_META.bind.requirePatterns).toBe(true)
    expect(PROCESS_BATCH_OP_META.start.requirePatterns).toBe(true)
    expect(PROCESS_BATCH_OP_META.stop.requirePatterns).toBe(false)
    expect(PROCESS_BATCH_OP_META.restart.requirePatterns).toBe(false)
  })

  it('单批上限与后端 batch-max-items 默认值一致 (100)', () => {
    expect(PROCESS_BATCH_MAX_ITEMS).toBe(100)
  })
})

describe('batchOpCount', () => {
  it('chip 计数 = 候选态计数求和', () => {
    const counts = { DRAFT: 2, READY: 1, UNTRACKED: 3, ACTIVE: 4, STOPPED: 5, FAILED: 6 }
    expect(batchOpCount('bind', counts)).toBe(6) // 2+1+3
    expect(batchOpCount('start', counts)).toBe(16) // 2+5+6+3
    expect(batchOpCount('stop', counts)).toBe(4)
    expect(batchOpCount('restart', counts)).toBe(16) // 4+1+5+6
  })

  it('counts 为 null (加载中) → 0', () => {
    expect(batchOpCount('stop', null)).toBe(0)
  })

  it('缺态键补 0 不抛错', () => {
    expect(batchOpCount('bind', {})).toBe(0)
  })
})

describe('isBatchCandidate', () => {
  it('状态命中即候选 (stop)', () => {
    expect(isBatchCandidate('stop', { businessState: 'ACTIVE' })).toBe(true)
    expect(isBatchCandidate('stop', { businessState: 'STOPPED' })).toBe(false)
  })

  it('bind/start 要求 matchPatterns 非空 (无特征草稿禁选)', () => {
    expect(isBatchCandidate('start', { businessState: 'DRAFT', matchPatterns: ['java'] })).toBe(true)
    expect(isBatchCandidate('start', { businessState: 'DRAFT', matchPatterns: [] })).toBe(false)
    expect(isBatchCandidate('start', { businessState: 'DRAFT' })).toBe(false)
    expect(isBatchCandidate('bind', { businessState: 'READY', matchPatterns: [] })).toBe(false)
  })

  it('stop/restart 不看特征', () => {
    expect(isBatchCandidate('restart', { businessState: 'FAILED', matchPatterns: [] })).toBe(true)
  })
})

describe('batchCandidateByState — 台账实例行的只按态判定变体', () => {
  it('stop 仅 ACTIVE; restart 四态', () => {
    expect(batchCandidateByState('stop', 'ACTIVE')).toBe(true)
    expect(batchCandidateByState('stop', 'STOPPED')).toBe(false)
    expect(batchCandidateByState('restart', 'READY')).toBe(true)
    expect(batchCandidateByState('restart', 'UNTRACKED')).toBe(false)
  })

  it('start 不看特征 (topo 行无 matchPatterns, 无特征交后端 skipped 兜底)', () => {
    expect(batchCandidateByState('start', 'STOPPED')).toBe(true)
    expect(batchCandidateByState('start', 'DRAFT')).toBe(true)
    expect(batchCandidateByState('start', 'ACTIVE')).toBe(false)
  })

  it('未知态 / 空态不合格', () => {
    expect(batchCandidateByState('stop', undefined)).toBe(false)
    expect(batchCandidateByState('stop', 'UNKNOWN')).toBe(false)
  })
})

describe('matchCountBadge — 状态列候选角标', () => {
  it('仅绑定候选态 (DRAFT/READY/UNTRACKED) 出角标', () => {
    expect(matchCountBadge('DRAFT', 2)).toEqual({ text: '候选 2', type: 'warning' })
    // 候选 1 = 中性 info (review P6: DRAFT+绿易误读为已绑定)
    expect(matchCountBadge('READY', 1)).toEqual({ text: '候选 1', type: 'info' })
    expect(matchCountBadge('UNTRACKED', 0)).toEqual({ text: '候选 0', type: 'danger' })
    // ACTIVE 恒唯一 / STOPPED·FAILED 是陈旧快照 — 不出角标
    expect(matchCountBadge('ACTIVE', 1)).toBeNull()
    expect(matchCountBadge('STOPPED', 1)).toBeNull()
    expect(matchCountBadge('FAILED', 0)).toBeNull()
  })

  it('从未匹配 (null) 不出角标', () => {
    expect(matchCountBadge('DRAFT', null)).toBeNull()
    expect(matchCountBadge('DRAFT', undefined)).toBeNull()
  })

  it('候选数三态配色: 0=danger / 1=info / N=warning', () => {
    expect(matchCountBadge('DRAFT', 0)?.type).toBe('danger')
    expect(matchCountBadge('DRAFT', 1)?.type).toBe('info')
    expect(matchCountBadge('DRAFT', 5)?.type).toBe('warning')
  })
})

import { describe, expect, it } from 'vitest'

import {
  buildRollbackConfirmMessage,
  buildScopeSummary,
  computeBatchProgress,
  findInFlightReleaseTask,
  formatInFlightBatchText,
  formatRollbackCounts,
  parseScopeSpec,
  shouldRefetchRowDetail,
  summarizeRollbackPrefill,
  summarizeRollbackRows
} from '@/utils/releaseDetail'
import type { RowRollback } from '@/api/release'

// ============== parseScopeSpec (冻结快照容错) ==============

describe('parseScopeSpec', () => {
  it('合法 ScopeSpec JSON → 对象', () => {
    expect(parseScopeSpec('{"type":"CLUSTER","clusterIds":["c1"]}')).toEqual({
      type: 'CLUSTER',
      clusterIds: ['c1']
    })
  })

  it('空 / 空白 / 坏 JSON / 数组 → null', () => {
    expect(parseScopeSpec(null)).toBeNull()
    expect(parseScopeSpec(undefined)).toBeNull()
    expect(parseScopeSpec('')).toBeNull()
    expect(parseScopeSpec('   ')).toBeNull()
    expect(parseScopeSpec('{oops')).toBeNull()
    expect(parseScopeSpec('[1,2]')).toBeNull()
  })
})

// ============== buildScopeSummary (三档范围文案) ==============

describe('buildScopeSummary', () => {
  const nameOf = (id: string) => ({ c1: '核心集群', c2: '边缘集群' })[id] ?? null

  it('ALL → 服务全量 (N 台)', () => {
    expect(buildScopeSummary('ALL', '{"type":"ALL"}', 6, nameOf)).toBe('服务全量 (6 台)')
  })

  it('CLUSTER → 发布单元 (集群名, N 台), 多集群顿号连接', () => {
    const json = '{"type":"CLUSTER","clusterIds":["c2","c1"]}'
    expect(buildScopeSummary('CLUSTER', json, 4, nameOf)).toBe('发布单元 (边缘集群、核心集群, 4 台)')
  })

  it('CLUSTER 集群名查不到 (已删) → 退化为不带名', () => {
    expect(buildScopeSummary('CLUSTER', '{"type":"CLUSTER","clusterIds":["gone"]}', 3, nameOf))
      .toBe('发布单元 (3 台)')
    expect(buildScopeSummary('CLUSTER', null, 3, nameOf)).toBe('发布单元 (3 台)')
  })

  it('CUSTOM → 自定义 (N 台)', () => {
    expect(buildScopeSummary('CUSTOM', '{"type":"CUSTOM","processIds":["p1","p2"]}', 2, nameOf))
      .toBe('自定义 (2 台)')
  })

  it('未知 scopeType → 原值兜底; 空 → "-"', () => {
    expect(buildScopeSummary('WEIRD', null, 1, nameOf)).toBe('WEIRD')
    expect(buildScopeSummary(null, null, 1, nameOf)).toBe('-')
  })
})

// ============== computeBatchProgress (批次行级进度) ==============

describe('computeBatchProgress', () => {
  it('按 batchId 归档 success/failed/total', () => {
    const items = [
      { batchId: 'b1', status: 'SUCCESS' },
      { batchId: 'b1', status: 'SUCCESS' },
      { batchId: 'b1', status: 'FAILED' },
      { batchId: 'b1', status: 'RUNNING' },
      { batchId: 'b2', status: 'PENDING' }
    ]
    const m = computeBatchProgress(items)
    expect(m.get('b1')).toEqual({ success: 2, failed: 1, total: 4 })
    expect(m.get('b2')).toEqual({ success: 0, failed: 0, total: 1 })
  })

  it('batchId 缺席的行不计入; 空入参 → 空 map', () => {
    expect(computeBatchProgress([{ status: 'SUCCESS' }]).size).toBe(0)
    expect(computeBatchProgress([]).size).toBe(0)
  })
})

// ============== 回滚汇总 (预填与终表两口径) ==============

describe('summarizeRollbackRows', () => {
  /** RowRollback 剥可选后 itemId/processId/ip/method 为必填, 只开放可空面 + method 覆写 */
  type RowOverride = Partial<
    Pick<RowRollback, 'processName' | 'currentVersion' | 'targetVersion' | 'reason'>
  > & { method?: RowRollback['method'] }
  const row = (over: RowOverride = {}): RowRollback =>
    ({ itemId: 'i', processId: 'p1', ip: '10.0.0.1', method: 'RESTORE_MANIFEST', ...over })

  it('candidates 全为机械回放, excluded 全部计入无法回滚', () => {
    const counts = summarizeRollbackRows(
      [row(), row(), row()],
      [row({ method: 'NONE', reason: '无备份与落位账本记录' })]
    )
    expect(counts).toEqual({ rollback: 3, none: 1 })
  })

  it('防御: candidates 里混入 NONE/未知 method 也归无法回滚', () => {
    const counts = summarizeRollbackRows([row({ method: 'NONE' }), row({ method: undefined })], [])
    expect(counts).toEqual({ rollback: 0, none: 2 })
  })
})

describe('summarizeRollbackPrefill', () => {
  it('X = rollbackCount, Z = excludedCount (缺席按 0)', () => {
    expect(summarizeRollbackPrefill({ rollbackCount: 3, excludedCount: 1 }))
      .toEqual({ rollback: 3, none: 1 })
    expect(summarizeRollbackPrefill({})).toEqual({ rollback: 0, none: 0 })
  })
})

describe('formatRollbackCounts', () => {
  it('固定句式「将回滚 X 台 · 无法回滚 Z 台」', () => {
    expect(formatRollbackCounts({ rollback: 4, none: 2 }))
      .toBe('将回滚 4 台 · 无法回滚 2 台')
  })
})

// ============== buildRollbackConfirmMessage (§10.6 红线) ==============

describe('buildRollbackConfirmMessage', () => {
  it('所有回滚必须带停止进程窗口红线', () => {
    const msg = buildRollbackConfirmMessage({
      counts: { rollback: 1, none: 0 }
    })
    expect(msg).toContain('先停止现有进程再启动旧版本')
    expect(msg).toContain('服务不可用约几十秒')
    expect(msg).not.toContain('尽力恢复')
    expect(msg).not.toContain('放弃未执行实例')
  })

  it('有可回滚行时必须带机械回放说明', () => {
    const msg = buildRollbackConfirmMessage({
      counts: { rollback: 1, none: 2 }
    })
    expect(msg).toContain('机械回放')
    expect(msg).toContain('被覆盖的旧文件恢复原样')
    expect(msg).toContain('本次新放的文件将被删除')
  })
})

// ============== shouldRefetchRowDetail (行详情抽屉缓存口径) ==============

describe('shouldRefetchRowDetail', () => {
  it('无缓存 (statusAtFetch 缺席) → 总是取', () => {
    expect(shouldRefetchRowDetail(undefined, 'SUCCESS')).toBe(true)
    expect(shouldRefetchRowDetail(null, 'FAILED')).toBe(true)
    expect(shouldRefetchRowDetail(undefined, undefined)).toBe(true)
  })

  it('行 RUNNING → 总是取 (明细在增长)', () => {
    expect(shouldRefetchRowDetail('RUNNING', 'RUNNING')).toBe(true)
  })

  it('状态推进 (DISTRIBUTED → SUCCESS) → 取: 陈旧缓存会把无备份清单冻结到终态页', () => {
    expect(shouldRefetchRowDetail('DISTRIBUTED', 'SUCCESS')).toBe(true)
    expect(shouldRefetchRowDetail('RUNNING', 'FAILED')).toBe(true)
  })

  it('同一终态 → 用缓存 (终态明细不可变)', () => {
    expect(shouldRefetchRowDetail('SUCCESS', 'SUCCESS')).toBe(false)
    expect(shouldRefetchRowDetail('FAILED', 'FAILED')).toBe(false)
    expect(shouldRefetchRowDetail('CANCELLED', 'CANCELLED')).toBe(false)
  })
})

// ============== 在途发布单提示 (服务集详情页 alert, SPEC §10.5) ==============

describe('findInFlightReleaseTask', () => {
  it('命中 V2 在途三态 (DISTRIBUTING/DISTRIBUTED/RESTARTING), 终态与 DRAFT 不算', () => {
    for (const status of ['DISTRIBUTING', 'DISTRIBUTED', 'RESTARTING']) {
      expect(findInFlightReleaseTask([{ id: 'r1', status }])).toEqual({ id: 'r1' })
    }
    for (const status of ['DRAFT', 'PENDING', 'RUNNING', 'SUCCESS', 'PARTIAL', 'FAILED', 'CANCELLED']) {
      expect(findInFlightReleaseTask([{ id: 'r1', status }])).toBeNull()
    }
  })

  it('取命中第一张 (调用方传 serviceId 过滤 + createTime DESC 列表)', () => {
    const hit = findInFlightReleaseTask([
      { id: 'old', status: 'SUCCESS' },
      { id: 'active', status: 'DISTRIBUTED' }
    ])
    expect(hit).toEqual({ id: 'active' })
  })

  it('空列表 / status 缺席 → null', () => {
    expect(findInFlightReleaseTask([])).toBeNull()
    expect(findInFlightReleaseTask([{ id: 'r1', status: null }])).toBeNull()
    expect(findInFlightReleaseTask([{ id: 'r1' }])).toBeNull()
  })
})

describe('formatInFlightBatchText', () => {
  it('RUNNING 批 → 「seq/batchCount」', () => {
    const batches = [
      { seq: 1, status: 'DONE' },
      { seq: 2, status: 'RUNNING' },
      { seq: 3, status: 'PENDING' }
    ]
    expect(formatInFlightBatchText({ batchCount: 3 }, batches)).toBe('2/3')
  })

  it('无活动批 (排队中) / seq 或 batchCount 缺失 → 空串 (调用方省略括号段)', () => {
    expect(formatInFlightBatchText({ batchCount: 2 }, [{ seq: 1, status: 'PENDING' }])).toBe('')
    expect(formatInFlightBatchText({ batchCount: 2 }, [])).toBe('')
    expect(formatInFlightBatchText({ batchCount: null }, [{ seq: 1, status: 'RUNNING' }])).toBe('')
    expect(formatInFlightBatchText({}, [{ seq: 1, status: 'RUNNING' }])).toBe('')
  })
})

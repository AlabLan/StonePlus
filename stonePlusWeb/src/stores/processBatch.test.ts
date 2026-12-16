import { beforeEach, describe, expect, it } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import type { ProcessManagedVO } from '@/api/process'
import { PROCESS_BATCH_MAX_ITEMS } from '@/constants/processBatch'

/**
 * 服务批量操作 store 单测 (2026-10-27) — 锁勾选/裁剪/上限语义.
 * 不 mock api (store 不发请求), 纯状态逻辑.
 */
const { useProcessBatchStore } = await import('./processBatch')

function makeRow(overrides: Partial<ProcessManagedVO> = {}): ProcessManagedVO {
  return {
    id: 'p-1',
    name: 'svc',
    businessState: 'STOPPED',
    labelIds: [],
    ...overrides
  } as unknown as ProcessManagedVO
}

describe('processBatch store', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
  })

  it('未选操作时勾选被拒绝 (check/checkMany)', () => {
    const s = useProcessBatchStore()
    s.check(makeRow())
    expect(s.count).toBe(0)
    const r = s.checkMany([makeRow()])
    expect(r.added).toBe(0)
  })

  it('checkMany: 候选加入, 状态不支持/无特征分别计数', () => {
    const s = useProcessBatchStore()
    s.setOp('start')
    const r = s.checkMany([
      makeRow({ id: 'a', businessState: 'STOPPED', matchPatterns: ['java'] }),
      makeRow({ id: 'b', businessState: 'ACTIVE' }),
      makeRow({ id: 'c', businessState: 'DRAFT', matchPatterns: [] }),
      makeRow({ id: 'a', businessState: 'STOPPED', matchPatterns: ['java'] })
    ])
    expect(r.added).toBe(1)
    expect(r.skippedState).toBe(1)
    expect(r.skippedPatterns).toBe(1)
    expect(s.selectedIds).toEqual(['a'])
  })

  it('checkMany: stop op 不要求特征', () => {
    const s = useProcessBatchStore()
    s.setOp('stop')
    const r = s.checkMany([makeRow({ id: 'x', businessState: 'ACTIVE', matchPatterns: [] })])
    expect(r.added).toBe(1)
  })

  it('checkMany: 达到单批上限即截断', () => {
    const s = useProcessBatchStore()
    s.setOp('stop')
    const rows = Array.from({ length: PROCESS_BATCH_MAX_ITEMS + 5 }, (_, i) =>
      makeRow({ id: `r-${i}`, businessState: 'ACTIVE' })
    )
    const r = s.checkMany(rows)
    expect(r.added).toBe(PROCESS_BATCH_MAX_ITEMS)
    expect(s.atLimit).toBe(true)
  })

  it('setOp: 切换操作按新候选矩阵裁剪已选', () => {
    const s = useProcessBatchStore()
    s.setOp('restart')
    s.checkMany([
      makeRow({ id: 'active', businessState: 'ACTIVE' }),
      makeRow({ id: 'stopped', businessState: 'STOPPED' })
    ])
    expect(s.count).toBe(2)
    // 切到批量停止: STOPPED 不再是候选 → 被裁掉
    s.setOp('stop')
    expect(s.selectedIds).toEqual(['active'])
    // 切到 bind: ACTIVE 也不是 bind 候选 → 清空
    s.setOp('bind')
    expect(s.count).toBe(0)
  })

  it('toggle/uncheck/clear 与 enter/exit 清残留', () => {
    const s = useProcessBatchStore()
    s.setOp('stop')
    const row = makeRow({ id: 't1', businessState: 'ACTIVE' })
    s.toggle(row)
    expect(s.isChecked('t1')).toBe(true)
    s.toggle(row)
    expect(s.isChecked('t1')).toBe(false)
    s.checkMany([makeRow({ id: 't2', businessState: 'ACTIVE' })])
    s.exitBatchMode()
    expect(s.count).toBe(0)
    expect(s.currentOp).toBeNull()
  })
})

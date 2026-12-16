import { describe, expect, it } from 'vitest'
import {
  chunkIndexAt,
  chunkLabel,
  countLineDelta,
  deltaLabel,
  hasImpreciseChunk,
  type DiffChunkSpan
} from '@/utils/diffChunks'

/** 假行号解析: 每 10 个字符算一行 (第 1 起) — 让"位置 → 行号"可精确断言 */
const lineOf = (pos: number) => Math.floor(pos / 10) + 1

const span = (fromA: number, toA: number, fromB: number, toB: number, precise = true): DiffChunkSpan => ({
  fromA,
  toA,
  fromB,
  toB,
  precise
})

describe('countLineDelta', () => {
  it('无差异 → 0/0', () => {
    expect(countLineDelta([], lineOf, lineOf)).toEqual({ added: 0, removed: 0 })
  })

  it('纯插入 (A 侧无行) → 只计新增', () => {
    // A 侧 fromA === toA = 块内 A 无行; B 侧覆盖第 2-3 行
    expect(countLineDelta([span(10, 10, 10, 30)], lineOf, lineOf)).toEqual({ added: 2, removed: 0 })
  })

  it('纯删除 (B 侧无行) → 只计删除', () => {
    expect(countLineDelta([span(10, 30, 10, 10)], lineOf, lineOf)).toEqual({ added: 0, removed: 2 })
  })

  it('替换块 → 两侧都计', () => {
    // A 第 2-4 行被换成 B 第 2 行
    expect(countLineDelta([span(10, 40, 10, 20)], lineOf, lineOf)).toEqual({ added: 1, removed: 3 })
  })

  it('多块累加', () => {
    const chunks = [span(10, 20, 10, 30), span(50, 50, 60, 80)]
    expect(countLineDelta(chunks, lineOf, lineOf)).toEqual({ added: 4, removed: 1 })
  })

  it('单行块 (toX = fromX + 1) 计 1 行', () => {
    expect(countLineDelta([span(10, 11, 10, 11)], lineOf, lineOf)).toEqual({ added: 1, removed: 1 })
  })
})

describe('chunkIndexAt', () => {
  const chunks = [span(0, 10, 0, 10), span(50, 60, 40, 50)]

  it('命中块内 → 返回下标 (0 起)', () => {
    expect(chunkIndexAt(chunks, 5)).toBe(0)
    expect(chunkIndexAt(chunks, 45)).toBe(1)
  })

  it('块边界算命中 (含首含尾)', () => {
    expect(chunkIndexAt(chunks, 0)).toBe(0)
    expect(chunkIndexAt(chunks, 10)).toBe(0)
    expect(chunkIndexAt(chunks, 50)).toBe(1)
  })

  it('落在块与块之间 → -1', () => {
    expect(chunkIndexAt(chunks, 25)).toBe(-1)
  })

  it('空列表 → -1', () => {
    expect(chunkIndexAt([], 0)).toBe(-1)
  })
})

describe('hasImpreciseChunk', () => {
  it('全精确 → false', () => {
    expect(hasImpreciseChunk([span(0, 1, 0, 1)])).toBe(false)
  })

  it('precise 缺省 (老载荷) 视为精确', () => {
    expect(hasImpreciseChunk([{ fromA: 0, toA: 1, fromB: 0, toB: 1 }])).toBe(false)
  })

  it('任一块降级 → true', () => {
    expect(hasImpreciseChunk([span(0, 1, 0, 1), span(5, 6, 5, 6, false)])).toBe(true)
  })

  it('空列表 → false', () => {
    expect(hasImpreciseChunk([])).toBe(false)
  })
})

describe('chunkLabel', () => {
  it('无差异', () => {
    expect(chunkLabel(-1, 0)).toBe('两个版本内容一致')
  })

  it('已知当前块 → 第 x / 共 N 处', () => {
    expect(chunkLabel(0, 7)).toBe('第 1 / 共 7 处差异')
    expect(chunkLabel(6, 7)).toBe('第 7 / 共 7 处差异')
  })

  it('当前位置未知 → 只报总数', () => {
    expect(chunkLabel(-1, 7)).toBe('共 7 处差异')
  })
})

describe('deltaLabel', () => {
  it('两侧都有', () => {
    expect(deltaLabel({ added: 5, removed: 2 })).toBe('+5 行 · -2 行')
  })

  it('只有一侧时另一侧不出现', () => {
    expect(deltaLabel({ added: 3, removed: 0 })).toBe('+3 行')
    expect(deltaLabel({ added: 0, removed: 4 })).toBe('-4 行')
  })

  it('都为 0 → 空串', () => {
    expect(deltaLabel({ added: 0, removed: 0 })).toBe('')
  })
})

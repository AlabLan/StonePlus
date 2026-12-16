import { describe, expect, it } from 'vitest'
import { EditorState } from '@codemirror/state'
import {
  SEARCH_MATCH_LIMIT,
  buildSearchQuery,
  collectMatches,
  currentMatchIndex,
  searchCountLabel
} from './editorSearch'

function stateOf(doc: string): EditorState {
  return EditorState.create({ doc })
}

describe('buildSearchQuery', () => {
  it('默认不区分大小写、非正则', () => {
    const q = buildSearchQuery({ search: 'error' })
    expect(q.search).toBe('error')
    expect(q.caseSensitive).toBe(false)
    expect(q.regexp).toBe(false)
  })

  it('literal 恒为 true — 用户输入的 \\n 按字面量查, 不被解释成换行', () => {
    const q = buildSearchQuery({ search: '\\n' })
    expect(q.literal).toBe(true)
    // 字面量查询: 文档里的两个字符 "\n" 能被命中
    const hit = collectMatches(q, stateOf('a\\nb'))
    expect(hit.matches).toHaveLength(1)
  })

  it('替换文本随 query 一起携带 (否则 replaceNext 会拿空替换串)', () => {
    const q = buildSearchQuery({ search: 'a', replace: 'b' })
    expect(q.replace).toBe('b')
  })

  it('未给 replace 时为空串', () => {
    expect(buildSearchQuery({ search: 'a' }).replace).toBe('')
  })
})

describe('collectMatches', () => {
  it('扫出全部命中区间', () => {
    const q = buildSearchQuery({ search: 'ab' })
    const scan = collectMatches(q, stateOf('ab__ab_ab'))
    expect(scan.matches).toEqual([
      { from: 0, to: 2 },
      { from: 4, to: 6 },
      { from: 7, to: 9 }
    ])
    expect(scan.truncated).toBe(false)
  })

  it('默认忽略大小写, 开启后区分', () => {
    const doc = 'Error error ERROR'
    expect(collectMatches(buildSearchQuery({ search: 'error' }), stateOf(doc)).matches).toHaveLength(3)
    expect(
      collectMatches(buildSearchQuery({ search: 'error', caseSensitive: true }), stateOf(doc)).matches
    ).toHaveLength(1)
  })

  it('正则模式按正则匹配', () => {
    const q = buildSearchQuery({ search: '\\d+', regexp: true })
    const scan = collectMatches(q, stateOf('a1 bb22 c333'))
    expect(scan.matches).toEqual([
      { from: 1, to: 2 },
      { from: 5, to: 7 },
      { from: 9, to: 12 }
    ])
  })

  it('空查询 → 空结果 (且不抛错)', () => {
    const scan = collectMatches(buildSearchQuery({ search: '' }), stateOf('abc'))
    expect(scan.matches).toEqual([])
    expect(scan.truncated).toBe(false)
  })

  it('非法正则 → 空结果而不是异常 (用户正敲到一半的中间态)', () => {
    const q = buildSearchQuery({ search: '[', regexp: true })
    expect(q.valid).toBe(false)
    expect(collectMatches(q, stateOf('abc')).matches).toEqual([])
  })

  it('达到上限时停止计数并标记 truncated', () => {
    const q = buildSearchQuery({ search: 'a' })
    const scan = collectMatches(q, stateOf('aaaaa'), 3)
    expect(scan.matches).toHaveLength(3)
    expect(scan.truncated).toBe(true)
  })

  it('恰好等于上限时不标记 truncated (不能谎报还有更多)', () => {
    const scan = collectMatches(buildSearchQuery({ search: 'a' }), stateOf('aaa'), 3)
    expect(scan.matches).toHaveLength(3)
    expect(scan.truncated).toBe(false)
  })

  it('limit <= 0 时返回空结果且不算截断', () => {
    const scan = collectMatches(buildSearchQuery({ search: 'a' }), stateOf('aaa'), 0)
    expect(scan.matches).toEqual([])
    expect(scan.truncated).toBe(false)
  })

  it('默认上限为 SEARCH_MATCH_LIMIT', () => {
    expect(SEARCH_MATCH_LIMIT).toBe(1000)
    const scan = collectMatches(buildSearchQuery({ search: 'a' }), stateOf('aaa'))
    expect(scan.truncated).toBe(false)
  })

  it('空文档 → 空结果', () => {
    expect(collectMatches(buildSearchQuery({ search: 'a' }), stateOf('')).matches).toEqual([])
  })
})

describe('currentMatchIndex', () => {
  const matches = [
    { from: 0, to: 2 },
    { from: 4, to: 6 }
  ]

  it('选区精确落在某条命中上 → 返回其序号', () => {
    expect(currentMatchIndex(matches, 4, 6)).toBe(1)
    expect(currentMatchIndex(matches, 0, 2)).toBe(0)
  })

  it('空选区 (光标) → -1, 不硬猜序号', () => {
    expect(currentMatchIndex(matches, 4, 4)).toBe(-1)
  })

  it('选区不在任何命中上 → -1', () => {
    expect(currentMatchIndex(matches, 3, 5)).toBe(-1)
    expect(currentMatchIndex([], 0, 2)).toBe(-1)
  })
})

describe('searchCountLabel', () => {
  const base = { search: 'a', valid: true, total: 7, current: 0, truncated: false }

  it('空查询提示输入', () => {
    expect(searchCountLabel({ ...base, search: '', total: 0 })).toBe('输入内容开始查找')
  })

  it('非法正则优先于其它状态', () => {
    expect(searchCountLabel({ ...base, valid: false, total: 0 })).toBe('正则表达式无效')
  })

  it('零命中 → 无结果', () => {
    expect(searchCountLabel({ ...base, total: 0 })).toBe('无结果')
  })

  it('未定位到具体某处 → 只报总数', () => {
    expect(searchCountLabel(base)).toBe('共 7 处')
  })

  it('已定位 → 第 x / 共 N 处', () => {
    expect(searchCountLabel({ ...base, current: 3 })).toBe('第 3 / 共 7 处')
  })

  it('截断时总数带 +', () => {
    expect(searchCountLabel({ ...base, total: 1000, current: 3, truncated: true })).toBe('第 3 / 共 1000+ 处')
    expect(searchCountLabel({ ...base, total: 1000, truncated: true })).toBe('共 1000+ 处')
  })
})

import { describe, expect, it } from 'vitest'
import { buildCtxOverride, ctxToRows, parseCtxValue } from './ctxOverride'

describe('parseCtxValue', () => {
  it('布尔字面量', () => {
    expect(parseCtxValue('true')).toBe(true)
    expect(parseCtxValue('false')).toBe(false)
    expect(parseCtxValue('TRUE')).toBe('TRUE') // 大小写铭感: 避免误转
  })

  it('数字 (整数/小数/负数)', () => {
    expect(parseCtxValue('9')).toBe(9)
    expect(parseCtxValue('9.5')).toBe(9.5)
    expect(parseCtxValue('-3')).toBe(-3)
  })

  it('字符串原样 (含首尾空格保留 — 用户意图)', () => {
    expect(parseCtxValue('10.0.0.1')).toBe('10.0.0.1') // 多段数字串不是 number
    expect(parseCtxValue('admin')).toBe('admin')
    expect(parseCtxValue('  spaced  ')).toBe('  spaced  ')
  })

  it('空串 → 空串 (不是 0)', () => {
    expect(parseCtxValue('')).toBe('')
  })
})

describe('buildCtxOverride', () => {
  it('空 key 行丢弃; 重复 key 后值覆盖前值', () => {
    const ctx = buildCtxOverride([
      { key: ' env.ip ', rawValue: '10.0.0.1' },
      { key: '  ', rawValue: 'x' },
      { key: 'env.hourOfDay', rawValue: '9' },
      { key: 'env.hourOfDay', rawValue: '18' }
    ])
    expect(ctx).toEqual({ 'env.ip': '10.0.0.1', 'env.hourOfDay': 18 })
  })

  it('空行集 → 空对象', () => {
    expect(buildCtxOverride([])).toEqual({})
  })
})

describe('ctxToRows', () => {
  it('对象回显成行 (非字符串 JSON 化)', () => {
    const rows = ctxToRows({ 'env.ip': '1.1.1.1', 'env.hourOfDay': 9, 'env.isWorkTime': true })
    expect(rows).toEqual([
      { key: 'env.ip', rawValue: '1.1.1.1' },
      { key: 'env.hourOfDay', rawValue: '9' },
      { key: 'env.isWorkTime', rawValue: 'true' }
    ])
  })

  it('undefined → 空行集 (编辑器初始空)', () => {
    expect(ctxToRows(undefined)).toEqual([])
  })
})

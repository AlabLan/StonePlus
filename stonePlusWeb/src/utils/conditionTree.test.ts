import { describe, expect, it } from 'vitest'
import {
  availableOperators,
  fnKindToMetaName,
  isListOperator,
  makeComposite,
  makeFunctionCall,
  makeSimple,
  normalizeTree,
  parseListValue,
  reconcileOperator,
  reconcileValue,
  FALLBACK_OPERATORS_BY_TYPE
} from './conditionTree'
import type { AttributeMeta, FunctionMeta } from '@/api/permission'

const attr = (over: Partial<AttributeMeta> = {}): AttributeMeta => ({
  key: 'env.ip',
  name: '客户端 IP',
  dataType: 'IP',
  uiComponent: 'IP_INPUT',
  dimension: 'ENV_RAW',
  ...over
})

const CONTRACT_OPS: Record<string, string[]> = {
  STRING: ['EQ', 'CONTAINS'],
  IP: ['EQ']
}

describe('availableOperators — 契约优先, 兜底常量', () => {
  it('元数据契约优先返回', () => {
    expect(availableOperators(attr({ dataType: 'STRING' }), CONTRACT_OPS)).toEqual(['EQ', 'CONTAINS'])
  })

  it('契约缺失/空数组 → FALLBACK', () => {
    expect(availableOperators(attr({ dataType: 'NUMBER' }), CONTRACT_OPS)).toEqual(
      FALLBACK_OPERATORS_BY_TYPE.NUMBER
    )
    expect(availableOperators(undefined, CONTRACT_OPS)).toEqual([])
  })
})

describe('reconcileOperator — 切属性后算子回退', () => {
  it('算子仍适用 → 保留', () => {
    expect(reconcileOperator(attr({ dataType: 'STRING' }), 'CONTAINS', CONTRACT_OPS)).toBe('CONTAINS')
  })

  it('算子不再适用 → 回退白名单第一个', () => {
    // STRING 上下文里选了 CONTAINS, 切到 DATETIME 属性后不可用
    expect(reconcileOperator(attr({ dataType: 'DATETIME' }), 'CONTAINS', CONTRACT_OPS)).toBe('EQ')
  })

  it('属性为空 → 原样返回 (交给校验)', () => {
    expect(reconcileOperator(undefined, 'GT', CONTRACT_OPS)).toBe('GT')
  })
})

describe('值域归位 (IN 处理)', () => {
  it('isListOperator 只认 IN', () => {
    expect(isListOperator('IN')).toBe(true)
    expect(isListOperator('EQ')).toBe(false)
  })

  it('标量 → IN: 单元素数组; 空串 → 空数组', () => {
    expect(reconcileValue('IN', 'ADMIN')).toEqual(['ADMIN'])
    expect(reconcileValue('IN', '')).toEqual([])
  })

  it('IN → 标量: 取首元素; 空数组 → 空串', () => {
    expect(reconcileValue('EQ', ['A', 'B'])).toBe('A')
    expect(reconcileValue('EQ', [])).toBe('')
  })

  it('同型不换', () => {
    expect(reconcileValue('EQ', 'x')).toBe('x')
    expect(reconcileValue('IN', [1, 2])).toEqual([1, 2])
  })

  it('parseListValue: NUMBER 类型转数字, 布尔字面量转布尔, 空白丢弃', () => {
    expect(parseListValue('1, 2.5, abc', 'NUMBER')).toEqual([1, 2.5, 'abc'])
    expect(parseListValue('true, false, x', 'STRING')).toEqual([true, false, 'x'])
    expect(parseListValue('a, , b,', 'STRING')).toEqual(['a', 'b'])
  })
})

describe('normalizeTree — 提交前清洗', () => {
  it('Simple attr 空白 → 丢弃', () => {
    const tree = makeComposite('AND', [makeSimple('', 'EQ', 'x'), makeSimple('user.role', 'EQ', 'ADMIN')])
    expect(normalizeTree(tree)).toEqual(makeSimple('user.role', 'EQ', 'ADMIN'))
  })

  it('单子节点 Composite → 拍平; 空壳 → null (no_rule)', () => {
    expect(normalizeTree(makeComposite('OR', []))).toBeNull()
    expect(normalizeTree(makeComposite('AND', [makeSimple('')]))).toBeNull()
  })

  it('嵌套递归清洗', () => {
    const tree = makeComposite('AND', [
      makeComposite('OR', [makeSimple(''), makeSimple('user.role', 'EQ', 'ADMIN')]),
      makeSimple('env.hourOfDay', 'GT', 8)
    ])
    expect(normalizeTree(tree)).toEqual(
      makeComposite('AND', [
        makeSimple('user.role', 'EQ', 'ADMIN'),
        makeSimple('env.hourOfDay', 'GT', 8)
      ])
    )
  })

  it('Function: attr/a 空白 → 丢弃; ipMatch 剥 b', () => {
    expect(normalizeTree(makeFunctionCall('IP_MATCH', '', '10.0.0.0/8'))).toBeNull()
    expect(normalizeTree(makeFunctionCall('IP_MATCH', 'env.ip', ''))).toBeNull()

    const fns: FunctionMeta[] = [{ name: 'ipMatch', signature: 'ipMatch(attr, cidr)', description: '', valueArgCount: 1 }]
    const node = makeFunctionCall('IP_MATCH', 'env.ip', '10.0.0.0/8', 'redundant')
    expect(normalizeTree(node, fns)).toEqual({ type: 'FUNCTION', function: 'IP_MATCH', attr: 'env.ip', a: '10.0.0.0/8' })
  })

  it('完好树原样返回 (引用不丢)', () => {
    const t = makeComposite('AND', [
      makeFunctionCall('TIME_BETWEEN', 'env.timestamp', '09:00', '18:00'),
      makeSimple('user.role', 'EQ', 'ADMIN')
    ])
    expect(normalizeTree(t)).toEqual(t)
  })
})

describe('fnKindToMetaName', () => {
  it('三种函数映射 aviator 名', () => {
    expect(fnKindToMetaName('IP_MATCH')).toBe('ipMatch')
    expect(fnKindToMetaName('TIME_BETWEEN')).toBe('timeBetween')
    expect(fnKindToMetaName('DATE_BETWEEN')).toBe('dateBetween')
  })
})

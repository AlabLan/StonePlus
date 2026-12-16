import type {
  AttributeMeta,
  ConditionFunctionCall,
  ConditionFunctionKind,
  ConditionNode,
  ConditionOperator,
  ConditionSimple,
  ConditionValue,
  FunctionMeta
} from '@/api/permission'

/**
 * ABAC 条件语法树 — 结构化编辑器的纯逻辑层 (禁自由文本, SPEC_PERMISSION_SYSTEM Phase 3).
 * <p>本文件没有任何 Vue / DOM 依赖, 全部可单测.
 */

// ============== 工厂 ==============

export function makeSimple(attr = '', operator: ConditionOperator = 'EQ', value: ConditionValue = ''): ConditionSimple {
  return { type: 'SIMPLE', attr, operator, value }
}

export function makeComposite(logic: 'AND' | 'OR' = 'AND', children: ConditionNode[] = []): Extract<ConditionNode, { type: 'COMPOSITE' }> {
  return { type: 'COMPOSITE', logic, children }
}

export function makeFunctionCall(
  fn: ConditionFunctionKind = 'IP_MATCH',
  attr = '',
  a = '',
  b?: string
): ConditionFunctionCall {
  const node: ConditionFunctionCall = { type: 'FUNCTION', function: fn, attr, a }
  if (b !== undefined) node.b = b
  return node
}

// ============== 算子过滤 ==============

/**
 * 属性数据类型 → 可用算子白名单.
 * <p>优先用 /attributes/metadata 契约 (operatorsByType); 缺省兜底 = 前端常量
 * (与后端 ConditionOperator.applicableTypes 对齐, 防御元数据拉取失败时编辑器可用).
 */
export const FALLBACK_OPERATORS_BY_TYPE: Readonly<Record<string, readonly ConditionOperator[]>> = {
  STRING: ['EQ', 'NE', 'IN', 'CONTAINS', 'STARTS_WITH', 'ENDS_WITH'],
  NUMBER: ['EQ', 'NE', 'GT', 'GE', 'LT', 'LE', 'IN'],
  BOOLEAN: ['EQ', 'NE'],
  DATETIME: ['EQ', 'NE', 'GT', 'GE', 'LT', 'LE'],
  IP: ['EQ', 'NE']
}

export function availableOperators(
  attr: AttributeMeta | undefined,
  operatorsByType: Readonly<Record<string, readonly string[]>> | undefined
): readonly ConditionOperator[] {
  if (!attr?.dataType) return []
  const fromContract = operatorsByType?.[attr.dataType]
  if (fromContract && fromContract.length > 0) return fromContract as ConditionOperator[]
  return FALLBACK_OPERATORS_BY_TYPE[attr.dataType] ?? []
}

/**
 * 切换属性后算子不再适用时, 自动回退到白名单第一个 (防"选了 DATETIME 属性却还挂着 CONTAINS").
 */
export function reconcileOperator(
  attr: AttributeMeta | undefined,
  operator: ConditionOperator,
  operatorsByType: Readonly<Record<string, readonly string[]>> | undefined
): ConditionOperator {
  const ops = availableOperators(attr, operatorsByType)
  if (ops.length === 0) return operator
  return ops.includes(operator) ? operator : ops[0]!
}

// ============== 值域归位 ==============

/** STRING / NUMBER 支持 IN (值 = 数组); 其余算子值为标量. */
export function isListOperator(operator: ConditionOperator): boolean {
  return operator === 'IN'
}

/** IN 输入串 ('a, b, 1, 2') → 数组 (按 rawValue 解析规则: true/false/数字/串). */
export function parseListValue(raw: string, dataType: string | undefined): ConditionValue {
  return raw
    .split(',')
    .map((s) => s.trim())
    .filter((s) => s !== '')
    .map((s) => {
      if (dataType === 'NUMBER') {
        const n = Number(s)
        return Number.isNaN(n) ? s : n
      }
      if (s === 'true') return true
      if (s === 'false') return false
      return s
    })
}

/**
 * 切换算子时值域归位: 标量 ⇄ 数组互相转换 (IN 进出).
 * - 标量 → IN: 单元素数组 (空串标量 → 空数组)
 * - IN → 标量: 取首元素, 空数组 → ''
 */
export function reconcileValue(operator: ConditionOperator, value: ConditionValue): ConditionValue {
  const wantList = isListOperator(operator)
  const isList = Array.isArray(value)
  if (wantList && !isList) {
    return value === '' ? [] : [value]
  }
  if (!wantList && isList) {
    return value.length > 0 ? value[0]! : ''
  }
  return value
}

// ============== 函数 ==============

/** 函数签名渲染 (参数表单占位符). */
export function functionArgHint(fn: FunctionMeta | undefined, index: number): string {
  if (!fn) return `参数 ${index + 1}`
  if (fn.valueArgCount === 1) return index === 0 ? 'cidr / 精确 IP' : `参数 ${index + 1}`
  const hints: [string, string] =
    fn.name === 'timeBetween'
      ? ['开始 (HH:mm[:ss])', '结束 (HH:mm[:ss])']
      : ['开始 (yyyy-MM-dd / ISO)', '结束 (yyyy-MM-dd / ISO)']
  return hints[index] ?? `参数 ${index + 1}`
}

// ============== 树规格化 (序列化前清洗) ==============

/**
 * 提交前清洗语法树:
 * <ul>
 *   <li>Simple: attr 空白 → 丢弃 (未编辑完的行不带入库)</li>
 *   <li>Function: attr 或 a 空白 → 丢弃; valueArgCount=1 的函数剥 b</li>
 *   <li>Composite: 递归清洗子节点; 空壳丢弃; 单子节点拍平为其独子</li>
 * </ul>
 * 全部节点被清掉 → 返回 null (语义 = no_rule 无条件).
 */
export function normalizeTree(node: ConditionNode, functions?: readonly FunctionMeta[]): ConditionNode | null {
  switch (node.type) {
    case 'SIMPLE': {
      if (!node.attr.trim()) return null
      return node
    }
    case 'FUNCTION': {
      if (!node.attr.trim() || !node.a.trim()) return null
      const meta = functions?.find((f) => f.name && fnKindToMetaName(node.function) === f.name)
      if (meta && meta.valueArgCount === 1) {
        const { b: _b, ...rest } = node
        return rest
      }
      return node
    }
    case 'COMPOSITE': {
      const children = node.children
        .map((c) => normalizeTree(c, functions))
        .filter((c): c is ConditionNode => c !== null)
      if (children.length === 0) return null
      if (children.length === 1) return children[0]!
      return { ...node, children }
    }
  }
}

/** 前端枚举 → 后端 aviator 函数名 (FunctionMeta.name). */
export function fnKindToMetaName(kind: ConditionFunctionKind): string {
  switch (kind) {
    case 'IP_MATCH':
      return 'ipMatch'
    case 'TIME_BETWEEN':
      return 'timeBetween'
    case 'DATE_BETWEEN':
      return 'dateBetween'
  }
}

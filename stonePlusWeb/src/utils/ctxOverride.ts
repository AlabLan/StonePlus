/**
 * 仿真面板 ctxOverride 键值编辑器纯逻辑 (SPEC_PERMISSION_SYSTEM §6 仿真面板).
 *
 * <p>值解析规则 (键值行 → Map<String, Object>):
 * <ul>
 *   <li>'true'/'false' → boolean</li>
 *   <li>合法数字 (宽松整数/小数) → number</li>
 *   <li>其余 → 原样字符串</li>
 * </ul>
 * 空行 (key 为空白) 丢弃; 重复 key 后值覆盖前值 (与 JSON 语义一致).
 */

export interface CtxRow {
  key: string
  /** 原始输入串 */
  rawValue: string
}

export function parseCtxValue(rawValue: string): unknown {
  const v = rawValue.trim()
  if (v === 'true') return true
  if (v === 'false') return false
  if (v !== '' && !Number.isNaN(Number(v))) return Number(v)
  return rawValue
}

/** rows → ctxOverride 对象. key 空白行跳过; 重复 key 后者覆盖. */
export function buildCtxOverride(rows: readonly CtxRow[]): Record<string, unknown> {
  const result: Record<string, unknown> = {}
  for (const row of rows) {
    const key = row.key.trim()
    if (!key) continue
    result[key] = parseCtxValue(row.rawValue)
  }
  return result
}

/** ctxSnapshot / ctxOverride 对象 → 键值行 (用于把响应回显到编辑器). */
export function ctxToRows(ctx: Record<string, unknown> | undefined): CtxRow[] {
  if (!ctx) return []
  return Object.entries(ctx).map(([key, value]) => ({
    key,
    rawValue: typeof value === 'string' ? value : JSON.stringify(value)
  }))
}

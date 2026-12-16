/**
 * 对比窗口的纯逻辑 (V13.4 PR-2) — 差异块定位 / 行级增删统计 / 文案。
 *
 * <p>刻意不 import CodeMirror: 位置→行号的换算由调用方以回调注入
 * ({@code lineOfA}/{@code lineOfB}), 于是这里全是可单测的纯函数 ——
 * 与 {@code utils/codeLanguage.ts}、「扩展名映射零 CM 依赖」同一条约定。
 *
 * <p>术语: A = 左侧 (原始 / 远端最新, 只读参照), B = 右侧 (我的修改)。
 */

/**
 * 差异块的位置区间 (文档偏移) — 与 {@code @codemirror/merge} 的 {@code Chunk} 同形裁剪。
 * <p>语义要点: {@code toA} 指向"块内最后一行之后"的位置; 纯插入块满足 {@code toA === fromA}。
 */
export interface DiffChunkSpan {
  fromA: number
  toA: number
  fromB: number
  toB: number
  /** false = 该块走了快速(不精确)比对 — 文件较大时 merge 会自动降级 */
  precise?: boolean
}

/** 行级增删统计 */
export interface DiffLineDelta {
  added: number
  removed: number
}

/**
 * 逐块累加行级增删。
 *
 * @param lineOfA 位置 → 行号 (1 起); 调用方传 docA.lineAt(pos).number
 * @param lineOfB 同上, 对应 B 侧文档
 */
export function countLineDelta(
  chunks: readonly DiffChunkSpan[],
  lineOfA: (pos: number) => number,
  lineOfB: (pos: number) => number
): DiffLineDelta {
  let added = 0
  let removed = 0
  for (const chunk of chunks) {
    if (chunk.toA > chunk.fromA) {
      removed += lineOfA(lastPos(chunk.fromA, chunk.toA)) - lineOfA(chunk.fromA) + 1
    }
    if (chunk.toB > chunk.fromB) {
      added += lineOfB(lastPos(chunk.fromB, chunk.toB)) - lineOfB(chunk.fromB) + 1
    }
  }
  return { added, removed }
}

/**
 * 某个位置落在第几个差异块里 (0 起), 不在任何块内返回 -1。
 * <p>用于顶部「第 x / 共 N 处」: 位置取 B 侧光标; 区间按闭区间包含判定,
 * 因为落点恰好在块尾也是"停在这一处"的合理语义。
 */
export function chunkIndexAt(chunks: readonly DiffChunkSpan[], posB: number): number {
  for (let i = 0; i < chunks.length; i++) {
    const c = chunks[i]
    if (posB >= c.fromB && posB <= c.toB) {
      return i
    }
  }
  return -1
}

/** 是否存在"快速比对"降级的块 — 命中了顶部要给用户一句实话: 差异可能不够精细 */
export function hasImpreciseChunk(chunks: readonly DiffChunkSpan[]): boolean {
  return chunks.some((c) => c.precise === false)
}

/** 顶部计数文案 */
export function chunkLabel(index: number, total: number): string {
  if (total <= 0) return '两个版本内容一致'
  return index >= 0 ? `第 ${index + 1} / 共 ${total} 处差异` : `共 ${total} 处差异`
}

/** 增删摘要文案 — 0 行的一侧不显示, 两侧都是 0 时返回空串 (纯位移块不会出现) */
export function deltaLabel(delta: DiffLineDelta): string {
  const parts: string[] = []
  if (delta.added > 0) parts.push(`+${delta.added} 行`)
  if (delta.removed > 0) parts.push(`-${delta.removed} 行`)
  return parts.join(' · ')
}

/** 块内最后一行的起始位置 — toX 指向块尾之后, 回退一格才落在最后一行内 */
function lastPos(from: number, to: number): number {
  return Math.max(from, to - 1)
}

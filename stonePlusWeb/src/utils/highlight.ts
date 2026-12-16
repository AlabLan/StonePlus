/**
 * 命令行特征高亮 — 2026-09-01 详情页「完整命令行」复用特征匹配的 grep 式高亮, 并支持多特征多色.
 * <p>
 * 与 ProcessPatternEditor 私有 highlight 的差异:
 * <ul>
 *     <li>多特征用<strong>不同颜色</strong> (特征 0 → 黄, 1 → 绿, 2 → 蓝, 3+ → 循环)</li>
 *     <li>HTML 转义防 XSS, 特征正则转义 (子串字面匹配)</li>
 *     <li>长特征优先 (避免 "myapp.jar" 被 "app" 先截走)</li>
 * </ul>
 */

/** HTML 转义 (防 XSS — 所有 v-html 渲染前必须先经过本函数) */
export function escapeHtml(s: string): string {
  return s.replace(/[&<>"']/g, (c) =>
    ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]!)
}

/** 正则元字符转义 (保持子串字面匹配语义) */
export function escapeRegExp(s: string): string {
  return s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

/** 高亮颜色 class 循环表 — 特征按序取色 (与 .cmd-hl-N 样式对应) */
const HL_COLORS = ['cmd-hl-0', 'cmd-hl-1', 'cmd-hl-2', 'cmd-hl-3']

/**
 * 多特征多色高亮: 在文本中高亮与匹配特征相同的子串.
 * <p>
 * 策略: 先转义, 再按特征 (正则转义, 长词优先) 交替匹配包 {@code <mark>}.
 * 颜色按<strong>特征输入顺序</strong>分配 (第 1 个特征恒为 cmd-hl-0, 第 2 个 cmd-hl-1…),
 * 超过颜色表长度循环取色 — 用户看到的高亮色与其配置的特征顺序对应.
 * 特征可能相互重叠 (如 "jar" 与 "myapp.jar") — 长词优先保证最长匹配先占用,
 * 短词仅在长词不匹配的位置生效.
 * <p>
 * 安全: 返回字符串仅供 v-html 使用; 所有用户输入先 escapeHtml, 特征只作匹配不注入.
 *
 * @param text  待高亮文本 (可为 null/undefined → 返回 '')
 * @param terms 特征列表 (空白/空串自动忽略, 重复特征去重)
 * @return 含 {@code <mark>} 的安全 HTML; 无特征时返回纯转义文本
 */
export function highlightPatterns(text: string | undefined, terms: string[] | undefined): string {
  if (!text) return ''
  const escaped = escapeHtml(text)
  const cleaned = (terms ?? [])
    .map((t) => t.trim())
    .filter((t) => t.length > 0)
    .filter((t, i, arr) => arr.indexOf(t) === i)  // 去重 (同特征两行 → 同色)
  if (!cleaned.length) return escaped
  // 特征也先转义再匹配 — 保证含 <>&"' 的特征与转义后的文本同构 (与 escapeHtml 双向一致)
  const escapedTerms = cleaned.map(escapeHtml)
  // 颜色按输入顺序, 匹配按长词优先 (排序不影响 colorIdx 映射)
  const colorIdx = new Map(escapedTerms.map((t, i) => [t, i % HL_COLORS.length]))
  const sorted = [...escapedTerms].sort((a, b) => b.length - a.length)
  const re = new RegExp(sorted.map(escapeRegExp).join('|'), 'g')
  return escaped.replace(re, (m) => {
    const color = HL_COLORS[colorIdx.get(m) ?? 0]
    return `<mark class="${color}">${m}</mark>`
  })
}

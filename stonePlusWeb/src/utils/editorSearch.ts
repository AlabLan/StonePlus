import { SearchQuery } from '@codemirror/search'
import type { EditorState } from '@codemirror/state'

/**
 * 编辑器「查找」的纯逻辑 (V13.4 PR-3)。
 *
 * <p>自绘查找条 (不用 CodeMirror 原生面板: 样式与 Element Plus 不统一、无中文文案) 但复用
 * `@codemirror/search` 的 {@link SearchQuery} —— 正则 / 大小写 / 跨行匹配交给库, 只把
 * 「扫描命中 + 计数文案」这些容易写错的部分抽成纯函数锁进单测。
 *
 * <p>为什么这里不用库的 `matchAll`: 它内部把 limit 写死在调用点, 且不告诉我们"是否还有更多";
 * `getCursor` 是 .d.ts 明确导出的迭代器, 截断语义由我们自己定。
 */

/** 单条命中 (文档偏移区间) */
export interface SearchMatch {
  from: number
  to: number
}

/**
 * 命中扫描上限 —— 大文件里几千个命中既没有展示意义, 也会让每次按键的全文扫描变慢。
 * 到上限后停止计数并显示「1000+」, 不假装数准了。
 */
export const SEARCH_MATCH_LIMIT = 1000

export interface SearchQueryInput {
  search: string
  caseSensitive?: boolean
  regexp?: boolean
  /** 替换文本 —— 必须一起塞进 query, 否则 replaceNext / replaceAll 拿到的是空替换串 */
  replace?: string
}

/**
 * 构造 CodeMirror 查询对象。
 *
 * <p>刻意固定 `literal: true`: SearchQuery 默认会把用户输入的 `\n` / `\t` 解释成真正的
 * 换行与制表符, 于是"在文件里找 `\n` 这两个字符"会变成"找换行" —— 对一个文件编辑器来说
 * 这是反直觉的 (也解释了"我明明看到那两个字符却查不到")。开正则时 literal 被忽略, 不影响高级用法。
 */
export function buildSearchQuery(input: SearchQueryInput): SearchQuery {
  return new SearchQuery({
    search: input.search,
    caseSensitive: input.caseSensitive ?? false,
    regexp: input.regexp ?? false,
    literal: true,
    replace: input.replace ?? ''
  })
}

export interface MatchScan {
  matches: SearchMatch[]
  /** 命中数达到上限后停止扫描 (还有更多, 但不再数) */
  truncated: boolean
}

/**
 * 扫描全文档的命中区间。
 *
 * <p>查询为空或正则非法时返回空结果而不抛错 —— 用户正在输入框里敲 `[` 的中间态完全正常,
 * 不该变成一次异常。调用方据此决定按钮是否可用。
 */
export function collectMatches(
  query: SearchQuery,
  state: EditorState,
  limit: number = SEARCH_MATCH_LIMIT
): MatchScan {
  const matches: SearchMatch[] = []
  if (!query.valid || query.search === '') return { matches, truncated: false }
  if (limit <= 0) return { matches, truncated: false }
  const cursor = query.getCursor(state)
  for (;;) {
    const step = cursor.next()
    if (step.done) break
    if (matches.length >= limit) return { matches, truncated: true }
    matches.push({ from: step.value.from, to: step.value.to })
  }
  return { matches, truncated: false }
}

/**
 * 当前选区落在第几条命中上 (0-based); 未落在任何命中上返回 -1。
 *
 * <p>只认"精确等于某条命中": 用户点「下一个」后库会把该匹配设为主选区, 因此能定位;
 * 用户手动把光标点到别处时返回 -1, 界面显示「共 N 处」而不是硬猜一个序号。
 */
export function currentMatchIndex(matches: SearchMatch[], from: number, to: number): number {
  if (from === to) return -1
  return matches.findIndex((m) => m.from === from && m.to === to)
}

export interface CountLabelInput {
  search: string
  /** SearchQuery.valid —— 正则语法是否成立 */
  valid: boolean
  total: number
  /** 1-based 序号; 0 = 当前未定位到任何一处 */
  current: number
  truncated: boolean
}

/** 查找条右侧的状态文案 (「第 3 / 共 7 处」/「无结果」/「正则表达式无效」…) */
export function searchCountLabel(input: CountLabelInput): string {
  if (input.search === '') return '输入内容开始查找'
  if (!input.valid) return '正则表达式无效'
  if (input.total === 0) return '无结果'
  const total = input.truncated ? `${input.total}+` : `${input.total}`
  return input.current > 0 ? `第 ${input.current} / 共 ${total} 处` : `共 ${total} 处`
}

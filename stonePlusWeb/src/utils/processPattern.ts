/**
 * 特征匹配 v2 前端纯逻辑 (2026-09-22) — 与后端 `ProcessPatternSpec` 同口径的
 * 工作目录前缀匹配规则。两份实现由各自的单元测试锁定同一语义:
 * 进程真实工作目录等于配置目录、或位于其下 (前缀目录语义)。
 *
 * 刻意不用 contains: `/opt/app` 会命中 `/opt/app-backup` 下的进程,
 * 正是"XX 特征查出 XX1"要解决的同类误匹配。
 * 刻意不用完全相等: readlink /proc/pid/cwd 返回软链解析后的真实路径, 用户填软链路径必失配。
 */

import { escapeHtml } from './highlight'

/** 去尾部 `/` (根目录 `/` 保留) + trim; 空白 → null */
export function normalizeCwd(cwd?: string | null): string | null {
  if (cwd == null) return null
  let t = cwd.trim()
  if (t === '') return null
  while (t.length > 1 && t.endsWith('/')) {
    t = t.slice(0, -1)
  }
  return t
}

/**
 * 工作目录前缀语义判定:
 * `realCwd == 配置目录 || realCwd 以 配置目录 + '/' 开头`。
 *
 * realCwd 读不到 (null/空/'-') → false: 宁可失明不可误绑 ——
 * 读不到说明该进程大概率不是所选用户的进程 (与后端定稿口径一致)。
 */
export function matchesCwdPattern(realCwd?: string | null, cwdPattern?: string | null): boolean {
  if (!realCwd || !cwdPattern) return false
  const real = normalizeCwd(realCwd)
  const pattern = normalizeCwd(cwdPattern)
  if (!real || !pattern) return false
  return real === pattern || real.startsWith(pattern + '/')
}

/**
 * 工作目录命中前缀高亮 (2026-09-22): 配置了工作目录特征且 realCwd 命中时,
 * 把命中的目录段包进 <mark class="cmd-hl-cwd"> (琥珀色, 与包含特征的 cmd-hl-0..3 区分)。
 *
 * 刻意不复用 highlightPatterns (任意位置子串匹配): 那会让 /opt/app 把
 * /opt/app-backup 也染上颜色 —— 与 matchesCwdPattern 的前缀目录语义自相矛盾。
 * 这里只认"命中时的开头前缀", 不命中/未配置 → 原文转义返回, 不加 mark。
 */
export function highlightCwdMatch(realCwd?: string | null, cwdPattern?: string | null): string {
  if (!realCwd) return ''
  const escaped = escapeHtml(realCwd)
  if (!cwdPattern) return escaped
  const real = normalizeCwd(realCwd)
  const pattern = normalizeCwd(cwdPattern)
  if (!real || !pattern) return escaped
  if (!(real === pattern || real.startsWith(pattern + '/'))) return escaped
  const head = realCwd.slice(0, pattern.length)
  return `<mark class="cmd-hl-cwd">${escapeHtml(head)}</mark>${escapeHtml(realCwd.slice(pattern.length))}`
}

/**
 * CodeMirror 语言选择 — 扩展名自动识别 + 用户手动覆盖 (文件预览/编辑语法高亮).
 *
 * <p>语言包全部动态 import (SPEC §7.3): 首屏不加载, 打开编辑器才拉对应语言.
 * first-class 包覆盖主流格式, shell / nginx / ini / dockerfile / toml / go 走
 * legacy-modes ({@code @codemirror/lang-shell} 实际不存在, SPEC §7.3 该条勘误).
 *
 * <p>本文件保持零 CodeMirror 导入 — 扩展名映射是纯函数, 单测不拉依赖.
 */

/** 下拉选项 id (语言加载器按 id 动态 import) */
export type LanguageId =
  | 'auto'
  | 'plain'
  | 'json'
  | 'yaml'
  | 'shell'
  | 'python'
  | 'xml'
  | 'html'
  | 'javascript'
  | 'css'
  | 'markdown'
  | 'java'
  | 'sql'
  | 'cpp'
  | 'nginx'
  | 'properties'
  | 'dockerfile'
  | 'toml'
  | 'go'
  | 'log'

export interface LanguageOption {
  id: LanguageId
  label: string
}

/** 语言下拉 (auto 恒在最前; 手动选择按 localStorage 覆盖记忆) */
export const LANGUAGE_OPTIONS: LanguageOption[] = [
  { id: 'auto', label: '自动（按文件扩展名）' },
  { id: 'plain', label: '纯文本' },
  { id: 'json', label: 'JSON' },
  { id: 'yaml', label: 'YAML' },
  { id: 'shell', label: 'Shell 脚本' },
  { id: 'python', label: 'Python' },
  { id: 'xml', label: 'XML' },
  { id: 'html', label: 'HTML' },
  { id: 'javascript', label: 'JavaScript / TypeScript' },
  { id: 'css', label: 'CSS' },
  { id: 'markdown', label: 'Markdown' },
  { id: 'java', label: 'Java' },
  { id: 'sql', label: 'SQL' },
  { id: 'cpp', label: 'C / C++' },
  { id: 'nginx', label: 'Nginx 配置' },
  { id: 'properties', label: 'properties / ini 配置' },
  { id: 'dockerfile', label: 'Dockerfile' },
  { id: 'toml', label: 'TOML' },
  { id: 'go', label: 'Go' },
  { id: 'log', label: '日志（Log4j / nginx / syslog）' }
]

/** 扩展名 → 语言 id (运维高频配置文件优先; 不认识的扩展名一律纯文本) */
type ConcreteLanguageId = Exclude<LanguageId, 'auto'>

const EXTENSION_MAP: Record<string, ConcreteLanguageId> = {
  json: 'json',
  yml: 'yaml',
  yaml: 'yaml',
  sh: 'shell',
  bash: 'shell',
  zsh: 'shell',
  env: 'shell',
  py: 'python',
  pyw: 'python',
  xml: 'xml',
  svg: 'xml',
  xsd: 'xml',
  xsl: 'xml',
  html: 'html',
  htm: 'html',
  vue: 'html',
  js: 'javascript',
  mjs: 'javascript',
  cjs: 'javascript',
  ts: 'javascript',
  tsx: 'javascript',
  jsx: 'javascript',
  css: 'css',
  scss: 'css',
  less: 'css',
  md: 'markdown',
  markdown: 'markdown',
  java: 'java',
  sql: 'sql',
  c: 'cpp',
  h: 'cpp',
  cpp: 'cpp',
  cc: 'cpp',
  cxx: 'cpp',
  hpp: 'cpp',
  hxx: 'cpp',
  conf: 'properties',
  ini: 'properties',
  cfg: 'properties',
  cnf: 'properties',
  properties: 'properties',
  service: 'properties',
  socket: 'properties',
  timer: 'properties',
  toml: 'toml',
  go: 'go',
  // 日志 (V13.4): .log 是主力; .out 覆盖 nohup.out / catalina.out 这类重定向输出.
  // 无扩展名的 /var/log/messages / syslog 不做路径推断 —— detectLanguageId 保持"只看扩展名"
  // 的单一语义, 那种文件用户在下拉里手动选一次「日志」就会按扩展名记忆住.
  log: 'log',
  out: 'log',
  trace: 'log'
}

/** 提取小写扩展名 (Dockerfile / Makefile 等无扩展名文件按文件名整体识别) */
export function fileExtension(filename: string): string {
  const base = filename.split('/').pop() ?? filename
  const dot = base.lastIndexOf('.')
  if (dot <= 0) {
    // 无扩展名 (Dockerfile) / 点开头 (.gitignore): 整名参与识别
    return base.toLowerCase()
  }
  if (dot === base.length - 1) {
    // 尾点 (readme.): 没有真实扩展名, 剥掉尾点按文件名本身处理
    return base.slice(0, -1).toLowerCase()
  }
  return base.slice(dot + 1).toLowerCase()
}

/**
 * 按文件名猜语言 id — 找不到映射返回 plain (纯文本), 不猜错只兜底.
 * <p>无扩展名特例: Dockerfile → dockerfile, Makefile → plain.
 */
export function detectLanguageId(filename: string): ConcreteLanguageId {
  const ext = fileExtension(filename)
  if (ext === 'dockerfile') return 'dockerfile'
  return EXTENSION_MAP[ext] ?? 'plain'
}

/**
 * 手动选择的语言覆盖 — 记忆在 localStorage (key 按扩展名), 同类文件下次打开沿用.
 * 返回 null 表示该扩展名没有手动覆盖过 (或用户选回了自动).
 */
export function loadLanguageOverride(filename: string): LanguageId | null {
  const ext = fileExtension(filename)
  if (!ext) return null
  try {
    const v = localStorage.getItem(`file-lang-override:${ext}`)
    return v && LANGUAGE_OPTIONS.some((o) => o.id === v) ? (v as LanguageId) : null
  } catch {
    return null
  }
}

/** 记住/清除手动选择 — id 为 auto 表示清掉覆盖 */
export function saveLanguageOverride(filename: string, id: LanguageId): void {
  const ext = fileExtension(filename)
  if (!ext) return
  try {
    if (id === 'auto') {
      localStorage.removeItem(`file-lang-override:${ext}`)
    } else {
      localStorage.setItem(`file-lang-override:${ext}`, id)
    }
  } catch {
    // localStorage 满 / 隐私模式 — 记忆是锦上添花, 静默
  }
}

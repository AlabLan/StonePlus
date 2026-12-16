/**
 * 文件管理展示格式化工具.
 */

/** 字节数 → 运维习惯的紧凑大小 ("1.5 KB" / "23 MB" / "—"); 目录/未知传 null 或负数 */
export function formatFileSize(bytes: number | null | undefined): string {
  if (bytes == null || bytes < 0) return '—'
  if (bytes < 1024) return `${bytes} B`
  const units = ['KB', 'MB', 'GB', 'TB']
  let value = bytes
  let unit = 'B'
  for (const u of units) {
    if (value < 1024) break
    value /= 1024
    unit = u
  }
  return `${value >= 100 ? Math.round(value) : value.toFixed(1)} ${unit}`
}

/** 目录名合法性预校验 (新建文件夹 / 重命名): 不含路径分隔符与 .. 成分 — 后端仍会兜底 */
export function isValidFileName(name: string): boolean {
  const trimmed = name.trim()
  if (!trimmed || trimmed === '.' || trimmed === '..') return false
  return !/[/\\\0]/.test(trimmed)
}

/** 文件名合法性错误提示 (给输入框 validator 用) */
export function fileNameValidationError(name: string): string | true {
  const trimmed = name.trim()
  if (!trimmed) return '名称不能为空'
  if (trimmed === '.' || trimmed === '..') return '不能使用保留名'
  if (/[/\\\0]/.test(trimmed)) return '名称不能包含 / \\ 等分隔符'
  return true
}

/**
 * 该条目是否应当**当作目录**展示 / 处理。
 * <p>
 * 不能只看 `entry.directory`: 软链的 directory 恒为 false, 但 permissions 串的首字符保留了
 * 指向目标的类型 (`l` 开头的链接若指向目录, 串是 `drwxr-xr-x`), 所以还要看首字符。
 * <p>
 * 判断收口在这里而不是各组件各写一份 —— 列表页的"点名字进入目录"与复制/移动对话框的
 * "只列出可进入的目录"必须得出同一个结论, 否则会出现"列表里显示成目录、选择器里选不到"。
 */
export function isDisplayDirectory(entry: { directory: boolean; permissions: string }): boolean {
  return entry.directory || entry.permissions.startsWith('d')
}

/** 路径的上级目录 (根目录的上级仍是根) — 目标选择器导航用 */
export function parentPath(path: string): string {
  const idx = path.lastIndexOf('/')
  if (idx <= 0) return '/'
  return path.slice(0, idx)
}

/** 路径最后一段 (文件名) */
export function baseName(path: string): string {
  const idx = path.lastIndexOf('/')
  return idx < 0 ? path : path.slice(idx + 1)
}

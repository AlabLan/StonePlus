import { ElMessage } from 'element-plus'

/**
 * 写入文本到剪贴板 + 显式提示结果.
 * <p>
 * 高敏场景: 复制失败必须显式提示, 避免用户以为成功.
 * <p>
 * 优先用现代 {@code navigator.clipboard.writeText} (需安全上下文 / HTTPS);
 * 旧浏览器或 HTTP 环境下 fallback 到 {@code document.execCommand('copy')}.
 *
 * @returns true = 复制成功; false = 无内容或失败
 */
export async function copyToClipboard(text: string | null | undefined): Promise<boolean> {
  if (text == null || text === '') {
    ElMessage.warning('没有可复制的内容')
    return false
  }
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('已复制到剪贴板')
    return true
  } catch {
    // 旧浏览器 / 非安全上下文 (HTTP) fallback
    const ok = execCommandCopy(text)
    if (ok) {
      ElMessage.success('已复制到剪贴板')
      return true
    }
    ElMessage.error('复制失败，请手动选择文本后按 Ctrl/Cmd+C')
    return false
  }
}

/**
 * 降级写剪贴板: 隐藏 textarea + {@code document.execCommand('copy')}.
 * <p>
 * ⚠️ {@code ta.select()} 会把 DOM 焦点抢到临时 textarea 上, 复制完若不还回去,
 * 焦点落在 body —— 终端场景 (HTTP 无 clipboard API 必走本路径) 键盘输入失灵,
 * 用户得再点一下终端才能打字. 故复制完恢复 {@code document.activeElement}.
 *
 * @returns true = 写入成功
 */
function execCommandCopy(text: string): boolean {
  const prev = document.activeElement as HTMLElement | null
  const ta = document.createElement('textarea')
  ta.value = text
  ta.style.position = 'fixed'
  ta.style.opacity = '0'
  document.body.appendChild(ta)
  ta.select()
  const ok = document.execCommand('copy')
  document.body.removeChild(ta)
  prev?.focus()
  return ok
}

/**
 * 静默写剪贴板 — 全程不弹任何提示.
 * <p>
 * 供"选中即复制"这类高频自动复制场景使用: 拖选过程中 {@code onSelectionChange}
 * 高频触发, 显式 toast 会刷屏. 复用 {@link copyToClipboard} 的降级路径,
 * 失败静默返回 false (终端场景用户还有 Cmd/Ctrl+C 兜底).
 *
 * @returns true = 复制成功; false = 空内容或写入失败
 */
export async function copyTextSilently(text: string | null | undefined): Promise<boolean> {
  if (text == null || text === '') return false
  try {
    await navigator.clipboard.writeText(text)
    return true
  } catch {
    // 旧浏览器 / 非安全上下文 (HTTP) fallback
    try {
      return execCommandCopy(text)
    } catch {
      return false
    }
  }
}

/** 触发浏览器下载 Blob */
export function downloadBlob(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  // 延迟 revoke, 部分浏览器在 click 后立刻 revoke 会导致下载未启动
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

/** 从 Content-Disposition 头抽 filename, 支持 RFC 5987 filename* 编码 */
export function parseFilename(
  headers: Record<string, string | string[] | undefined>,
  fallback = 'download.bin'
): string {
  const cd = headers['content-disposition']
  const value = Array.isArray(cd) ? cd.join(',') : (cd ?? '')
  // 优先匹配 RFC 5987 filename*=UTF-8''xxx
  const rfc5987 = value.match(/filename\*\s*=\s*[^']*''([^;]+)/i)
  if (rfc5987) {
    try {
      return decodeURIComponent(rfc5987[1].trim().replace(/^"|"$/g, ''))
    } catch {
      return rfc5987[1].trim().replace(/^"|"$/g, '')
    }
  }
  // 退到普通 filename="xxx"
  const simple = value.match(/filename\s*=\s*["']?([^"';]+)/i)
  if (simple) return simple[1].trim()
  return fallback
}

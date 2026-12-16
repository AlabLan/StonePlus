import { getOperator } from './request'

/**
 * 流式拉取任务 item 输出 (text/plain 流).
 * <p>不能用 axios 通用拦截器 (会破坏流), 改用 fetch + ReadableStream.
 *
 * @param taskId 任务 ID
 * @param itemId 子项 ID
 * @param onLine 逐行回调
 * @param signal AbortSignal (用于取消)
 */
export async function streamTaskOutput(
  taskId: string,
  itemId: string,
  onLine: (line: string) => void,
  signal?: AbortSignal
): Promise<void> {
  const base = import.meta.env.VITE_API_BASE_URL ?? ''
  const url = `${base}/tasks/${taskId}/items/${itemId}/output`
  const response = await fetch(url, {
    method: 'GET',
    headers: { 'X-Operator': getOperator() },
    signal
  })
  if (!response.ok || !response.body) {
    throw new Error(`HTTP ${response.status} ${response.statusText}`)
  }
  const reader = response.body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''
  while (true) {
    const { done, value } = await reader.read()
    if (done) break
    buffer += decoder.decode(value, { stream: true })
    const lines = buffer.split('\n')
    buffer = lines.pop() ?? ''
    for (const line of lines) onLine(line)
  }
  if (buffer.length > 0) onLine(buffer)
}

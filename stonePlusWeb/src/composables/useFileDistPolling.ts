import { onUnmounted, ref, type Ref } from 'vue'
import { getFileDistTask, listFileDistRows } from '@/api/fileDist'
import type { FileDistRowVO, FileDistTaskVO } from '@/api/fileDist'
import { FILE_DIST_TASK_TERMINAL_STATUSES } from '@/constants/enums'

/**
 * 文件分发任务轮询 composable — 镜像 {@link useTaskPolling} 的终态自停模式,
 * 但一次 tick 同时拉任务详情 + 全量行集 (单任务护栏 100 行, 一次拉全前端过滤).
 * <p>
 * 速度 / ETA 由两次轮询的字节差分在前端计算 (零后端成本, 展示时标"估算"):
 * 见 {@link speeds}. 任务到终态自动停止; 页面卸载由 onUnmounted 兜底清理.
 *
 * @param taskId 任务 ID (ref)
 * @param intervalMs 轮询间隔 (默认 2s, 与后端回写节流 2s 对齐)
 */
export function useFileDistPolling(taskId: Ref<string>, intervalMs = 2000) {
  const task = ref<FileDistTaskVO | null>(null)
  const rows = ref<FileDistRowVO[]>([])
  const error = ref<string | null>(null)
  const loading = ref(false)
  let timer: ReturnType<typeof setInterval> | null = null

  /** 上一轮各行的 (bytesTransferred, 采样时刻) — 差分算速度 */
  let prevSamples = new Map<string, { bytes: number; at: number }>()
  /** 行 id → 字节速度 (B/s); null = 无法估算 (无上轮样本或字节数未变) */
  const speeds = ref(new Map<string, number>())

  async function fetchOnce() {
    const id = taskId.value
    if (!id) return
    loading.value = true
    try {
      const [t, r] = await Promise.all([getFileDistTask(id), listFileDistRows(id)])
      task.value = t
      rows.value = r.records
      error.value = null
      computeSpeeds()
      if (FILE_DIST_TASK_TERMINAL_STATUSES.has(t.status)) {
        stop()
      }
    } catch (e) {
      error.value = (e as Error).message
    } finally {
      loading.value = false
    }
  }

  function computeSpeeds() {
    const now = Date.now()
    const next = new Map<string, number>()
    for (const row of rows.value) {
      if (row.status !== 'RUNNING' || row.bytesTransferred == null) continue
      const prev = prevSamples.get(row.id)
      if (prev && now > prev.at && row.bytesTransferred > prev.bytes) {
        next.set(row.id, ((row.bytesTransferred - prev.bytes) / (now - prev.at)) * 1000)
      }
    }
    speeds.value = next
    prevSamples = new Map(
      rows.value
        .filter((row) => row.status === 'RUNNING' && row.bytesTransferred != null)
        .map((row) => [row.id, { bytes: row.bytesTransferred, at: now }])
    )
  }

  function start() {
    fetchOnce()
    if (timer) clearInterval(timer)
    timer = setInterval(fetchOnce, intervalMs)
  }

  function stop() {
    if (timer) {
      clearInterval(timer)
      timer = null
    }
  }

  onUnmounted(stop)

  return { task, rows, error, loading, speeds, start, stop, refetch: fetchOnce }
}

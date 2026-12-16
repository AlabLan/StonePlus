import { onUnmounted, ref } from 'vue'
import { getTaskDetail } from '@/api/task'
import { TASK_TERMINAL_STATUSES, type TaskStatus } from '@/constants/enums'

/**
 * 异步任务轮询 composable.
 * <p>启动后定时拉取任务详情; 遇到终态 (SUCCESS/PARTIAL/FAILED/CANCELLED) 自动停止.
 *
 * @param taskId 任务 ID (ref 或 string, 变更时自动重启轮询)
 * @param intervalMs 轮询间隔 (默认 2s)
 */
export function useTaskPolling(taskId: () => string | undefined, intervalMs = 2000) {
  const data = ref<Awaited<ReturnType<typeof getTaskDetail>> | null>(null)
  const error = ref<string | null>(null)
  const loading = ref(false)
  let timer: ReturnType<typeof setInterval> | null = null

  async function fetchOnce() {
    const id = taskId()
    if (!id) return
    loading.value = true
    try {
      data.value = await getTaskDetail(id)
      error.value = null
      // TaskDetailVO 是 { task: TaskVO } wrapper, status 在 .task 下
      const status = data.value?.task?.status as TaskStatus | undefined
      if (status && TASK_TERMINAL_STATUSES.has(status)) {
        stop()
      }
    } catch (e) {
      error.value = (e as Error).message
    } finally {
      loading.value = false
    }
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

  return { data, error, loading, start, stop, refetch: fetchOnce }
}

import { onUnmounted, ref, watch, type Ref } from 'vue'
import { getReleaseTask, pageReleaseItems } from '@/api/release'
import type { ReleaseItemVO, ReleaseTaskDetailVO } from '@/api/release'
import { RELEASE_TASK_TERMINAL_STATUSES } from '@/constants/enums'

/**
 * 发布单轮询 composable — 镜像 {@link useFileDistPolling} 的终态自停模式,
 * 一次 tick 把发布单详情 (task + batches + rollback 摘要) 与全量实例行一把拉齐
 * (单张发布单护栏 200 行 = stone-plus.release.max-items 缺省上限, 一次拉全前端过滤).
 * <p>
 * 发布单到终态自动停止; 页面卸载由 onUnmounted 兜底清理.
 * DRAFT 草稿不轮询 (静态), 由调用方决定何时 start/refetch.
 *
 * @param taskId 发布单 ID (ref)
 * @param intervalMs 轮询间隔 (默认 2s, 对齐 file-dist 行进度回写节奏)
 */
export function useReleasePolling(taskId: Ref<string>, intervalMs = 2000) {
  /** 发布单行数护栏 — 与后端 stone-plus.release.max-items 缺省值对齐 (超出后端本就拒绝建单) */
  const RELEASE_ITEMS_CAP = 200

  const detail = ref<ReleaseTaskDetailVO | null>(null)
  const items = ref<ReleaseItemVO[]>([])
  const error = ref<string | null>(null)
  const loading = ref(false)
  let timer: ReturnType<typeof setInterval> | null = null

  async function fetchOnce() {
    const id = taskId.value
    if (!id) return
    loading.value = true
    try {
      const [d, r] = await Promise.all([
        getReleaseTask(id),
        pageReleaseItems(id, { current: 1, size: RELEASE_ITEMS_CAP })
      ])
      detail.value = d
      items.value = r.records
      error.value = null
      if (RELEASE_TASK_TERMINAL_STATUSES.has(d.task.status)) {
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

  /**
   * 同路由参数跳转 (回滚单/按失败行重建后 router.push 到另一条详情) —
   * 组件复用不触发 onMounted, 且源单终态时已 stop() 无定时器, 不 watch id
   * 就永远停在旧单 (2026-11-26 「前往回滚单详情」点了没反应实证)。
   * 换单 = 清旧数据 + 重新拉取 + 按新单状态重起轮询 (start 内部终态自停).
   */
  watch(taskId, (id, prev) => {
    if (!id || id === prev) return
    detail.value = null
    items.value = []
    stop()
    start()
  })

  return { detail, items, error, loading, start, stop, refetch: fetchOnce }
}

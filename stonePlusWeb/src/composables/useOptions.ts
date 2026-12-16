import { ref, toValue, watch, type MaybeRefOrGetter, type Ref } from 'vue'
import {
  queryOptions,
  type OptionItem,
  type OptionQueryParams,
  type HostOptionAttrs,
  type AccountOptionAttrs,
  type LabelOptionAttrs,
  type HostOptionScope
} from '@/api/options'

/**
 * 引用数据查询 composable (SPEC_OPTION_CHANNEL §5.1) — 包一层 queryOptions:
 * 返回 `{ items, loading, error, reload }`, params 支持 ref/getter, 变化时自动重查.
 *
 * <p>消费原则: 下拉框 / id→展示名映射 / 选机抽屉候选集, 一律走这里 (option:read,
 * BASE 继承自动获得), 不再消费各域 dict/list 轻接口 (已全部退役).
 */
export function useOptions<Attrs = Record<string, unknown>>(
  type: string,
  params: MaybeRefOrGetter<OptionQueryParams> = {}
): {
  items: Ref<OptionItem<Attrs>[]>
  loading: Ref<boolean>
  error: Ref<Error | null>
  reload: () => Promise<void>
} {
  const items = ref<OptionItem<Attrs>[]>([]) as Ref<OptionItem<Attrs>[]>
  const loading = ref(false)
  const error = ref<Error | null>(null)

  const reload = async () => {
    loading.value = true
    error.value = null
    try {
      const list = await queryOptions<Attrs>(type, toValue(params))
      // 截断哨兵 (2026-11-13 生产事故): 全量响应达到 CAP=1000 会被后端静默截断,
      // id→名映射从此 miss — 展示字段应走 VO 直带 (username/hostIp 先例), 大候选下拉走 keyword 远程搜索
      if (Array.isArray(list) && list.length >= 1000) {
        console.warn(`[options] type=${type} 全量响应已达 CAP=1000, 可能被静默截断 — 检查消费方式`)
      }
      items.value = list
    } catch (e) {
      error.value = e instanceof Error ? e : new Error(String(e))
      items.value = []
    } finally {
      loading.value = false
    }
  }

  // params 变 → 自动重查 (ref/getter 依赖驱动; plain object 永不触发, 无空转)
  watch(
    () => toValue(params),
    () => {
      void reload()
    },
    { deep: true }
  )
  void reload()

  return { items, loading, error, reload }
}

// ============== 类型化便捷封装 (attrs 窄化, SPEC §5.1) ==============

/**
 * 主机选项 — label(主展示)=ip, subLabel=hostname, status=HostStatus.name, attrs.osType.
 * @param scope ENABLED (默认, UNVERIFIED+VERIFIED) / COLLECTABLE (再含 FAILED, 采集/进程选机用)
 */
export function useHostOptions(scope: MaybeRefOrGetter<HostOptionScope> = 'ENABLED') {
  return useOptions<HostOptionAttrs>('host', () => ({ scope: toValue(scope) }))
}

/**
 * 账号选项 — label=username, subLabel=ip, attrs.accountType.
 * @param hostId 已知主机时收窄候选集 (服务详情等场景), 支持 ref/getter
 */
export function useAccountOptions(hostId?: MaybeRefOrGetter<string | undefined>) {
  return useOptions<AccountOptionAttrs>('account', () => {
    const hid = toValue(hostId)
    return hid ? { hostId: hid } : {}
  })
}

/** 主机标签选项 — label=name, attrs.color */
export function useHostLabelOptions() {
  return useOptions<LabelOptionAttrs>('host-label')
}

/** 账号标签选项 — label=name, attrs.color */
export function useAccountLabelOptions() {
  return useOptions<LabelOptionAttrs>('account-label')
}

/** 服务标签选项 — label=name, attrs.color (systemd 与 process 共用 process_label) */
export function useProcessLabelOptions() {
  return useOptions<LabelOptionAttrs>('process-label')
}

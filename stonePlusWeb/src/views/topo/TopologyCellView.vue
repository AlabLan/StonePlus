<template>
  <PageHeader
    :title="pageTitle"
    subtitle="发布单元 = 服务集 × 集群 —— 右上角「发版」按本单元预选范围创建发布单"
  >
    <template #actions>
      <el-button
        :icon="Back"
        @click="$router.push('/topo')"
      >
        返回台账
      </el-button>
      <el-button
        v-if="canOperateRelease"
        :icon="Promotion"
        @click="goRelease"
      >
        发版
      </el-button>
      <el-button
        v-if="canOperate"
        type="primary"
        :icon="Plus"
        @click="goBindBatch"
      >
        加入实例
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <div
      v-if="!loadingCtx && !found"
      class="panel"
    >
      <el-empty description="服务集或集群不存在（可能已被删除）">
        <el-button
          type="primary"
          @click="$router.push('/topo')"
        >
          返回台账
        </el-button>
      </el-empty>
    </div>

    <template v-else>
      <!-- 维度与状态分布 -->
      <div class="meta-bar">
        <StatusTag
          :value="service?.category"
          :meta-map="TOPO_SERVICE_CATEGORY_META"
        />
        <b class="svc">{{ service?.name ?? '—' }}</b>
        <span class="sep">@</span>
        <b class="clu">{{ cluster?.name ?? '—' }}</b>
        <StatusTag
          v-if="cluster?.env"
          :value="cluster.env"
          :meta-map="TOPO_CLUSTER_ENV_META"
        />
        <span class="cnt">共 <b>{{ cell?.total ?? 0 }}</b> 个实例</span>
        <span
          v-for="[st, n] in stateParts"
          :key="st"
          class="state-part"
        >
          <StatusTag
            :value="st as ProcessBusinessState"
            :meta-map="PROCESS_BUSINESS_STATE_META"
          />
          <span class="n">{{ n }}</span>
        </span>
      </div>

      <!-- 缺口引导: 实例数 0 -->
      <el-alert
        v-if="!instLoading && !instances.length"
        type="info"
        :closable="false"
        show-icon
        class="gap-hint"
      >
        <template #title>
          <span>
            该发布单元还没有实例 —— 把「{{ service?.name }}」的实例加入服务集后再指定集群「{{ cluster?.name }}」即可填上这个格子
          </span>
          <el-button
            v-if="canOperate"
            link
            type="primary"
            @click="goBindBatch"
          >
            去加入实例
          </el-button>
        </template>
      </el-alert>

      <div class="panel">
        <TopoInstanceTable
          :instances="instances"
          :loading="instLoading"
          :selectable="canOperate || canOperateProcess"
          :current-cluster-id="clusterId"
          :current-cluster-name="cluster?.name"
          :return-path="route.fullPath"
          paged
          :total="total"
          :page="page"
          @changed="reloadAll"
          @page-change="onPageChange"
          @sort-change="onSortChange"
        />
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Back, Plus, Promotion } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import TopoInstanceTable from '@/components/business/TopoInstanceTable.vue'
import {
  getTopoOverview, pageTopoInstances,
  type TopoOverviewVO, type TopoInstanceVO
} from '@/api/topo'
import {
  TOPO_SERVICE_CATEGORY_META, TOPO_CLUSTER_ENV_META,
  PROCESS_BUSINESS_STATE_META, type ProcessBusinessState
} from '@/constants/enums'
import { useAuthStore } from '@/stores/auth'
import { useErrorHandler } from '@/composables/useErrorHandler'

/**
 * 发布单元页 (服务集 × 集群, SPEC_SERVICE_TOPOLOGY 矩阵一个格子的整页展开):
 * 矩阵格子 / 集群详情三级 / 服务集详情集群分组 三个入口的共同终点。
 * 实例操作 (移出 / 调整) 全部收敛在 TopoInstanceTable; 空态即缺口, 加入走批量加入页接力预填。
 */
const props = defineProps<{ clusterId: string; serviceId: string }>()

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const { handle } = useErrorHandler()
const canOperate = computed(() => auth.hasPermission('topology:operate'))
/** 勾选列放宽 (2026-11-28 批量进程操作): 仅有 process:operate 的用户也能勾选走批量启停 —
 *  移出类按钮在表格内按 topology:operate 单独门控, 权限语义不变 */
const canOperateProcess = computed(() => auth.hasPermission('process:operate'))
/** 发版入口 (SPEC §10.5 台账联动): operate 才显「发版」按钮 */
const canOperateRelease = computed(() => auth.hasPermission('release:operate'))

const loadingCtx = ref(false)
const ov = ref<TopoOverviewVO | null>(null)
const instances = ref<TopoInstanceVO[]>([])
const instLoading = ref(false)
const total = ref(0)
/** 分页状态放 query (受控分页): 从进程详情返回时 URL 原样还原, 翻页位置不丢 */
const page = computed(() => ({
  current: Number(route.query.page) || 1,
  size: Number(route.query.size) || 20
}))

/** 「已运行」排序状态同样放 query (asc/desc; 缺省=按服务名) — 后退/刷新与分页一起还原 */
const uptimeOrder = computed(() => {
  const v = route.query.order
  return v === 'asc' || v === 'desc' ? v : undefined
})

const cluster = computed(() => ov.value?.clusters.find((c) => c.id === props.clusterId))
const service = computed(() => ov.value?.services.find((s) => s.id === props.serviceId))
const found = computed(() => !!cluster.value && !!service.value)
const cell = computed(() =>
  ov.value?.cells.find((c) => c.serviceId === props.serviceId && c.clusterId === props.clusterId)
)
const stateParts = computed(() => Object.entries(cell.value?.stateCounts ?? {}).filter(([, n]) => n > 0))
const pageTitle = computed(() =>
  found.value ? `${service.value?.name} @ ${cluster.value?.name}` : '发布单元'
)

const loadContext = async () => {
  loadingCtx.value = true
  try {
    ov.value = await getTopoOverview()
  } catch (e) {
    handle(e)
  } finally {
    loadingCtx.value = false
  }
}

const reloadInstances = async () => {
  instLoading.value = true
  try {
    const p = await pageTopoInstances(
      { current: page.value.current, size: page.value.size },
      { serviceId: props.serviceId, clusterId: props.clusterId, uptimeOrder: uptimeOrder.value }
    )
    instances.value = p.records ?? []
    total.value = p.total ?? 0
  } catch (e) {
    handle(e)
  } finally {
    instLoading.value = false
  }
}

/** 写操作 / 首次进入: 重查上下文 (格子总数与状态分布会变) + 实例表 */
const reloadAll = async () => {
  await Promise.all([loadContext(), reloadInstances()])
}

/** 受控分页: 翻页/改每页写进 query (size 变化回第 1 页), watcher 重查 */
const onPageChange = (patch: { current?: number; size?: number }) => {
  const q: Record<string, string> = { ...(route.query as Record<string, string>) }
  if (patch.size) {
    if (patch.size !== 20) q.size = String(patch.size)
    else delete q.size
    q.page = '1'
  } else if (patch.current && patch.current > 1) {
    q.page = String(patch.current)
  } else {
    delete q.page
  }
  void router.replace({ query: q })
}

/** 「已运行」表头排序: 写进 query (watch fullPath 统一重查), 取消 = 删键回默认服务名序 */
const onSortChange = (order: 'asc' | 'desc' | null) => {
  const q: Record<string, string> = { ...(route.query as Record<string, string>) }
  if (order) q.order = order
  else delete q.order
  void router.replace({ query: q })
}

const goBindBatch = () => {
  // 两步接力: 先加入服务集 (预选), 提交后结果弹窗引导加入集群
  void router.push({
    path: '/topo/bind-batch',
    query: { mode: 'svc', serviceId: props.serviceId, nextClusterId: props.clusterId, from: 'overview' }
  })
}

/** 深链发布向导 (FE2 支持 serviceId/clusterId 预选): 发布单元上下文 → 范围档预选本单元 (CLUSTER) */
const goRelease = () => {
  void router.push({
    path: '/release/wizard',
    query: { serviceId: props.serviceId, clusterId: props.clusterId }
  })
}

onMounted(reloadAll)
// 路由变化 (翻页 replace / 浏览器后退 / 发布单元间切换) → 全量重查;
// 分页状态在 query 里, 从进程详情返回时原样还原
watch(() => route.fullPath, () => {
  void reloadAll()
})
</script>

<style scoped>
.meta-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 12px;
  background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  padding: 10px 14px;
}
.meta-bar .svc,
.meta-bar .clu {
  font-size: 14px;
}
.meta-bar .sep {
  color: var(--el-text-color-placeholder);
}
.meta-bar .cnt {
  margin-left: 8px;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}
.meta-bar .cnt b {
  color: var(--el-text-color-primary);
  font-variant-numeric: tabular-nums;
}
.state-part {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-left: 6px;
}
.state-part .n {
  font-size: 12.5px;
  color: var(--el-text-color-secondary);
  font-variant-numeric: tabular-nums;
}
.gap-hint {
  margin-bottom: 12px;
}
.gap-hint :deep(.el-alert__title) {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.panel {
  background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  padding: 4px 14px 14px;
}
</style>

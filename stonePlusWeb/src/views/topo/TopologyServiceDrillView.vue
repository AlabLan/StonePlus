<template>
  <PageHeader
    :title="service?.name ?? '服务集详情'"
    subtitle="这类服务在各个集群下的实例分布 —— 点分组头看发布单元明细，实例操作在分组内"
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

  <div
    v-loading="loading"
    class="page-body"
  >
    <div
      v-if="!loading && !service"
      class="panel"
    >
      <el-empty description="服务集不存在（可能已被删除）">
        <el-button
          type="primary"
          @click="$router.push('/topo')"
        >
          返回台账
        </el-button>
      </el-empty>
    </div>

    <template v-else-if="service">
      <!-- 在途发布单提示 (SPEC §10.5): 防「一边改拓扑一边在发版」认知错位;
           同服务集在途单最多一张 (后端 I3 互斥), 当前批 N/M 拉不到时静默省略细节 -->
      <el-alert
        v-if="inFlightTask"
        type="warning"
        :closable="false"
        show-icon
        class="hint"
      >
        <template #title>
          <span>该服务集有在途发布单 #{{ inFlightTask.id }}{{ inFlightTask.batchText ? `（当前批 ${inFlightTask.batchText}）` : '' }}</span>
          <el-button
            link
            type="primary"
            @click="goInFlightTask"
          >
            查看
          </el-button>
        </template>
      </el-alert>

      <!-- 概况 -->
      <div class="meta-bar">
        <StatusTag
          :value="service.category"
          :meta-map="TOPO_SERVICE_CATEGORY_META"
        />
        <span class="cnt">成员实例 <b>{{ service.total }}</b></span>
        <span class="cnt">所在集群 <b>{{ covered }}</b><template v-if="coveredCross > 0">（域外 {{ coveredCross }}）</template></span>
        <span
          class="cnt"
          :class="{ warn: gapGroups > 0 }"
        >缺口 <b>{{ gapGroups }}</b></span>
        <span
          class="cnt"
          :class="{ warn: (service.unclusteredCount ?? 0) > 0 }"
        >未指定集群 <b>{{ service.unclusteredCount ?? 0 }}</b></span>
      </div>

      <el-alert
        v-if="!instances.length && !loading"
        type="info"
        :closable="false"
        show-icon
        class="hint"
      >
        <template #title>
          <span>该服务集还没有实例 —— 从通用服务清单或批量加入页把实例加入即可</span>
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

      <el-alert
        v-if="truncated"
        type="warning"
        :closable="false"
        show-icon
        title="实例较多，仅显示前 600 个 —— 请先用关键字缩小范围（批量加入页支持完整分页）"
        class="hint"
      />

      <!-- 分组工具行: 默认全部折叠, 展开全部 = 旧的平铺效果 -->
      <div
        v-if="instances.length"
        class="grp-tools"
      >
        <span class="tools-label">共 {{ groups.length }} 个集群分组</span>
        <el-button
          link
          type="primary"
          @click="expandAll"
        >
          展开全部
        </el-button>
        <el-button
          link
          type="primary"
          @click="collapseAll"
        >
          折叠全部
        </el-button>
      </div>

      <!-- 按集群分组 (目录序), 默认折叠; 零实例集群 = 缺口组, 点击直接进发布单元空态 -->
      <div
        v-for="g in groups"
        :key="g.key"
        class="grp"
        :class="{ 'grp-gap': g.rows.length === 0 }"
      >
        <button
          type="button"
          class="grp-h"
          :disabled="!canOperate && g.rows.length === 0"
          @click="g.rows.length ? toggleGroup(g.key) : goCell(g.clusterId)"
        >
          <b>{{ g.cluster?.name ?? '未指定集群' }}</b>
          <StatusTag
            v-if="g.cluster?.env"
            :value="g.cluster.env"
            :meta-map="TOPO_CLUSTER_ENV_META"
          />
          <span
            v-if="g.crossDomain"
            class="dom-chip"
          >{{ g.domainName ?? '未归属' }}</span>
          <span
            v-if="g.rows.length === 0"
            class="gap-chip"
          >缺口</span>
          <span class="cnt">{{ g.rows.length }} 个实例</span>
          <span class="hright">
            <span
              v-if="g.rows.length === 0 && canOperate"
              class="open-hint muted"
            >点击进入后加入实例 →</span>
            <span
              v-else-if="g.rows.length"
              class="open-hint"
              @click.stop="goCell(g.clusterId)"
            >
              查看发布单元 →
            </span>
            <el-icon
              v-if="g.rows.length"
              class="chev"
              :class="{ open: expanded.has(g.key) }"
            >
              <arrow-right />
            </el-icon>
          </span>
        </button>
        <TopoInstanceTable
          v-if="g.rows.length && expanded.has(g.key)"
          :instances="sortRows(g.rows)"
          :selectable="canOperate || canOperateProcess"
          :return-path="route.fullPath"
          @changed="reloadAll"
          @sort-change="onSortChange"
        />
      </div>
      <div
        v-if="instances.length"
        class="legend"
      >
        <span>说明：共享中间件的实例会出现在其所属的每个集群分组下；「未指定集群」= 已加入服务集但还没登记位置；集群名的域名标注 = 该集群与服务集不同域（跨域运行）。</span>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowRight, Back, Plus, Promotion } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import TopoInstanceTable from '@/components/business/TopoInstanceTable.vue'
import {
  getTopoOverview, pageTopoInstances, sameTopoDomain,
  type TopoOverviewVO, type TopoInstanceVO
} from '@/api/topo'
import { pageReleaseTasks, getReleaseTask } from '@/api/release'
import { findInFlightReleaseTask, formatInFlightBatchText } from '@/utils/releaseDetail'
import {
  TOPO_CLUSTER_ENV_META, TOPO_SERVICE_CATEGORY_META
} from '@/constants/enums'
import { useAuthStore } from '@/stores/auth'
import { useErrorHandler } from '@/composables/useErrorHandler'

/**
 * 服务集详情页 (矩阵服务集视角行头的整页展开): 按集群分组的实例。
 * 分组 = 全量集群目录序 (零实例组=缺口, 点击进发布单元) + 未指定集群组;
 * 共享实例 (多集群) 在每个所属分组下各出现一次 = 台账语义。
 */
const props = defineProps<{ serviceId: string }>()

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const { handle } = useErrorHandler()
const canOperate = computed(() => auth.hasPermission('topology:operate'))
/** 勾选列放宽 (2026-11-28 批量进程操作): 仅有 process:operate 的用户也能勾选走批量启停 */
const canOperateProcess = computed(() => auth.hasPermission('process:operate'))
/** 发版入口 (SPEC §10.5 台账联动): operate 才显「发版」按钮 */
const canOperateRelease = computed(() => auth.hasPermission('release:operate'))

const loading = ref(false)
const ov = ref<TopoOverviewVO | null>(null)
const instances = ref<TopoInstanceVO[]>([])
const truncated = ref(false)
/** 集群分组展开状态 (默认全折叠, 展开全部 = 平铺效果; 换服务集重置) */
const expanded = ref(new Set<string>())

const toggleGroup = (key: string) => {
  const next = new Set(expanded.value)
  if (next.has(key)) next.delete(key)
  else next.add(key)
  expanded.value = next
}
const expandAll = () => {
  expanded.value = new Set(groups.value.map((g) => g.key))
}
const collapseAll = () => {
  expanded.value = new Set<string>()
}

/** resetExpanded: 首次进入/换服务集重置折叠态; 写操作后的 reloadAll 保留用户展开位置 (组内移出一个实例不应整棵收回) */
const load = async (resetExpanded = false) => {
  loading.value = true
  truncated.value = false
  if (resetExpanded) expanded.value = new Set<string>()
  void loadInFlightTask()
  try {
    const [o, rows] = await Promise.all([
      getTopoOverview(),
      fetchAllInstances({ serviceId: props.serviceId })
    ])
    ov.value = o
    instances.value = rows
    truncated.value = (o?.services.find((s) => s.id === props.serviceId)?.total ?? 0) > rows.length
  } catch (e) {
    handle(e)
  } finally {
    loading.value = false
  }
}

/** 跨页拉全 (size 200, 最多 3 页 = 600 条护栏, 口径同目录页抽屉) */
const fetchAllInstances = async (params: { serviceId: string }) => {
  const out: TopoInstanceVO[] = []
  let current = 1
  for (;;) {
    const page = await pageTopoInstances({ current, size: 200 }, params)
    out.push(...(page.records ?? []))
    if (current >= Math.min(page.pages ?? 1, 3) || !(page.records ?? []).length) break
    current++
  }
  return out
}

const service = computed(() => ov.value?.services.find((s) => s.id === props.serviceId))
const covered = computed(() => (ov.value?.cells ?? []).filter((c) => c.serviceId === props.serviceId).length)

/** 实组中与服务集不同域的集群数 (跨域运行保留展示, 统计单列) */
const coveredCross = computed(() => (ov.value?.cells ?? []).filter((c) => {
  if (c.serviceId !== props.serviceId) return false
  const cl = ov.value?.clusters.find((x) => x.id === c.clusterId)
  return cl != null && !sameTopoDomain(cl.domainId, service.value?.domainId)
}).length)

interface Group {
  key: string
  clusterId: string
  cluster?: { id: string; name: string; env?: string }
  /** 域外实组的集群域名标注 (与服务集不同域的实组才显示) */
  domainName?: string
  crossDomain?: boolean
  rows: TopoInstanceVO[]
}

const groups = computed<Group[]>(() => {
  const o = ov.value
  if (!o) return []
  const out: Group[] = []
  // 全量集群 (目录序); 缺口组 (零实例) 只保留与服务集同域的集群 (2026-11-28 收敛: 缺口只在
  // "同域"网格里定义, 域外零实例集群不成组); 跨域实组必须保留 — 丢了组, 组内实例数就与 service.total 对不上
  for (const c of o.clusters) {
    const rows = instances.value.filter((it) => (it.clusterIds ?? []).includes(c.id))
    if (!rows.length && !sameTopoDomain(c.domainId, service.value?.domainId)) continue
    out.push({
      key: c.id,
      clusterId: c.id,
      cluster: { id: c.id, name: c.name, env: c.env },
      domainName: c.domainName,
      crossDomain: rows.length > 0 && !sameTopoDomain(c.domainId, service.value?.domainId),
      rows
    })
  }
  // 未指定集群 (已加入服务集但无任何集群成员)
  const unclustered = instances.value.filter((it) => !it.clusterIds?.length)
  if (unclustered.length) {
    out.push({ key: '__unclustered__', clusterId: '', rows: unclustered })
  }
  return out
})

/** 缺口 = 同域且零实例的集群组数 (页面显示的虚组数; 口径 = 单域矩阵该列的空洞) */
const gapGroups = computed(() => groups.value.filter((g) => g.rows.length === 0).length)

// ============ 「已运行」排序 (2026-11-10) ============
// 本页数据已拉全 (≤600 护栏) → 分组内前端排序, 结果与后端 uptimeOrder 口径一致:
// asc=刚启动在前 (startTime 降序) / desc=最久在前 (startTime 升序); 非运行中 (无 startTime) 两方向都垫底
const uptimeOrder = ref<'asc' | 'desc' | null>(null)

const onSortChange = (order: 'asc' | 'desc' | null) => {
  uptimeOrder.value = order
}

const sortRows = (rows: TopoInstanceVO[]): TopoInstanceVO[] => {
  if (!uptimeOrder.value) return rows
  const dir = uptimeOrder.value === 'asc' ? -1 : 1 // asc → startTime 大者在前
  return [...rows].sort((a, b) => {
    if (!a.processStartTime && !b.processStartTime) return 0
    if (!a.processStartTime) return 1
    if (!b.processStartTime) return -1
    const cmp = Date.parse(a.processStartTime) - Date.parse(b.processStartTime)
    return cmp === 0 ? 0 : cmp * dir
  })
}

const reloadAll = async () => {
  await load()
}

const goCell = (clusterId: string) => {
  if (!clusterId) return
  void router.push(`/topo/clusters/${clusterId}/services/${props.serviceId}`)
}

const goBindBatch = () => {
  void router.push({ path: '/topo/bind-batch', query: { mode: 'svc', serviceId: props.serviceId, from: 'overview' } })
}

// ============ 发版域联动 (SPEC §10.5): 发版入口 + 在途发布单提示 ============

/** 深链发布向导 (FE2 支持 serviceId/clusterId 预选): 服务集详情只带服务集上下文 */
const goRelease = () => {
  void router.push({ path: '/release/wizard', query: { serviceId: props.serviceId } })
}

interface InFlightTask {
  id: string
  /** 「N/M」当前批进度; 拉不到 (无 RUNNING 批 / 详情查询失败) 时省略 */
  batchText: string
}

const inFlightTask = ref<InFlightTask | null>(null)

/** 乱序保护: 快速切换服务集时丢弃过期响应 (主内容 load 是整页覆盖, 这里单独序号防串台) */
let inFlightSeq = 0

/**
 * 在途发布单查询 — 请求最省方式: 单请求拉第 1 页 (size 20) 客户端过滤在途态。
 * 依据: 后端 I3 互斥保证同服务集在途态最多一张
 * (与 RELEASE_TASK_IN_FLIGHT_STATUSES 同口径), 且互斥期间创建被拦 → 在途单
 * 必是该服务集最新一张, 分页 createTime DESC 必在第 1 页。
 * 详情查询失败静默 (只省略「当前批 N/M」细节, 基本提示不受影响)。
 */
const loadInFlightTask = async () => {
  const seq = ++inFlightSeq
  inFlightTask.value = null
  if (!props.serviceId) return
  try {
    const p = await pageReleaseTasks({ current: 1, size: 20 }, { serviceId: props.serviceId })
    const hit = findInFlightReleaseTask(p.records ?? [])
    if (!hit || seq !== inFlightSeq) return
    const t: InFlightTask = { id: hit.id, batchText: '' }
    try {
      const detail = await getReleaseTask(hit.id)
      if (seq !== inFlightSeq) return
      t.batchText = formatInFlightBatchText(detail.task, detail.batches)
    } catch {
      // 静默: 当前批进度拉不到就不显示
    }
    inFlightTask.value = t
  } catch {
    // 静默: 在途提示失败不打扰主内容 (下次 reload 再试)
  }
}

const goInFlightTask = () => {
  if (inFlightTask.value) void router.push(`/release/tasks/${inFlightTask.value.id}`)
}

onMounted(() => void load(true))
// 换服务集 (集群间切换/直链) → 重查并重置折叠态
watch(() => props.serviceId, () => void load(true))
</script>

<style scoped>
.meta-bar {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
  margin-bottom: 12px;
  background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  padding: 10px 14px;
}
.meta-bar .cnt {
  font-size: 13px;
  color: var(--el-text-color-secondary);
}
.meta-bar .cnt b {
  color: var(--el-text-color-primary);
  font-variant-numeric: tabular-nums;
}
.meta-bar .cnt.warn b {
  color: var(--el-color-warning);
}
.meta-bar .muted {
  color: var(--el-text-color-placeholder);
}
.hint {
  margin-bottom: 12px;
}
.hint :deep(.el-alert__title) {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.grp {
  background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  padding: 10px 14px 14px;
  margin-bottom: 12px;
}
.grp-gap {
  border-style: dashed;
}
.grp-h {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  background: none;
  border: none;
  border-radius: 6px;
  padding: 6px 8px 10px;
  margin: 0 -8px 0 0;
  cursor: pointer;
  font-size: 14px;
  text-align: left;
  transition: background-color 0.15s;
}
.grp-h:hover {
  background: var(--el-fill-color-light);
}
.grp-h:hover b {
  color: var(--el-color-primary);
}
.grp-h b {
  font-size: 14px;
}
.grp-gap .grp-h b {
  color: var(--el-text-color-regular);
}
.grp-h .cnt {
  font-size: 12.5px;
  color: var(--el-text-color-secondary);
  font-variant-numeric: tabular-nums;
}
.grp-h .hright {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.grp-h .chev {
  color: var(--el-text-color-placeholder);
  transition: transform 0.15s;
}
.grp-h .chev.open {
  transform: rotate(90deg);
}
.grp-tools {
  display: flex;
  align-items: center;
  gap: 2px;
  margin-bottom: 8px;
}
.grp-tools .tools-label {
  margin-right: 8px;
  font-size: 12.5px;
  color: var(--el-text-color-secondary);
}
.grp-h .gap-chip {
  font-size: 11px;
  color: var(--el-text-color-placeholder);
  border: 1px dashed var(--el-border-color);
  border-radius: 4px;
  padding: 0 6px;
}
.grp-h .dom-chip {
  font-size: 11px;
  color: var(--el-color-primary);
  border: 1px solid var(--el-color-primary-light-5);
  border-radius: 4px;
  padding: 0 6px;
  white-space: nowrap;
  max-width: 120px;
  overflow: hidden;
  text-overflow: ellipsis;
}
.grp-h .hright {
  margin-left: auto;
}
.grp-h .open-hint {
  font-size: 12px;
  color: var(--el-color-primary);
}
.grp-h .open-hint.muted {
  color: var(--el-text-color-placeholder);
}
.grp-h:hover .open-hint {
  text-decoration: underline;
}
.grp-h:disabled {
  cursor: default;
}
.grp-h:disabled .open-hint {
  display: none;
}
.legend {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  padding: 4px 2px 8px;
}
.panel {
  background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  padding: 28px;
}
</style>

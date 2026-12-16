<template>
  <PageHeader
    title="服务台账"
    subtitle="纳管实例的归属台账：一个格子 = 一个发布单元（服务集 × 集群）—— 点击行头或格子查看整页明细"
  >
    <template #actions>
      <!-- 业务域选择器 (正交于 svc/clu 视角; 切域写 query 并重新取 overview) -->
      <span class="domain-label">业务域</span>
      <el-select
        :model-value="domainId"
        placeholder="全部域"
        style="width: 132px"
        @update:model-value="onDomainChange"
      >
        <el-option
          label="全部域"
          value=""
        />
        <el-option
          v-for="d in domainOptions"
          :key="d.id ?? ''"
          :label="d.name"
          :value="d.id ?? ''"
        />
        <el-option
          label="未归属"
          :value="TOPO_UNASSIGNED"
        />
      </el-select>
      <el-button
        v-if="canOperate"
        link
        type="primary"
        @click="$router.push('/topo/config?tab=domain')"
      >
        管理业务域
      </el-button>
      <el-radio-group
        :model-value="view"
        @update:model-value="(v) => (view = v as 'svc' | 'clu')"
      >
        <el-radio-button value="svc">
          服务集视角
        </el-radio-button>
        <el-radio-button value="clu">
          集群视角
        </el-radio-button>
      </el-radio-group>
      <el-button
        :icon="Refresh"
        :loading="loading"
        @click="reload"
      >
        刷新
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <!-- 概览统计 -->
    <div
      v-if="ov"
      class="stats"
    >
      <div class="stat">
        <span class="lb">加入服务集比例</span>
        <b>{{ boundPct }}%</b>
        <div class="cov-track">
          <div
            class="cov-fill"
            :style="{ width: boundPct + '%' }"
          />
        </div>
      </div>
      <!-- 已加入服务集: operate 可点击 → 批量移出页 (批量加入的逆向) -->
      <div
        v-if="canOperate"
        class="stat clickable"
        @click="goBoundRemove"
      >
        <span class="lb">已加入服务集</span>
        <b>{{ ov.boundCount }}</b>
        <span class="foot">点击去移出 →</span>
      </div>
      <div
        v-else
        class="stat"
      >
        <span class="lb">已加入服务集</span>
        <b>{{ ov.boundCount }}</b>
        <span class="foot">共纳管 {{ ov.boundCount + ov.unboundCount }} 个进程</span>
      </div>
      <div
        v-if="canOperate"
        class="stat alert"
        @click="goUnbound"
      >
        <span class="lb">未加入服务集</span>
        <b>{{ ov.unboundCount }}</b>
        <span class="foot">点击去处理 →</span>
      </div>
      <div
        v-else
        class="stat"
      >
        <span class="lb">未加入服务集</span>
        <b>{{ ov.unboundCount }}</b>
        <span class="foot">共纳管 {{ ov.boundCount + ov.unboundCount }} 个进程</span>
      </div>
      <div
        class="stat clickable"
        @click="$router.push('/topo/config?tab=service')"
      >
        <span class="lb">服务集</span>
        <b>{{ ov.services.length }}</b>
        <span class="foot">点击去管理 →</span>
      </div>
      <div
        class="stat clickable"
        @click="$router.push('/topo/config?tab=cluster')"
      >
        <span class="lb">集群</span>
        <b>{{ ov.clusters.length }}</b>
        <span class="foot">点击去管理 →</span>
      </div>
    </div>

    <!-- 单域视图: 跨域部署提示 (双向计数: 本域服务集×域外集群 + 域外服务集×本域集群, 格子已隐藏, 可切全部域查看) -->
    <el-alert
      v-if="domainId && ov && ov.outOfDomainCount > 0"
      class="domain-alert"
      type="warning"
      :closable="false"
      show-icon
    >
      <template #title>
        {{ domainId === TOPO_UNASSIGNED ? '未归属视图' : '本域视图' }}隐藏了 {{ ov.outOfDomainCount }} 个跨域部署的实例（本域服务集部署在域外集群 / 域外服务集部署在本域集群，均可在对应集群详情查看） ·
        <el-link
          type="primary"
          :underline="false"
          @click="onDomainChange('')"
        >
          切换全部域查看 →
        </el-link>
      </template>
    </el-alert>

    <!-- 筛选 -->
    <el-form
      :inline="true"
      class="filter-bar"
    >
      <el-form-item label="关键字">
        <el-input
          v-model="kw"
          :placeholder="view === 'svc' ? '服务集名称' : '集群名称'"
          clearable
          style="width: 180px"
        />
      </el-form-item>
      <el-form-item
        v-if="view === 'svc'"
        label="类别"
      >
        <el-select
          v-model="cat"
          clearable
          placeholder="全部"
          style="width: 120px"
        >
          <el-option
            v-for="(meta, key) in TOPO_SERVICE_CATEGORY_META"
            :key="key"
            :label="meta.label"
            :value="key"
          />
        </el-select>
      </el-form-item>
      <el-form-item
        v-if="view === 'clu'"
        label="环境"
      >
        <el-select
          v-model="env"
          clearable
          placeholder="全部"
          style="width: 120px"
        >
          <el-option
            v-for="(meta, key) in TOPO_CLUSTER_ENV_META"
            :key="key"
            :label="meta.label"
            :value="key"
          />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-checkbox v-model="onlyAnomaly">
          只看异常
        </el-checkbox>
        <el-checkbox v-model="onlyGap">
          {{ view === 'svc' ? '只看有缺口/未指定集群' : '只看有缺口的集群' }}
        </el-checkbox>
      </el-form-item>
    </el-form>

    <!-- 覆盖矩阵: slot-strip -->
    <div
      v-loading="loading"
      class="panel"
    >
      <el-empty
        v-if="ov && !ov.services.length"
        description="还没有服务集 — 先到「集群与服务集管理」创建，再回来加入实例"
      >
        <el-button
          type="primary"
          @click="$router.push('/topo/config?tab=service')"
        >
          去创建服务集
        </el-button>
      </el-empty>
      <el-empty
        v-else-if="ov && !ov.clusters.length"
        description="还没有集群 — 先到「集群与服务集管理」创建"
      >
        <el-button
          type="primary"
          @click="$router.push('/topo/config?tab=cluster')"
        >
          去创建集群
        </el-button>
      </el-empty>
      <div
        v-else-if="ov"
        class="tblwrap"
      >
        <table class="mx-table">
          <thead>
            <tr>
              <th class="sticky">
                {{ view === 'svc' ? '服务集' : '集群' }}
              </th>
              <th class="tagcol">
                {{ view === 'svc' ? '类别' : '环境' }}
              </th>
              <th class="domcol">
                所属域
              </th>
              <th class="num">
                成员实例
              </th>
              <th class="num">
                {{ view === 'svc' ? '所在集群' : '在用服务集' }}
              </th>
              <th class="num">
                {{ view === 'svc' ? '未指定集群' : '缺口' }}
              </th>
              <th>{{ view === 'svc' ? '集群分布' : '服务集分布' }} <span class="hd-hint">列号对应目录顺序 · 悬停看名称 / 点击格子看明细</span></th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="row in pagedRows"
              :key="row.id"
            >
              <td
                class="sticky rowhead"
                @click="goRow(row.id)"
              >
                <div class="rowline">
                  <span
                    v-if="view === 'svc'"
                    class="rowname"
                  >{{ row.name }}</span>
                  <b
                    v-else
                    class="rowname"
                  >{{ row.name }}</b>
                  <span class="open-hint">详情 →</span>
                </div>
              </td>
              <td class="tagcol">
                <StatusTag
                  v-if="view === 'svc'"
                  :value="row.category"
                  :meta-map="TOPO_SERVICE_CATEGORY_META"
                />
                <StatusTag
                  v-else
                  :value="row.env"
                  :meta-map="TOPO_CLUSTER_ENV_META"
                />
              </td>
              <td class="domcol">
                <el-tag
                  v-if="row.domainName"
                  size="small"
                  type="info"
                >{{ row.domainName }}</el-tag>
                <span
                  v-else
                  class="muted-domain"
                >未归属</span>
              </td>
              <td class="num">
                {{ row.total }}
              </td>
              <td class="num">
                {{ row.covered }} / {{ cols.length }}
              </td>
              <td class="num">
                <el-tooltip
                  v-if="view === 'svc' && row.unclustered > 0"
                  content="已加入服务集但未指定集群，点击查看"
                  placement="top"
                >
                  <el-button
                    link
                    type="warning"
                    @click="goRow(row.id)"
                  >
                    {{ row.unclustered }}
                  </el-button>
                </el-tooltip>
                <span v-else>{{ view === 'svc' ? '—' : row.gap }}</span>
              </td>
              <td class="strip-cell">
                <div class="strip-line">
                  <el-tooltip
                    v-for="(col, i) in cols"
                    :key="col.id"
                    :content="col.name ?? ''"
                    placement="top"
                    :show-after="150"
                  >
                    <span class="hd">{{ i + 1 }}</span>
                  </el-tooltip>
                </div>
                <div class="strip-line">
                  <template
                    v-for="col in cols"
                    :key="col.id"
                  >
                    <el-tooltip
                      :content="slotTip(row.id, col.id)"
                      placement="top"
                      :show-after="150"
                    >
                      <button
                        v-if="rowCell(row.id, col.id)"
                        type="button"
                        class="slot full"
                        :class="dotClass(rowCell(row.id, col.id)!.stateCounts)"
                        @click="goCell(row.id, col.id)"
                      >
                        {{ rowCell(row.id, col.id)!.total }}
                      </button>
                      <button
                        v-else
                        type="button"
                        class="slot gap"
                        :aria-label="slotLabel(row.id, col.id) + ' 缺口'"
                        @click="goCell(row.id, col.id)"
                      />
                    </el-tooltip>
                  </template>
                </div>
              </td>
            </tr>
            <tr v-if="!pagedRows.length">
              <td
                colspan="6"
                class="empty-row"
              >
                没有匹配的行
              </td>
            </tr>
          </tbody>
        </table>
        <div class="pager">
          <el-pagination
            v-model:current-page="page.current"
            v-model:page-size="page.size"
            :total="rows.length"
            :page-sizes="[10, 20, 50]"
            layout="total, sizes, prev, pager, next"
          />
        </div>
      </div>
      <div class="legend">
        <div class="dots">
          <span><span class="dot dot-full" />有实例（数字=数量）</span>
          <span><span class="dot dot-gap" />缺口（点击进入发布单元）</span>
          <span><span class="dot dot-red" />红点 = 含失败/追踪丢失</span>
          <span><span class="dot dot-yellow" />黄点 = 含停止/草稿/待确认</span>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Refresh } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import {
  getTopoOverview,
  TOPO_UNASSIGNED,
  type TopoOverviewVO,
  type TopoOverviewCell,
  type TopoClusterEnv
} from '@/api/topo'
import {
  TOPO_SERVICE_CATEGORY_META,
  TOPO_CLUSTER_ENV_META,
  TOPO_SLOT_RED_STATES,
  TOPO_SLOT_YELLOW_STATES
} from '@/constants/enums'
import { PROCESS_BUSINESS_STATE_META } from '@/constants/enums'
import { useAuthStore } from '@/stores/auth'
import { useErrorHandler } from '@/composables/useErrorHandler'

/**
 * 服务台账总览 (SPEC_SERVICE_TOPOLOGY): slot-strip 覆盖矩阵, 纯读导航层.
 * 行=服务集 / 列=集群 (可转置); 格子与行头点击 → 整页详情 (发布单元 / 集群 / 服务集),
 * 实例操作全部收敛在详情页 — 本页不做任何写操作与抽屉。
 * 转置不变量: cellMap 一律以 `${serviceId}|${clusterId}` 取格; 行列语义 (svc/clu) 只在
 * rowCell / slotLabel / goCell 一处换算, 模板永远传 (row.id, col.id)。
 */
const router = useRouter()
const route = useRoute()
const auth = useAuthStore()
const { handle } = useErrorHandler()

const loading = ref(false)
const ov = ref<TopoOverviewVO | null>(null)
const view = ref<'svc' | 'clu'>('svc')
/** 业务域切片: '' = 全部域; 具体域 id / TOPO_UNASSIGNED = 单域双向切片 (存于 query ?domain=). */
const domainId = ref(typeof route.query.domain === 'string' ? route.query.domain : '')
const domainOptions = computed(() => ov.value?.domains ?? [])
const onDomainChange = (value: string | number | boolean | undefined) => {
  const next = typeof value === 'string' ? value : ''
  if (next === domainId.value) return
  void router.replace({ query: { ...route.query, domain: next || undefined } })
}
// 浏览器前进/后退或外部深链改了 query.domain → 同步本地并重取
watch(() => route.query.domain, (q) => {
  const next = typeof q === 'string' ? q : ''
  if (next !== domainId.value) {
    domainId.value = next
    void reload()
  }
})
const kw = ref('')
const cat = ref<string>('')
const env = ref<string>('')
const onlyAnomaly = ref(false)
const onlyGap = ref(false)
const page = ref({ current: 1, size: 20 })

// 视角切换清掉另一视角的专属筛选 (类别/环境), 关键字通用保留
watch(view, () => {
  cat.value = ''
  env.value = ''
})
// 筛选条件变化 → 回第 1 页
watch([kw, cat, env, onlyAnomaly, onlyGap], () => {
  page.value.current = 1
})

const canOperate = computed(() => auth.hasPermission('topology:operate'))
const boundPct = computed(() => {
  if (!ov.value) return 0
  const total = ov.value.boundCount + ov.value.unboundCount
  return total ? Math.round((ov.value.boundCount / total) * 100) : 0
})

const reload = async () => {
  loading.value = true
  try {
    ov.value = await getTopoOverview(domainId.value || undefined)
  } catch (e) {
    handle(e)
  } finally {
    loading.value = false
  }
}
onMounted(reload)

const cellMap = computed(() => {
  const m = new Map<string, TopoOverviewCell>()
  for (const c of ov.value?.cells ?? []) m.set(`${c.serviceId}|${c.clusterId}`, c)
  return m
})

/* ---------- 转置感知的唯一取格 / 命名 / 跳转口 ---------- */
const rowCell = (rowId: string, colId: string) =>
  view.value === 'svc'
    ? cellMap.value.get(`${rowId}|${colId}`)
    : cellMap.value.get(`${colId}|${rowId}`)

const slotLabel = (rowId: string, colId: string) => {
  const [svcId, cluId] = view.value === 'svc' ? [rowId, colId] : [colId, rowId]
  const svc = ov.value?.services.find((s) => s.id === svcId)?.name ?? svcId
  const clu = ov.value?.clusters.find((c) => c.id === cluId)?.name ?? cluId
  return `${svc} @ ${clu}`
}
const slotTip = (rowId: string, colId: string) => {
  const c = rowCell(rowId, colId)
  if (!c) return `${slotLabel(rowId, colId)} · 暂无实例，点击进入发布单元`
  const parts = Object.entries(c.stateCounts ?? {})
    .filter(([, n]) => n > 0)
    .map(([st, n]) => `${PROCESS_BUSINESS_STATE_META[st as keyof typeof PROCESS_BUSINESS_STATE_META]?.label ?? st} ${n}`)
  return `${slotLabel(rowId, colId)} · ${c.total} 实例（${parts.join(' · ')}）`
}
const goCell = (rowId: string, colId: string) => {
  const [svcId, cluId] = view.value === 'svc' ? [rowId, colId] : [colId, rowId]
  void router.push(`/topo/clusters/${cluId}/services/${svcId}`)
}
/** 行头详情跳转: 服务集视角行=服务集, 集群视角行=集群 */
const goRow = (rowId: string) => {
  void router.push(view.value === 'svc' ? `/topo/services/${rowId}` : `/topo/clusters/${rowId}`)
}
/** 未加入服务集卡 → 批量加入页 (svc 模式, 仅看未加入) */
const goUnbound = () => {
  void router.push({ path: '/topo/bind-batch', query: { mode: 'svc', seg: 'unbound' } })
}
/** 已加入服务集卡 → 批量移出页 (独立路由, 页内可切 移出服务集/移出集群) */
const goBoundRemove = () => {
  void router.push({ path: '/topo/unbind-batch', query: { mode: 'svc' } })
}

const coveredByService = computed(() => {
  const m: Record<string, number> = {}
  for (const c of ov.value?.cells ?? []) m[c.serviceId] = (m[c.serviceId] ?? 0) + 1
  return m
})
const coveredByCluster = computed(() => {
  const m: Record<string, number> = {}
  for (const c of ov.value?.cells ?? []) m[c.clusterId] = (m[c.clusterId] ?? 0) + 1
  return m
})
const anomalyByService = computed(() => {
  const m: Record<string, boolean> = {}
  for (const s of ov.value?.services ?? []) {
    m[s.id] = Object.entries(s.stateCounts ?? {}).some(
      ([st, n]) => n > 0 && (TOPO_SLOT_RED_STATES.includes(st) || TOPO_SLOT_YELLOW_STATES.includes(st))
    )
  }
  return m
})
const anomalyByCluster = computed(() => {
  const m: Record<string, boolean> = {}
  for (const c of ov.value?.cells ?? []) {
    if (dotClass(c.stateCounts)) m[c.clusterId] = true
  }
  return m
})

const cols = computed(() => (view.value === 'svc' ? ov.value?.clusters ?? [] : ov.value?.services ?? []))

interface RowVm {
  id: string
  name: string
  category?: string
  env?: TopoClusterEnv
  domainName?: string
  total: number
  covered: number
  gap: number
  unclustered: number
}

const rows = computed<RowVm[]>(() => {
  const o = ov.value
  if (!o) return []
  const k = kw.value.trim().toLowerCase()
  if (view.value === 'svc') {
    return o.services
      .filter((s) => !cat.value || s.category === cat.value)
      .filter((s) => !k || (s.name ?? '').toLowerCase().includes(k))
      .filter((s) => !onlyAnomaly.value || anomalyByService.value[s.id])
      .filter((s) => {
        if (!onlyGap.value) return true
        const covered = coveredByService.value[s.id] ?? 0
        return (s.unclusteredCount ?? 0) > 0 || covered < o.clusters.length
      })
      .map((s) => ({
        id: s.id,
        name: s.name,
        category: s.category,
        domainName: s.domainName,
        total: s.total,
        covered: coveredByService.value[s.id] ?? 0,
        gap: 0,
        unclustered: s.unclusteredCount ?? 0
      }))
  }
  return o.clusters
    .filter((c) => !k || (c.name ?? '').toLowerCase().includes(k))
    .filter((c) => !env.value || c.env === env.value)
    .filter((c) => !onlyAnomaly.value || anomalyByCluster.value[c.id])
    .filter((c) => !onlyGap.value || (coveredByCluster.value[c.id] ?? 0) < o.services.length)
    .map((c) => ({
      id: c.id,
      name: c.name,
      env: c.env,
      domainName: c.domainName,
      total: (coveredByCluster.value[c.id] ?? 0) > 0 ? cellTotalByCluster(c.id) : 0,
      covered: coveredByCluster.value[c.id] ?? 0,
      gap: Math.max(0, o.services.length - (coveredByCluster.value[c.id] ?? 0)),
      unclustered: 0
    }))
})

const cellTotalByCluster = (cluId: string) => {
  let n = 0
  for (const c of ov.value?.cells ?? []) if (c.clusterId === cluId) n += c.total
  return n
}

/** 矩阵分页: 行维度客户端切片 (几十个服务集/集群时总览不至于无限长); 列维度始终全量 */
const pagedRows = computed(() => {
  const start = (page.value.current - 1) * page.value.size
  return rows.value.slice(start, start + page.value.size)
})

const dotClass = (stateCounts?: Record<string, number>) => {
  if (!stateCounts) return ''
  const entries = Object.entries(stateCounts)
  if (entries.some(([st, n]) => n > 0 && TOPO_SLOT_RED_STATES.includes(st))) return 'dot-red-slot'
  if (entries.some(([st, n]) => n > 0 && TOPO_SLOT_YELLOW_STATES.includes(st))) return 'dot-yellow-slot'
  return ''
}
</script>

<style scoped>
/* ---------- 业务域上下文 ---------- */
.domain-label {
  font-size: 13px;
  color: var(--el-text-color-secondary);
  white-space: nowrap;
}
.domain-alert {
  margin-bottom: 12px;
}
/* ---------- stats ---------- */
.stats {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}
.stat {
  background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  padding: 10px 16px 9px;
  min-width: 108px;
  transition: background-color 0.15s, border-color 0.15s;
}
/* 可点卡片 (服务集/集群 → 目录页): hover 反馈让"可点"可见 */
.stat.clickable {
  cursor: pointer;
}
.stat.clickable:hover {
  border-color: var(--el-color-primary-light-5);
  background: var(--el-fill-color-light);
}
.stat .lb {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.stat b {
  display: block;
  font-size: 21px;
  font-weight: 600;
  margin-top: 1px;
  font-variant-numeric: tabular-nums;
}
.stat .foot {
  font-size: 11.5px;
  color: var(--el-text-color-placeholder);
  margin-top: 1px;
}
.stat.alert {
  border-color: var(--el-color-warning-light-5);
  cursor: pointer;
}
.stat.alert b {
  color: var(--el-color-warning);
}
.stat.alert:hover {
  background: var(--el-color-warning-light-9);
}
.cov-track {
  height: 5px;
  border-radius: 3px;
  background: var(--el-fill-color);
  margin-top: 7px;
  overflow: hidden;
}
.cov-fill {
  height: 100%;
  border-radius: 3px;
  background: var(--el-color-success);
}

/* ---------- slot strip ---------- */
.panel {
  background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
}
.tblwrap {
  overflow-x: auto;
}
.mx-table {
  width: 100%;
  border-collapse: separate;
  border-spacing: 0;
  font-size: 13px;
}
.mx-table th {
  text-align: left;
  font-size: 12px;
  font-weight: 500;
  color: var(--el-text-color-secondary);
  background: var(--el-fill-color-light);
  padding: 8px 10px;
  border-bottom: 1px solid var(--el-border-color-lighter);
  white-space: nowrap;
}
.mx-table td {
  padding: 8px 10px;
  border-bottom: 1px solid var(--el-border-color-lighter);
  vertical-align: middle;
}
.mx-table .num {
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.mx-table .sticky {
  position: sticky;
  left: 0;
  z-index: 2;
  background: var(--el-bg-color);
  border-right: 1px solid var(--el-border-color-lighter);
  width: 200px;
  min-width: 200px;
  max-width: 200px;
}
.mx-table thead .sticky {
  background: var(--el-fill-color-light);
  z-index: 3;
}
/* 类别/环境独立列 — 紧随名字列之后, 同样吸附不随横向滚动 */
.mx-table .tagcol {
  position: sticky;
  left: 200px;
  z-index: 2;
  background: var(--el-bg-color);
  border-right: 1px solid var(--el-border-color-lighter);
  width: 96px;
  min-width: 96px;
}
.mx-table thead .tagcol {
  background: var(--el-fill-color-light);
  z-index: 3;
}
/* 所属域独立列 — 紧随类别/环境之后吸附 (left = 200 + 96) */
.mx-table .domcol {
  position: sticky;
  left: 296px;
  z-index: 2;
  background: var(--el-bg-color);
  border-right: 1px solid var(--el-border-color-lighter);
  width: 100px;
  min-width: 100px;
}
.mx-table thead .domcol {
  background: var(--el-fill-color-light);
  z-index: 3;
}
.muted-domain {
  color: var(--el-text-color-placeholder);
  font-size: 12.5px;
}
.rowhead {
  cursor: pointer;
  transition: background-color 0.15s;
}
.rowhead:hover {
  background: var(--el-fill-color-light);
}
.rowhead:hover .rowname {
  color: var(--el-color-primary);
  text-decoration: underline;
}
/* 行头: 名字 + 右侧详情提示 (类别/环境已独立成列, 不再挤在名字旁) */
.rowline {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  min-width: 0;
}
.rowname {
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.rowhead .open-hint {
  flex-shrink: 0;
  font-size: 11px;
  color: var(--el-text-color-placeholder);
  opacity: 0;
  transition: opacity 0.15s;
}
.rowhead:hover .open-hint {
  opacity: 1;
  color: var(--el-color-primary);
}
.pager {
  display: flex;
  justify-content: flex-end;
  padding: 10px 14px 2px;
}
.hd-hint {
  font-size: 11px;
  color: var(--el-text-color-placeholder);
  font-weight: 400;
}
.strip-line {
  white-space: nowrap;
  line-height: 1;
}
.hd {
  display: inline-block;
  width: 27px;
  margin-right: 3px;
  text-align: center;
  font-size: 10px;
  color: var(--el-text-color-placeholder);
  font-variant-numeric: tabular-nums;
  cursor: help;
}
.slot {
  display: inline-block;
  position: relative;
  width: 27px;
  height: 24px;
  margin: 0 3px 2px 0;
  border-radius: 5px;
  border: none;
  font-size: 11px;
  font-weight: 600;
  cursor: pointer;
  padding: 0;
  vertical-align: top;
  font-variant-numeric: tabular-nums;
  transition: background-color 0.15s, border-color 0.15s, box-shadow 0.15s;
}
.slot.full {
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
}
.slot.full:hover {
  box-shadow: inset 0 0 0 1.5px var(--el-color-primary);
}
.slot.full.dot-red-slot::after,
.slot.full.dot-yellow-slot::after {
  content: '';
  position: absolute;
  top: -2.5px;
  right: -2.5px;
  width: 8px;
  height: 8px;
  border-radius: 50%;
}
.slot.full.dot-red-slot::after {
  background: var(--el-color-danger);
}
.slot.full.dot-yellow-slot::after {
  background: var(--el-color-warning);
}
.slot.gap {
  border: 1.5px dashed var(--el-border-color);
  background: none;
  color: transparent;
}
.slot.gap:hover {
  border-color: var(--el-color-primary);
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}
.empty-row {
  text-align: center;
  color: var(--el-text-color-placeholder);
  padding: 28px;
}
.legend {
  display: flex;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  padding: 10px 14px;
  border-top: 1px solid var(--el-border-color-lighter);
}
.dots {
  display: flex;
  gap: 14px;
  flex-wrap: wrap;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  align-items: center;
}
.dot {
  width: 9px;
  height: 9px;
  border-radius: 2.5px;
  display: inline-block;
  margin-right: 5px;
  vertical-align: -1px;
}
.dot-full {
  background: var(--el-color-primary-light-9);
  box-shadow: inset 0 0 0 1px var(--el-color-primary);
}
.dot-gap {
  background: none;
  border: 1.5px dashed var(--el-border-color);
}
.dot-red {
  background: var(--el-color-danger);
}
.dot-yellow {
  background: var(--el-color-warning);
}
</style>

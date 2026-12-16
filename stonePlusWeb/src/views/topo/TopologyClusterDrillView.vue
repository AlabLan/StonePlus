<template>
  <PageHeader
    :title="cluster?.name ?? '集群详情'"
    subtitle="这个集群上跑了哪些服务集、各多少实例 —— 点卡片看服务集 × 本集群的实例明细"
  >
    <template #actions>
      <el-button
        :icon="Back"
        @click="$router.push('/topo')"
      >
        返回台账
      </el-button>
    </template>
  </PageHeader>

  <div
    v-loading="loading"
    class="page-body"
  >
    <div
      v-if="!loading && !cluster"
      class="panel"
    >
      <el-empty description="集群不存在（可能已被删除）">
        <el-button
          type="primary"
          @click="$router.push('/topo')"
        >
          返回台账
        </el-button>
      </el-empty>
    </div>

    <template v-else-if="cluster">
      <!-- 概况 -->
      <div class="meta-bar">
        <StatusTag
          :value="cluster.env"
          :meta-map="TOPO_CLUSTER_ENV_META"
        />
        <span class="cnt">成员实例 <b>{{ memberTotal }}</b></span>
        <span class="cnt">在用服务集 <b>{{ covered }}</b><template v-if="coveredCross > 0">（域外 {{ coveredCross }}）</template></span>
        <span
          class="cnt"
          :class="{ warn: gap > 0 }"
        >缺口 <b>{{ gap }}</b></span>
      </div>

      <el-alert
        v-if="!ov?.services.length"
        type="info"
        :closable="false"
        show-icon
        title="还没有服务集 — 先到「集群与服务集管理」创建，再回来加入实例"
        class="hint"
      >
        <template #default>
          <el-button
            size="small"
            @click="$router.push('/topo/config?tab=service')"
          >
            去创建服务集
          </el-button>
        </template>
      </el-alert>

      <el-alert
        v-else-if="!wallServices.length"
        type="info"
        :closable="false"
        show-icon
        title="本域还没有服务集 — 到「集群与服务集管理」创建并归属到本域，这里会出现缺口卡片"
        class="hint"
      >
        <template #default>
          <el-button
            size="small"
            @click="$router.push('/topo/config?tab=service')"
          >
            去创建服务集
          </el-button>
        </template>
      </el-alert>

      <div
        v-else-if="memberTotal === 0"
        class="hint"
      >
        <el-alert
          type="info"
          :closable="false"
          show-icon
          title="该集群还没有实例 —— 点击下方服务集卡片进入发布单元，从空态加入实例"
        />
      </div>

      <!-- 服务集卡片墙: 实卡=有实例 (任意域, 域外带域名标注), 虚卡=本域缺口 -->
      <div class="cards">
        <el-tooltip
          v-for="s in wallServices"
          :key="s.id"
          :content="cardTip(s.id)"
          placement="top"
          :show-after="150"
        >
          <button
            type="button"
            class="card"
            :class="{ gap: !cellOf(s.id) }"
            @click="goCell(s.id)"
          >
            <span
              v-if="cellOf(s.id)"
              class="dot"
              :class="dotClass(cellOf(s.id)!.stateCounts)"
            />
            <div class="card-name">
              {{ s.name }}
            </div>
            <div class="card-tags">
              <StatusTag
                :value="s.category"
                :meta-map="TOPO_SERVICE_CATEGORY_META"
              />
              <span
                v-if="isOutOfDomain(s)"
                class="dom-chip"
              >{{ s.domainName ?? '未归属' }}</span>
            </div>
            <div class="card-num">
              <template v-if="cellOf(s.id)">
                <b>{{ cellOf(s.id)!.total }}</b>
                <span class="unit">实例</span>
              </template>
              <span
                v-else
                class="gap-label"
              >缺口</span>
            </div>
          </button>
        </el-tooltip>
      </div>
      <div class="legend">
        <span><span class="dot dot-full" />实卡 = 该集群已有此服务集的实例（数字=数量；域名标注 = 跨域部署）</span>
        <span><span class="dot dot-gap" />虚卡 = 本域缺口（点击进入发布单元后可加入实例）</span>
        <span><span class="dot dot-red" />红点 = 含失败/追踪丢失</span>
        <span><span class="dot dot-yellow" />黄点 = 含停止/草稿/待确认</span>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { Back } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { getTopoOverview, sameTopoDomain, type TopoOverviewVO } from '@/api/topo'
import {
  TOPO_CLUSTER_ENV_META, TOPO_SERVICE_CATEGORY_META,
  TOPO_SLOT_RED_STATES, TOPO_SLOT_YELLOW_STATES,
  PROCESS_BUSINESS_STATE_META
} from '@/constants/enums'
import { useErrorHandler } from '@/composables/useErrorHandler'

/**
 * 集群详情页 (矩阵集群视角行头的整页展开): 该集群 × 全部服务集 的卡片墙。
 * 实卡/虚卡都指向发布单元页 (虚卡 = 空态引导加入); 数据源与矩阵共用一次 GET /topo/overview。
 */
const props = defineProps<{ clusterId: string }>()

const router = useRouter()
const { handle } = useErrorHandler()

const loading = ref(false)
const ov = ref<TopoOverviewVO | null>(null)

const load = async () => {
  loading.value = true
  try {
    ov.value = await getTopoOverview()
  } catch (e) {
    handle(e)
  } finally {
    loading.value = false
  }
}

const cluster = computed(() => ov.value?.clusters.find((c) => c.id === props.clusterId))
const cellsOfCluster = computed(() => (ov.value?.cells ?? []).filter((c) => c.clusterId === props.clusterId))
const memberTotal = computed(() => cellsOfCluster.value.reduce((n, c) => n + c.total, 0))
const covered = computed(() => cellsOfCluster.value.length)

const cellOf = (serviceId: string) =>
  cellsOfCluster.value.find((c) => c.serviceId === serviceId)

/** 实卡中与集群不同域的服务集数 (跨域部署保留展示, 统计单列) */
const coveredCross = computed(() => cellsOfCluster.value.filter((c) => {
  const s = ov.value?.services.find((sv) => sv.id === c.serviceId)
  return s != null && !sameTopoDomain(s.domainId, cluster.value?.domainId)
}).length)

/** 域外实卡标注: 与集群不同域的服务集显示其归属域名 (未归属也是"不同域"的一种) */
const isOutOfDomain = (s: { id: string; domainId?: string; domainName?: string }) =>
  cellOf(s.id) != null && !sameTopoDomain(s.domainId, cluster.value?.domainId)

/** 卡片墙 = 实卡 (任意域, 域外打域名标注) + 同域缺口虚卡; 域外零实例服务集不再出现 (2026-11-28 收敛):
 *  缺口只在"同域"网格里定义 (口径 = 单域矩阵该行的空洞), 跨域真实部署必须保留否则与成员实例数对不上 */
const wallServices = computed(() =>
  (ov.value?.services ?? []).filter((s) => cellOf(s.id) != null || sameTopoDomain(s.domainId, cluster.value?.domainId))
)

/** 缺口 = 同域且零实例 (页面显示的虚卡数) */
const gap = computed(() => wallServices.value.filter((s) => cellOf(s.id) == null).length)

const dotClass = (stateCounts?: Record<string, number>) => {
  if (!stateCounts) return ''
  const entries = Object.entries(stateCounts)
  if (entries.some(([st, n]) => n > 0 && TOPO_SLOT_RED_STATES.includes(st))) return 'dot-red'
  if (entries.some(([st, n]) => n > 0 && TOPO_SLOT_YELLOW_STATES.includes(st))) return 'dot-yellow'
  return 'dot-full'
}

const cardTip = (serviceId: string) => {
  const s = ov.value?.services.find((sv) => sv.id === serviceId)
  const svc = s?.name ?? serviceId
  const c = cellOf(serviceId)
  if (!c) return `${svc} 在本集群暂无实例，点击进入发布单元加入`
  const domSuffix = s && isOutOfDomain(s) ? `（域外：${s.domainName ?? '未归属'}）` : ''
  const parts = Object.entries(c.stateCounts ?? {})
    .filter(([, n]) => n > 0)
    .map(([st, n]) => `${PROCESS_BUSINESS_STATE_META[st as keyof typeof PROCESS_BUSINESS_STATE_META]?.label ?? st} ${n}`)
  return `${svc}${domSuffix} · ${c.total} 实例（${parts.join(' · ') || '无业务态数据'}）`
}

const goCell = (serviceId: string) => {
  void router.push(`/topo/clusters/${props.clusterId}/services/${serviceId}`)
}

onMounted(load)
// 集群间切换 (面包屑/直链) → 重查
watch(() => props.clusterId, () => void load())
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
}
.panel {
  background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  padding: 28px;
}
.cards {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  gap: 12px;
}
.card {
  position: relative;
  text-align: left;
  background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  padding: 14px 16px 12px;
  cursor: pointer;
  transition: box-shadow 0.15s, border-color 0.15s, transform 0.15s;
}
.card:hover {
  border-color: var(--el-color-primary-light-5);
  box-shadow: 0 2px 10px rgba(0, 0, 0, 0.06);
  transform: translateY(-1px);
}
.card.gap {
  border-style: dashed;
  background: none;
}
.card.gap:hover {
  border-color: var(--el-color-primary);
}
.card-name {
  font-weight: 600;
  font-size: 14px;
  margin-bottom: 6px;
  word-break: break-all;
}
.card-tags {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 6px;
}
.dom-chip {
  font-size: 11px;
  color: var(--el-color-primary);
  border: 1px solid var(--el-color-primary-light-5);
  border-radius: 4px;
  padding: 0 6px;
  line-height: 18px;
  white-space: nowrap;
  max-width: 120px;
  overflow: hidden;
  text-overflow: ellipsis;
}
.card-num {
  margin-top: 8px;
  display: flex;
  align-items: baseline;
  gap: 5px;
}
.card-num b {
  font-size: 20px;
  font-variant-numeric: tabular-nums;
}
.card-num .unit {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.card-num .gap-label {
  font-size: 12.5px;
  color: var(--el-text-color-placeholder);
}
.dot {
  position: absolute;
  top: 10px;
  right: 10px;
  width: 9px;
  height: 9px;
  border-radius: 50%;
  display: inline-block;
}
.dot.dot-full {
  background: var(--el-color-success);
}
.dot.dot-red {
  background: var(--el-color-danger);
}
.dot.dot-yellow {
  background: var(--el-color-warning);
}
.dot.dot-gap {
  border: 1.5px dashed var(--el-border-color);
}
.legend {
  display: flex;
  gap: 16px;
  flex-wrap: wrap;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  align-items: center;
  padding: 12px 2px;
}
.legend .dot {
  position: static;
  margin-right: 5px;
  vertical-align: -1px;
  border-radius: 50%;
}
</style>

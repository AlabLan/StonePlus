<template>
  <PageHeader
    :title="task?.name || '重启单详情'"
    :subtitle="headerSubtitle"
  >
    <template #actions>
      <!-- ============ 操作条 (按状态机精确切换, 全部写操作 restart:operate) ============ -->
      <el-button
        v-if="task && task.status === 'DRAFT'"
        v-permission="'restart:operate'"
        type="primary"
        @click="onStart"
      >
        开始重启
      </el-button>
      <el-button
        v-if="task && task.status === 'RUNNING'"
        v-permission="'restart:operate'"
        type="danger"
        plain
        @click="onCancel"
      >
        终止
      </el-button>
      <el-button
        v-if="task && isTaskTerminal"
        v-permission="'restart:operate'"
        type="danger"
        plain
        @click="onDelete"
      >
        删除
      </el-button>
      <el-button
        :icon="Refresh"
        @click="refresh"
      >
        刷新
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <!-- ============ 摘要 ============ -->
    <el-descriptions
      v-if="task"
      :column="4"
      border
      class="task-summary"
      size="small"
    >
      <el-descriptions-item label="状态">
        <StatusTag
          :value="task.status"
          :meta-map="RESTART_TASK_STATUS_META"
        />
      </el-descriptions-item>
      <el-descriptions-item label="操作人">
        {{ task.operator || '-' }}
      </el-descriptions-item>
      <el-descriptions-item label="范围">
        {{ scopeSummary }}
      </el-descriptions-item>
      <el-descriptions-item label="重启单元">
        {{ task.batchCount }} 个 · 验证 {{ task.verifyProbeCount }} 次
      </el-descriptions-item>
      <el-descriptions-item label="滚动间隔">
        {{ rollingIntervalLabel }}
      </el-descriptions-item>
      <el-descriptions-item label="停止策略">
        {{ stopPolicyLabel }}
      </el-descriptions-item>
      <el-descriptions-item label="起止">
        {{ startFinishText }}
      </el-descriptions-item>
      <el-descriptions-item label="耗时">
        <span
          v-if="runningElapsedMs != null"
          class="running-elapsed"
        >{{ formatDuration(runningElapsedMs) }}</span>
        <span v-else-if="isTaskTerminal && task.durationMs">{{ formatDuration(task.durationMs) }}</span>
        <span
          v-else
          class="muted"
        >-</span>
      </el-descriptions-item>
      <el-descriptions-item
        v-if="isTaskTerminal"
        label="结果"
        :span="2"
      >
        <span class="result-success">成功 {{ task.successCount }}</span>
        <span
          v-if="task.failedCount > 0"
          class="result-failed"
        > · 失败 {{ task.failedCount }}</span>
        <span
          v-if="task.skippedCount > 0"
          class="muted"
        > · 跳过 {{ task.skippedCount }}</span>
        <span
          v-if="task.cancelledCount > 0"
          class="muted"
        > · 取消 {{ task.cancelledCount }}</span>
      </el-descriptions-item>
      <el-descriptions-item
        v-if="task.errorMessage"
        label="重启信息"
        :span="2"
      >
        <span class="result-failed">{{ task.errorMessage }}</span>
      </el-descriptions-item>
    </el-descriptions>

    <!-- ============ 批次进度条 (重启单元 chip + 当前行级进度) ============ -->
    <div
      v-if="batches.length"
      class="batch-bar"
    >
      <div
        v-for="b in batches"
        :key="b.id"
        class="batch-chip"
        :class="`is-${b.status.toLowerCase()}`"
      >
        <span
          class="batch-chip__dot"
          aria-hidden="true"
        />
        <span class="batch-chip__title">
          批次 {{ b.seq }}<template v-if="b.name"> · {{ b.name }}</template>
        </span>
        <span class="batch-chip__meta">
          {{ b.itemCount }} 台
        </span>
        <span
          v-if="progressText(b)"
          class="batch-chip__progress"
        >{{ progressText(b) }}</span>
        <el-tag
          size="small"
          effect="light"
          :type="batchTagType(b.status)"
        >
          {{ batchStatusLabel(b.status) }}
        </el-tag>
      </div>
    </div>

    <!-- ============ 行筛选: 状态 chip 条 + 批次下拉 ============ -->
    <StatusChipBar
      v-if="items.length > 0"
      :model-value="chipStatus"
      :meta="ROW_CHIP_META"
      :counts="rowCounts"
      @update:model-value="onChipStatus"
    />
    <div
      v-if="items.length > 0"
      class="filter-row"
    >
      <el-select
        v-model="batchFilter"
        clearable
        size="small"
        placeholder="全部批次"
        class="filter-select"
      >
        <el-option
          v-for="b in batches"
          :key="b.id"
          :label="batchOptionLabel(b)"
          :value="b.id"
        />
      </el-select>
    </div>

    <!-- ============ 实例行状态表 (客户端分页护栏: 一次拉全 ≤200 行) ============ -->
    <el-table
      v-loading="loading && items.length === 0"
      :data="pagedItems"
      row-key="id"
    >
      <el-table-column
        label="操作"
        width="110"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            link
            type="primary"
            size="small"
            @click="openRowDrawer(row as RestartItemVO)"
          >
            详情
          </el-button>
          <el-button
            link
            type="primary"
            size="small"
            @click="openProcessDrawer(row as RestartItemVO)"
          >
            进程
          </el-button>
        </template>
      </el-table-column>
      <el-table-column
        label="实例"
        min-width="160"
      >
        <template #default="{ row }">
          <div class="cell-main">
            {{ row.processName || row.processId || '-' }}
          </div>
          <div class="cell-sub">
            {{ row.ip || '-' }}
          </div>
        </template>
      </el-table-column>
      <el-table-column
        label="所在集群"
        min-width="120"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          {{ (row.clusters ?? []).join('、') || '未分组' }}
        </template>
      </el-table-column>
      <el-table-column
        label="批次"
        width="70"
      >
        <template #default="{ row }">
          <span :title="batchTitle(row.batchId)">{{ batchSeq(row.batchId) ?? '-' }}</span>
        </template>
      </el-table-column>
      <el-table-column
        label="状态 · 阶段全景"
        width="200"
      >
        <template #default="{ row }">
          <StatusTag
            :value="row.status"
            :meta-map="RESTART_ITEM_STATUS_META"
          />
          <div class="stage-chain">
            <el-tooltip
              v-for="node in stageChain(row as RestartItemVO)"
              :key="node.stage"
              :content="stageTooltip(row as RestartItemVO, node)"
              placement="top"
              effect="dark"
            >
              <span
                class="stage-pill"
                :class="`is-${node.status}`"
              >{{ stageShort(node.stage) }}<b>{{ stageMark(node.status) }}</b></span>
            </el-tooltip>
          </div>
        </template>
      </el-table-column>
      <el-table-column
        label="失败原因"
        min-width="170"
      >
        <template #default="{ row }">
          <el-tooltip
            v-if="row.status === 'FAILED' && row.errorCategory"
            :content="failureTooltip(row as RestartItemVO)"
            placement="top"
            effect="dark"
          >
            <el-tag
              type="danger"
              size="small"
            >
              {{ errorCategoryLabel(row.errorCategory) }}
            </el-tag>
          </el-tooltip>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="耗时"
        width="100"
      >
        <template #default="{ row }">
          <span v-if="row.durationMs">{{ formatDuration(row.durationMs) }}</span>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
    </el-table>

    <el-empty
      v-if="!loading && items.length === 0"
      description="暂无实例行"
    />

    <!-- 客户端分页 (筛选后的行集切片; 行数护栏 200 = 单张重启单上限, 不需要后端分页) -->
    <el-pagination
      v-model:current-page="rowPage.current"
      v-model:page-size="rowPage.size"
      class="row-pagination"
      layout="total, sizes, prev, pager, next"
      :total="filteredItems.length"
      :page-sizes="[10, 20, 50, 100]"
    />
  </div>

  <!-- ============ 单台执行详情抽屉 (阶段时间线 + 命令日志证据) ============ -->
  <el-drawer
    v-model="rowDrawerVisible"
    size="720px"
    :title="rowDrawerTitle"
    :close-on-click-modal="false"
  >
    <div
      v-loading="rowDrawerLoading"
      class="row-drawer"
    >
      <template v-if="drawerRow">
        <!-- 实例身份头 -->
        <el-descriptions
          :column="2"
          size="small"
          border
          class="drawer-head"
        >
          <el-descriptions-item label="状态">
            <StatusTag
              :value="drawerRow.status"
              :meta-map="RESTART_ITEM_STATUS_META"
            />
            <span
              v-if="drawerRow.failStage"
              class="muted"
            >失败于「{{ stageLabel(drawerRow.failStage) }}」</span>
          </el-descriptions-item>
          <el-descriptions-item label="批次">
            {{ batchTitle(drawerRow.batchId) || '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="部署路径">
            <span class="mono">{{ drawerRow.deployPath || '-' }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="耗时">
            {{ drawerRow.durationMs ? formatDuration(drawerRow.durationMs) : '-' }}
          </el-descriptions-item>
        </el-descriptions>

        <!-- 阶段时间线 (stage_states_json: 三阶段 status/起止) -->
        <div class="drawer-section-title">
          阶段时间线
        </div>
        <el-timeline
          v-if="drawerStageNodes.length"
          class="stage-timeline"
        >
          <el-timeline-item
            v-for="node in drawerStageNodes"
            :key="node.stage"
            :type="timelineItemType(node.status)"
            :hollow="node.status === 'PENDING' || node.status === 'RUNNING'"
            :timestamp="node.timeText"
          >
            <span class="stage-node-name">{{ stageLabel(node.stage) }}</span>
            <el-tag
              size="small"
              :type="stageTagType(node.status)"
            >
              {{ STAGE_STATUS_LABEL[node.status] }}
            </el-tag>
            <span
              v-if="node.error"
              class="row-error"
            >{{ node.error }}</span>
          </el-timeline-item>
        </el-timeline>
        <span
          v-else
          class="muted"
        >尚未开始执行</span>

        <!-- 命令日志 (只读; USER 命令已脱敏; stdout/stderr 分区同显) -->
        <div class="drawer-section-title">
          命令日志
          <span class="muted">USER 命令已脱敏 (密码等敏感值抹除)</span>
        </div>
        <template v-if="logEntries(drawerRow.id).length">
          <div
            v-for="(entry, index) in logEntries(drawerRow.id)"
            :key="index"
            class="log-entry"
          >
            <div class="log-head">
              <el-tag
                size="small"
                :type="entry.source === 'USER' ? 'warning' : 'info'"
              >
                {{ entry.source === 'USER' ? '用户命令' : '平台命令' }}
              </el-tag>
              <span class="log-stage">{{ stageLabel(entry.stage) }}</span>
              <span :class="entry.exitCode === 0 ? 'log-ok' : 'log-fail'">
                exit {{ entry.exitCode ?? '-' }}
              </span>
              <span class="muted">{{ formatDuration(entry.durationMs) }}</span>
            </div>
            <pre class="log-command">{{ entry.command }}</pre>
            <pre
              v-if="entry.stdoutTail"
              class="log-output"
            >{{ entry.stdoutTail }}</pre>
            <pre
              v-if="entry.stderrTail"
              class="log-output log-output--err"
            >{{ entry.stderrTail }}</pre>
          </div>
        </template>
        <span
          v-else
          class="muted"
        >该行没有命令记录</span>
      </template>
    </div>
  </el-drawer>

  <!-- ============ 进程现状抽屉 (实时, 与进程纳管清单同口径 — 非重启单冻结快照) ============ -->
  <el-drawer
    v-model="processDrawerVisible"
    size="520px"
    :title="processDrawerTitle"
    :close-on-click-modal="false"
  >
    <div
      v-loading="processLoading"
      class="row-drawer"
    >
      <template v-if="processInfo">
        <el-descriptions
          :column="2"
          size="small"
          border
        >
          <el-descriptions-item label="状态">
            <StatusTag
              :value="processInfo.businessState"
              :meta-map="PROCESS_BUSINESS_STATE_META"
            />
            <el-tag
              v-if="processInfo.debugRunning === true"
              size="small"
              type="warning"
              effect="dark"
              class="debug-tag"
            >
              DEBUG
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="服务名">
            {{ processInfo.name }}
          </el-descriptions-item>
          <el-descriptions-item label="部署主机">
            {{ processInfo.hostIp || '未知主机' }}
          </el-descriptions-item>
          <el-descriptions-item label="启动账号">
            {{ processInfo.username ?? '-' }}
          </el-descriptions-item>
          <el-descriptions-item
            label="部署路径"
            :span="2"
          >
            <span class="mono">{{ processInfo.deployPath || '-' }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="监听端口">
            <ListeningPortChips
              :state="processInfo.businessState"
              :ports="processInfo.listeningPorts"
            />
          </el-descriptions-item>
          <el-descriptions-item label="最近探活">
            <TimeDisplay
              v-if="processInfo.lastHealthCheckAt"
              :iso="processInfo.lastHealthCheckAt"
            />
            <span
              v-else
              class="muted"
            >从未探活</span>
          </el-descriptions-item>
          <el-descriptions-item label="主进程 PID">
            <span
              v-if="processInfo.mainPid"
              class="mono"
            >{{ processInfo.mainPid }}</span>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
        </el-descriptions>
        <p class="muted process-note">
          实时数据, 随探活/启停变化; 重启单执行后此处反映最新实况。
        </p>
      </template>
      <span
        v-else-if="processMissing"
        class="muted"
      >纳管记录已不存在 (该实例可能已从进程纳管删除)</span>
      <span
        v-else
        class="muted"
      >{{ processLoading ? '加载中…' : '加载失败, 点「刷新」重试' }}</span>
    </div>
    <template #footer>
      <el-button
        type="primary"
        plain
        :loading="processLoading"
        :disabled="!processRow"
        @click="probeAndRefresh"
      >
        探活并刷新
      </el-button>
      <el-button
        :disabled="!processInfo"
        @click="goProcessDetail"
      >
        打开进程详情页
      </el-button>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
/**
 * 重启单详情页 (SPEC_RESTART §6.3) — 发版详情页的裁剪复刻:
 * 摘要 descriptions + 批次进度 chip 条 + StatusChipBar 行筛选 + 客户端分页护栏
 * (一次拉全 ≤200 行) + 「详情」右侧抽屉懒加载行明细 (三阶段时间线/命令日志) + 终态自停轮询。
 *
 * <p>与发版详情的差: 无两段进度带 (单段: 开始重启即全链)、无分发/回滚/重建按钮、
 * 无版本链列 (重启不改版本)、无解析/备份证据块 (不动文件)。
 * 操作条与后端状态机一一对应: DRAFT 开始重启/删除 · RUNNING 终止 · 终态 删除。
 * 确认文案红线: 停止进程窗口说明。
 */
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import StatusChipBar from '@/components/common/StatusChipBar.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import ListeningPortChips from '@/components/business/ListeningPortChips.vue'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { useOptions } from '@/composables/useOptions'
import {
  cancelRestartTask,
  deleteRestartTask,
  getRestartItem,
  getRestartTask,
  pageRestartItems,
  startRestartTask,
  type RestartBatchVO,
  type RestartItemDetailVO,
  type RestartItemVO,
  type RestartStageStates,
  type RestartTaskDetailVO
} from '@/api/restart'
import { getProcess, healthCheckProcess, type ProcessManagedVO } from '@/api/process'
import {
  PROCESS_BUSINESS_STATE_META,
  RESTART_BATCH_STATUS_META,
  RELEASE_ERROR_CATEGORY_META,
  RESTART_ITEM_STATUS_META,
  RESTART_STAGE_META,
  RESTART_TASK_IN_FLIGHT_STATUSES,
  RESTART_TASK_STATUS_META,
  RESTART_TASK_TERMINAL_STATUSES,
  ROLLING_INTERVAL_LABEL,
  RELEASE_STOP_MODE_LABEL,
  type ReleaseErrorCategory,
  type ReleaseRollingInterval,
  type RestartStage
} from '@/constants/enums'
import { buildScopeSummary, shouldRefetchRowDetail } from '@/utils/releaseDetail'
import { describeRollingInterval } from '@/utils/releaseWizard'
import { formatUtc } from '@/utils/datetime'
import { useSettingsStore } from '@/stores/settings'

const props = defineProps<{ taskId: string }>()
const router = useRouter()
const { handle } = useErrorHandler()
const settings = useSettingsStore()

// ============== 轮询 (2s, 在途自启/终态自停 — useReleasePolling 同款节奏) ==============

const detail = ref<RestartTaskDetailVO | null>(null)
const items = ref<RestartItemVO[]>([])
const loading = ref(false)
const POLL_INTERVAL_MS = 2000
let pollTimer: ReturnType<typeof setInterval> | null = null
let polling = false

const task = computed(() => detail.value?.task ?? null)
const batches = computed(() => detail.value?.batches ?? [])

const isTaskTerminal = computed(
  () => task.value != null && RESTART_TASK_TERMINAL_STATUSES.has(task.value.status)
)

async function refetch() {
  try {
    detail.value = await getRestartTask(props.taskId)
    const rows = await pageRestartItemsAll(props.taskId)
    items.value = rows
    syncPolling()
  } catch (e) {
    handle(e)
  } finally {
    loading.value = false
  }
}

async function pageRestartItemsAll(restartId: string): Promise<RestartItemVO[]> {
  // 一次拉全 (≤200 行护栏), size 500 覆盖上限
  const r = await pageRestartItems(restartId, { current: 1, size: 500 })
  return r.records
}

function start() {
  if (pollTimer === null) {
    pollTimer = setInterval(() => {
      if (!polling) {
        polling = true
        void refetch().finally(() => {
          polling = false
        })
      }
    }, POLL_INTERVAL_MS)
  }
}

function syncPolling() {
  const inFlight = task.value != null && RESTART_TASK_IN_FLIGHT_STATUSES.has(task.value.status)
  if (inFlight && pollTimer === null) start()
  if (!inFlight && pollTimer !== null) stop()
}

function stop() {
  if (pollTimer !== null) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

/** 页头副标题 = 身份一行消歧: 服务集 · 滚动重启 */
const headerSubtitle = computed(() => {
  const t = task.value
  if (!t) return ''
  return `${t.serviceName || '-'} · 滚动重启 ${t.totalCount} 台`
})

// ============== 批次辅助 (chip 进度 / 行表批次列 / 筛选下拉) ==============

const batchById = computed(() => new Map(batches.value.map((b) => [b.id, b])))

function batchSeq(batchId: string | undefined): number | null {
  const b = batchId ? batchById.value.get(batchId) : undefined
  return b?.seq ?? null
}

function batchTitle(batchId: string | undefined): string {
  const b = batchId ? batchById.value.get(batchId) : undefined
  if (!b) return ''
  return `批次 ${b.seq}${b.name ? ` · ${b.name}` : ''}`
}

function batchOptionLabel(b: RestartBatchVO): string {
  return `批次 ${b.seq}${b.name ? ` · ${b.name}` : ''} (${b.itemCount} 台)`
}

function batchStatusLabel(status: string): string {
  return RESTART_BATCH_STATUS_META[status]?.label ?? status
}

function batchTagType(status: string) {
  return RESTART_BATCH_STATUS_META[status]?.tagType ?? 'info'
}

/** 批次行级进度 (success/total 从 items 实时统计); PENDING 批还没有进度可看 */
const batchProgress = computed(() =>
  items.value.reduce((acc, item) => {
    if (!item.batchId) return acc
    const p = acc.get(item.batchId) ?? { success: 0, failed: 0, total: 0 }
    p.total++
    if (item.status === 'SUCCESS') p.success++
    if (item.status === 'FAILED') p.failed++
    acc.set(item.batchId, p)
    return acc
  }, new Map<string, { success: number; failed: number; total: number }>())
)

function progressText(b: RestartBatchVO): string {
  if (b.status === 'PENDING') return ''
  const p = batchProgress.value.get(b.id)
  if (!p || p.total === 0) return ''
  const base = `${p.success}/${p.total} 成功`
  return p.failed > 0 ? `${base} · ${p.failed} 失败` : base
}

// ============== 摘要辅助 ==============

const rollingIntervalLabel = computed(() =>
  ROLLING_INTERVAL_LABEL[(task.value?.rollingIntervalSeconds ?? 0) as ReleaseRollingInterval]
    ?? `${task.value?.rollingIntervalSeconds ?? 0}s`
)

const stopPolicyLabel = computed(() => {
  const t = task.value
  if (!t) return '-'
  const mode = (t.stopMode === 'GRACEFUL' || t.stopMode === 'FORCE')
    ? RELEASE_STOP_MODE_LABEL[t.stopMode]
    : '跟随默认 (优雅)'
  const observe = t.stopObserveSeconds != null
    ? (t.stopObserveSeconds === 0 ? '单轮裁决' : `观察窗 ${t.stopObserveSeconds}s`)
    : ''
  return observe ? `${mode} · ${observe}` : mode
})

/** 集群 id → 名 (options 通道, 失败静默降级为不带名) */
const { items: clusterItems } = useOptions('topo-cluster')
const clusterNameOf = (id: string) => clusterItems.value.find((c) => c.id === id)?.label ?? null

/** 冻结台数: items 一次拉全必有 (≤200 护栏), 空时退回冻结时点数 */
const scopeItemCount = computed(() => items.value.length || task.value?.totalCount || 0)
const scopeSummary = computed(() =>
  buildScopeSummary(task.value?.scopeType, task.value?.scopeJson, scopeItemCount.value, clusterNameOf)
)

const startFinishText = computed(() => {
  const t = task.value
  if (!t?.startedAt) return '-'
  const start = formatUtc(t.startedAt, settings.timezone, 'MM-DD HH:mm')
  const end = t.finishedAt ? formatUtc(t.finishedAt, settings.timezone, 'MM-DD HH:mm') : ''
  return end ? `${start} ~ ${end}` : `${start} ~`
})

// ============== 行筛选 (状态 chip 条 + 批次下拉; 纯前端 + 客户端分页) ==============

/** chip 条顺序 = 关注优先序 (需要人处理的在前) */
const ROW_CHIP_META: Record<string, { label: string; tagType: string }> = {
  FAILED: RESTART_ITEM_STATUS_META.FAILED,
  RUNNING: RESTART_ITEM_STATUS_META.RUNNING,
  PENDING: RESTART_ITEM_STATUS_META.PENDING,
  SUCCESS: RESTART_ITEM_STATUS_META.SUCCESS,
  SKIPPED: RESTART_ITEM_STATUS_META.SKIPPED,
  CANCELLED: RESTART_ITEM_STATUS_META.CANCELLED
}

const statusFilterValues = ref<string[]>([])
const batchFilter = ref('')

const rowCounts = computed<Record<string, number>>(() => {
  const counts: Record<string, number> = {}
  for (const row of items.value) {
    counts[row.status] = (counts[row.status] ?? 0) + 1
  }
  return counts
})

/** chip 条 ↔ 状态过滤值的双向桥接 (chip 单选; '' = 全部) */
const chipStatus = computed(() =>
  statusFilterValues.value.length === 1 ? statusFilterValues.value[0] : ''
)

function onChipStatus(key: string) {
  statusFilterValues.value = key ? [key] : []
  rowPage.value.current = 1
}

const filteredItems = computed(() =>
  items.value.filter((row) => {
    if (statusFilterValues.value.length > 0 && !statusFilterValues.value.includes(row.status)) {
      return false
    }
    if (batchFilter.value && row.batchId !== batchFilter.value) {
      return false
    }
    return true
  })
)

/** 客户端分页切片 — 筛选/行集变化时回到第一页 */
const rowPage = ref({ current: 1, size: 20 })
const pagedItems = computed(() => {
  const start = (rowPage.value.current - 1) * rowPage.value.size
  return filteredItems.value.slice(start, start + rowPage.value.size)
})
watch([statusFilterValues, batchFilter], () => {
  rowPage.value.current = 1
})
watch(items, () => {
  const maxPage = Math.max(1, Math.ceil(filteredItems.value.length / rowPage.value.size))
  if (rowPage.value.current > maxPage) {
    rowPage.value.current = 1
  }
})

// ============== 行列辅助 ==============

function stageLabel(stage: string | null | undefined): string {
  if (!stage) return ''
  return RESTART_STAGE_META[stage as RestartStage] ?? stage
}

/** 行级三阶段胶囊链 (数据源 stage_states_json; 缺席 = 待执行) */
const STAGE_ORDER: RestartStage[] = ['STOP', 'START', 'VERIFY']
const STAGE_STATUS_LABEL: Record<string, string> = {
  SUCCESS: '已完成',
  RUNNING: '进行中',
  FAILED: '失败',
  PENDING: '待执行'
}

interface StageChainNode {
  stage: RestartStage
  status: 'SUCCESS' | 'RUNNING' | 'FAILED' | 'PENDING'
}

function parseStageStates(raw: string | null | undefined): RestartStageStates {
  if (!raw || !raw.trim()) return {}
  try {
    return JSON.parse(raw) as RestartStageStates
  } catch {
    return {}
  }
}

function stageChain(row: RestartItemVO): StageChainNode[] {
  const states = parseStageStates(row.stageStatesJson)
  return STAGE_ORDER.map((stage) => ({
    stage,
    status: states[stage]?.status ?? 'PENDING'
  }))
}
function stageShort(stage: RestartStage): string {
  return RESTART_STAGE_META[stage] ?? stage
}
function stageMark(status: StageChainNode['status']): string {
  return status === 'SUCCESS' ? '✓' : status === 'RUNNING' ? '●' : status === 'FAILED' ? '✗' : '○'
}
function stageTooltip(row: RestartItemVO, node: StageChainNode): string {
  const state = parseStageStates(row.stageStatesJson)[node.stage]
  const time = state?.startedAt
    ? `${formatUtc(state.startedAt, settings.timezone, 'HH:mm:ss')}${state.finishedAt
        ? ` ~ ${formatUtc(state.finishedAt, settings.timezone, 'HH:mm:ss')}` : ''}`
    : ''
  const err = row.failStage === node.stage && row.errorMessage ? ` · ${row.errorMessage}` : ''
  return `${stageLabel(node.stage)}: ${STAGE_STATUS_LABEL[node.status]}${time ? ` (${time})` : ''}${err}`
}

function errorCategoryLabel(category: string): string {
  return RELEASE_ERROR_CATEGORY_META[category as ReleaseErrorCategory]?.label ?? category
}

function failureTooltip(row: RestartItemVO): string {
  const head = row.failStage ? `失败于「${stageLabel(row.failStage)}」阶段` : '失败原因'
  return row.errorMessage ? `${head}: ${row.errorMessage}` : head
}

// ============== 运行中动态耗时 (1s tick) ==============

const nowTick = ref(Date.now())
let tickTimer: ReturnType<typeof setInterval> | null = null

const runningElapsedMs = computed<number | null>(() => {
  const t = task.value
  if (!t || !RESTART_TASK_IN_FLIGHT_STATUSES.has(t.status) || !t.startedAt) return null
  const started = Date.parse(t.startedAt)
  if (Number.isNaN(started)) return null
  return Math.max(0, nowTick.value - started)
})

onMounted(() => {
  tickTimer = setInterval(() => {
    nowTick.value = Date.now()
  }, 1000)
})

onUnmounted(() => {
  if (tickTimer) clearInterval(tickTimer)
  stop()
})

// ============== 单台执行详情抽屉 (懒加载行明细: 阶段时间线 / 命令日志) ==============
//
// 缓存口径 (2026-11-27 彻底修, shouldRefetchRowDetail): 缓存记录「取数时的行状态」,
// 状态推进或行在途 (RUNNING) 一律重取 — 命令日志/阶段全景随执行推进增长,
// 只认 id 的缓存会把早期快照冻结到终态页。
// drawerRow 存行 id、行对象从轮询 items 实时派生 — 抽屉头部状态/阶段随执行推进。

const detailCache = ref<Record<string, RestartItemDetailVO & { __statusAtFetch?: string }>>({})
const rowDrawerVisible = ref(false)
/** 抽屉当前行 id (行对象经 drawerRow 从轮询 items 派生, 与执行进度同源) */
const drawerRowId = ref<string | null>(null)
const rowDrawerLoading = ref(false)
/** 抽屉在途明细 2s 重取定时器 (关抽屉/卸载清理) */
let detailPollTimer: ReturnType<typeof setInterval> | null = null

/** 抽屉行 = 轮询 items 里同 id 的最新行 (轮询推进时自动跟随) */
const drawerRow = computed<RestartItemVO | null>(() => {
  if (!drawerRowId.value) return null
  return items.value.find(r => r.id === drawerRowId.value) ?? null
})

const rowDrawerTitle = computed(() => {
  const r = drawerRow.value
  return r ? `执行详情 — ${r.processName || r.processId} · ${r.ip || '-'}` : '执行详情'
})

function openRowDrawer(row: RestartItemVO) {
  drawerRowId.value = row.id
  rowDrawerVisible.value = true
  void ensureRowDetail(row)
}

/** 明细取数: 行在途/状态推进/无缓存 → 拉取并覆盖缓存 (幂等) */
async function ensureRowDetail(row: RestartItemVO) {
  const cached = detailCache.value[row.id]
  if (!shouldRefetchRowDetail(cached?.__statusAtFetch, row.status)) return
  if (rowDrawerLoading.value) return
  rowDrawerLoading.value = true
  try {
    const d = await getRestartItem(props.taskId, row.id)
    detailCache.value = { ...detailCache.value, [row.id]: { ...d, __statusAtFetch: row.status } }
  } catch (e) {
    handle(e)
  } finally {
    rowDrawerLoading.value = false
  }
}

/** 抽屉开着且行在途: 2s 定时重取明细 (命令日志在增长); 关抽屉即清定时器 */
watch(rowDrawerVisible, (visible) => {
  if (detailPollTimer) {
    clearInterval(detailPollTimer)
    detailPollTimer = null
  }
  if (!visible) return
  const pull = () => {
    const row = drawerRow.value
    if (row && row.status === 'RUNNING') void ensureRowDetail(row)
  }
  pull()
  detailPollTimer = setInterval(pull, 2000)
})
onUnmounted(() => {
  if (detailPollTimer) clearInterval(detailPollTimer)
})

/** 抽屉阶段时间线: stage_states_json 三阶段固定顺序, 未开始的阶段也列出 (空心 = 待执行) */
interface DrawerStageNode {
  stage: RestartStage
  status: StageChainNode['status']
  timeText: string
  error?: string
}

const drawerStageNodes = computed<DrawerStageNode[]>(() => {
  const row = drawerRow.value
  if (!row) return []
  const states = parseStageStates(row.stageStatesJson)
  return STAGE_ORDER.map((stage) => {
    const s = states[stage]
    const timeText = s?.startedAt
      ? `${formatUtc(s.startedAt, settings.timezone, 'HH:mm:ss')}${s.finishedAt
          ? ` ~ ${formatUtc(s.finishedAt, settings.timezone, 'HH:mm:ss')}` : ''}`
      : ''
    return {
      stage,
      status: s?.status ?? 'PENDING',
      timeText,
      error: row.failStage === stage && row.errorMessage ? row.errorMessage : undefined
    }
  })
})

function timelineItemType(status: StageChainNode['status']): 'success' | 'danger' | 'primary' | 'info' {
  return status === 'SUCCESS' ? 'success'
    : status === 'FAILED' ? 'danger'
      : status === 'RUNNING' ? 'primary' : 'info'
}
function stageTagType(status: StageChainNode['status']): 'success' | 'danger' | 'primary' | 'info' {
  return timelineItemType(status)
}

/** 缓存取值: 剥离内部口径字段 __statusAtFetch, 返回纯明细 VO */
function rowDetail(itemId: string): RestartItemDetailVO | null {
  const { __statusAtFetch: _drop, ...vo } = detailCache.value[itemId] ?? {}
  return _drop !== undefined || Object.keys(vo).length ? vo as RestartItemDetailVO : null
}

function parseJson<T>(raw: string | null | undefined): T | null {
  if (!raw || !raw.trim()) return null
  try {
    return JSON.parse(raw) as T
  } catch {
    return null
  }
}

/** commandLog = ReleaseCommandLog.Entry[] (USER 已脱敏 / PLATFORM 原样) */
interface RestartCommandEntry {
  stage?: string
  command?: string
  exitCode?: number | null
  stdoutTail?: string | null
  stderrTail?: string | null
  durationMs?: number
  source?: string
}

function logEntries(itemId: string): RestartCommandEntry[] {
  return parseJson<RestartCommandEntry[]>(rowDetail(itemId)?.commandLog) ?? []
}

// ============== 进程现状抽屉 (实时) ==============

const processDrawerVisible = ref(false)
const processRow = ref<RestartItemVO | null>(null)

const processDrawerTitle = computed(() => {
  const r = processRow.value
  return r ? `进程现状 — ${r.processName || r.processId} · ${r.ip || '-'}` : '进程现状'
})

function openProcessDrawer(row: RestartItemVO) {
  processRow.value = row
  processDrawerVisible.value = true
  void loadProcessInfo()
}

const processInfo = ref<ProcessManagedVO | null>(null)
const processLoading = ref(false)
const processMissing = ref(false)

async function loadProcessInfo() {
  const pid = processRow.value?.processId
  if (!pid) return
  processLoading.value = true
  processMissing.value = false
  try {
    processInfo.value = await getProcess(pid)
  } catch (e) {
    processInfo.value = null
    // 仅「进程纳管不存在」(30_070) 归为记录被删; 网络/权限错误照常弹提示
    if (e instanceof Error && e.message.includes('进程纳管不存在')) {
      processMissing.value = true
    } else {
      handle(e)
    }
  } finally {
    processLoading.value = false
  }
}

/** 探活并刷新 — 先同步探活再拉最新纳管实况; 探活失败不阻断刷新 */
async function probeAndRefresh() {
  const pid = processRow.value?.processId
  if (!pid || processLoading.value) return
  processLoading.value = true
  try {
    await healthCheckProcess(pid)
  } catch (e) {
    handle(e)
  }
  await loadProcessInfo()
}

function goProcessDetail() {
  if (processInfo.value?.id) {
    router.push(`/process/detail/${processInfo.value.id}`)
  }
}

// ============== 动作 ==============

/** 手动刷新: 列表 + 抽屉明细缓存一并清 (终态行缓存同样作废, 重开抽屉即取最新) */
function refresh() {
  detailCache.value = {}
  void refetch()
}

/** 开始重启 (DRAFT→RUNNING; 红线文案: 先停止现有进程) */
async function onStart() {
  const t = task.value
  if (!t) return
  try {
    await ElMessageBox.confirm(
      `将按 ${t.batchCount} 个重启单元滚动重启 ${t.totalCount ?? items.value.length} 个实例, ` +
        `${describeRollingInterval(t.rollingIntervalSeconds, '重启单元')}。` +
        '重启会先停止现有进程再启动, 期间服务不可用约几十秒 (停止+启动窗口)。确定开始重启?',
      '开始重启',
      { confirmButtonText: '开始重启', cancelButtonText: '再想想', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await startRestartTask(props.taskId)
    ElMessage.success('已开始重启')
    start()
  } catch (e) {
    handle(e)
  }
}

async function onCancel() {
  try {
    await ElMessageBox.confirm(
      '在途实例将在下一个检查点退出, 排队实例立即取消; 终止后重启单进入已取消终态, 不可恢复。确定终止?',
      '终止重启',
      { confirmButtonText: '终止', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await cancelRestartTask(props.taskId)
    ElMessage.success('已终止')
    void refetch()
  } catch (e) {
    handle(e)
  }
}

async function onDelete() {
  try {
    await ElMessageBox.confirm(
      '删除后重启单与全部批次、行结果 (含命令日志) 一并清除, 不可恢复。确定删除?',
      '删除重启单',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await deleteRestartTask(props.taskId)
    ElMessage.success('已删除')
    router.push('/restart')
  } catch (e) {
    handle(e)
  }
}

// DRAFT / 终态不需要持续轮询; 这里兜底一次性加载
onMounted(() => {
  if (detail.value == null) void refetch()
})

// 在途状态变化的兜底: 非终态且无定时器时补启轮询
watch(
  () => task.value?.status,
  (status) => {
    if (status && RESTART_TASK_IN_FLIGHT_STATUSES.has(status)) start()
  }
)

// ============== 格式化 ==============

function formatDuration(ms: number | null | undefined): string {
  if (ms == null) return '-'
  if (ms < 1000) return `${ms}ms`
  const s = Math.floor(ms / 1000)
  if (s < 60) return `${s}s`
  const m = Math.floor(s / 60)
  if (m < 60) return `${m}m${s % 60}s`
  return `${Math.floor(m / 60)}h${m % 60}m`
}
</script>

<style scoped>
.task-summary {
  margin-bottom: 12px;
}

.running-elapsed {
  color: var(--el-color-primary);
  font-variant-numeric: tabular-nums;
  font-weight: 600;
}

/* ============ 批次进度 chip 条 ============ */
.batch-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 12px;
}

.batch-chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 5px 12px;
  border: 1px solid var(--el-border-color);
  border-radius: 6px;
  background: var(--el-bg-color);
  font-size: 13px;
  line-height: 20px;
}

.batch-chip__dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--el-border-color);
  flex: none;
}

.batch-chip.is-running .batch-chip__dot {
  background: var(--el-color-primary);
}

.batch-chip.is-done .batch-chip__dot {
  background: var(--el-color-success);
}

.batch-chip.is-failed .batch-chip__dot {
  background: var(--el-color-danger);
}

.batch-chip__title {
  font-weight: 600;
}

.batch-chip__meta {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.batch-chip__progress {
  color: var(--el-color-primary);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

/* ============ 行筛选 ============ */
.filter-row {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}

.filter-select {
  width: 220px;
}

.row-pagination {
  margin-top: 12px;
  justify-content: flex-end;
}

.muted {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.mono {
  font-family: 'JetBrains Mono', Menlo, Consolas, monospace;
}

.result-success {
  color: var(--el-color-success);
}

.result-failed {
  color: var(--el-color-danger);
}

/* 行级三阶段胶囊链 (绿✓ / 橙● / 灰○ / 红✗) */
.stage-chain {
  display: flex;
  flex-wrap: wrap;
  gap: 3px;
  margin-top: 4px;
}

.stage-pill {
  display: inline-flex;
  align-items: center;
  gap: 1px;
  padding: 0 3px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 3px;
  font-size: 10px;
  line-height: 16px;
  color: var(--el-text-color-secondary);
}

.stage-pill b {
  font-size: 10px;
}

.stage-pill.is-SUCCESS {
  color: var(--el-color-success);
  border-color: var(--el-color-success-light-5);
  background: var(--el-color-success-light-9);
}

.stage-pill.is-RUNNING {
  color: var(--el-color-warning);
  border-color: var(--el-color-warning-light-5);
  background: var(--el-color-warning-light-9);
}

.stage-pill.is-FAILED {
  color: var(--el-color-danger);
  border-color: var(--el-color-danger-light-5);
  background: var(--el-color-danger-light-9);
}

.cell-main {
  font-weight: 500;
}

.cell-sub {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

/* ============ 单台执行详情抽屉 ============ */
.row-drawer {
  min-height: 200px;
}

.drawer-head {
  margin-bottom: 16px;
}

.drawer-section-title {
  margin: 18px 0 8px;
  font-weight: 600;
  font-size: 13px;
  display: flex;
  align-items: center;
  gap: 8px;
}

.stage-timeline {
  padding-left: 4px;
}

.stage-node-name {
  font-weight: 500;
  margin-right: 8px;
}

.debug-tag {
  margin-left: 6px;
}

.process-note {
  margin-top: 10px;
  line-height: 1.6;
}

.row-error {
  color: var(--el-color-danger);
}

.log-entry {
  margin-bottom: 12px;
  padding: 10px 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
}

.log-head {
  display: flex;
  gap: 8px;
  align-items: center;
  margin-bottom: 6px;
  font-size: 12px;
}

.log-stage {
  font-weight: 600;
}

.log-ok {
  color: var(--el-color-success);
}

.log-fail {
  color: var(--el-color-danger);
  font-weight: 600;
}

.log-command {
  margin: 4px 0;
  padding: 6px 8px;
  background: var(--el-fill-color-light);
  border-radius: 4px;
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-all;
}

.log-output {
  max-height: 200px;
  margin: 4px 0 0;
  overflow: auto;
  padding: 6px 8px;
  background: var(--el-fill-color-lighter);
  border-radius: 4px;
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-all;
}

.log-output--err {
  color: var(--el-color-danger);
}
</style>

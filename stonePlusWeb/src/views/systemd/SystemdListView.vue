<template>
  <PageHeader
    title="systemd 服务"
    subtitle="接入远端 systemd 托管服务 — 状态与远端实时同步，支持启动 / 停止 / 重启与定时检查"
  >
    <template #actions>
      <el-button
        type="primary"
        :icon="Plus"
        @click="$router.push('/systemd/create')"
      >
        纳管服务
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <StatusChipBar
      :model-value="filter.state"
      :meta="CHIP_STATE_META"
      :counts="stateCounts"
      @update:model-value="onChipSelect"
    />

    <el-form
      :inline="true"
      :model="filter"
      class="filter-bar filter-bar--advanced"
    >
      <el-form-item label="关键字">
        <el-input
          v-model="filter.keyword"
          placeholder="unit 名 / 主机 IP / 账号"
          clearable
          class="fb-keyword"
          @keyup.enter="reload"
        />
      </el-form-item>
      <el-form-item label="状态">
        <el-select
          v-model="filter.state"
          clearable
          placeholder="全部"
          class="fb-status"
        >
          <el-option
            v-for="(meta, key) in SYSTEMD_SERVICE_STATE_META"
            :key="key"
            :label="meta.label"
            :value="key"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="标签">
        <div class="label-filter">
          <el-select
            v-model="filter.labelIds"
            multiple
            collapse-tags
            clearable
            filterable
            placeholder="全部"
            class="fb-label"
          >
            <el-option
              v-for="l in labels"
              :key="l.id"
              :label="l.labelName"
              :value="l.id"
            />
          </el-select>
          <el-radio-group
            v-model="filter.labelMatch"
            size="small"
          >
            <el-radio-button value="ALL">
              全部
            </el-radio-button>
            <el-radio-button value="ANY">
              任一
            </el-radio-button>
          </el-radio-group>
        </div>
      </el-form-item>
      <div class="filter-actions">
        <el-popover
          trigger="click"
          :width="400"
          placement="bottom-end"
        >
          <template #reference>
            <el-button :icon="Filter">
              更多筛选{{ advancedCount ? ` (${advancedCount})` : '' }}
            </el-button>
          </template>
          <div class="filter-adv-panel">
            <div class="filter-adv-row">
              <span class="filter-adv-label">部署主机</span>
              <el-select
                v-model="filter.hostId"
                clearable
                filterable
                :teleported="false"
                placeholder="全部"
                style="flex: 1"
              >
                <el-option
                  v-for="h in hosts"
                  :key="h.id"
                  :label="h.ip"
                  :value="h.id"
                />
              </el-select>
            </div>
            <div class="filter-adv-footer">
              <el-button
                text
                type="primary"
                :disabled="!advancedCount"
                @click="clearAdvanced"
              >
                清空高级筛选
              </el-button>
            </div>
          </div>
        </el-popover>
        <el-button
          type="primary"
          :icon="Search"
          title="查询"
          @click="reload"
        >
          <span class="fb-btn-text">查询</span>
        </el-button>
        <el-button
          :icon="Refresh"
          title="重置"
          @click="resetFilter"
        >
          <span class="fb-btn-text">重置</span>
        </el-button>
      </div>
    </el-form>

    <el-table
      v-loading="loading"
      :data="rows"
      :empty-text="emptyText"
    >
      <el-table-column
        label="状态"
        width="100"
      >
        <template #default="{ row }">
          <div class="state-cell">
            <StatusTag
              :value="row.serviceState"
              :meta-map="SYSTEMD_SERVICE_STATE_META"
            />
            <!-- 同步失败角标: lastSyncSuccess=false → 业务态可能已过期 (与 serviceState 正交) -->
            <el-tooltip
              v-if="row.lastSyncSuccess === false"
              :content="`状态可能已过期 — 上次同步失败: ${row.lastSyncError ?? '未知原因'}`"
              placement="top"
            >
              <el-icon class="sync-warn-icon">
                <WarningFilled />
              </el-icon>
            </el-tooltip>
          </div>
        </template>
      </el-table-column>
      <el-table-column
        prop="unitName"
        label="unit 名"
        min-width="170"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          <el-link
            type="primary"
            @click="$router.push(`/systemd/detail/${row.id as string}`)"
          >
            {{ row.unitName }}
          </el-link>
        </template>
      </el-table-column>
      <el-table-column
        label="部署主机"
        width="130"
      >
        <template #default="{ row }">
          <!-- hostIp/username 由后端 VO 批量补齐 (2026-11-13); miss = 归属记录已删, 不再裸渲染 hostId -->
          <span v-if="row.hostIp">{{ row.hostIp }}</span>
          <el-tooltip
            v-else
            :content="`主机记录 ${row.hostId}`"
            placement="top"
          >
            <span class="muted">未知主机</span>
          </el-tooltip>
        </template>
      </el-table-column>
      <el-table-column
        label="执行账号"
        width="180"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          <span>{{ row.username ?? '-' }}</span>
        </template>
      </el-table-column>
      <el-table-column
        label="描述"
        min-width="160"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          <span v-if="row.description">{{ row.description }}</span>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="PID"
        width="80"
      >
        <template #default="{ row }">
          <span v-if="row.mainPid">{{ row.mainPid }}</span>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="自启"
        width="96"
      >
        <template #default="{ row }">
          <el-tooltip
            v-if="row.unitFileState"
            :content="unitFileStateHint(row.unitFileState)"
            placement="top"
          >
            <el-tag
              size="small"
              :type="unitFileStateTagType(row.unitFileState)"
            >
              {{ unitFileStateLabel(row.unitFileState) }}
            </el-tag>
          </el-tooltip>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="最近同步"
        width="150"
      >
        <template #default="{ row }">
          <span v-if="row.lastSyncAt">
            <span :class="{ 'sync-failed': row.lastSyncSuccess === false }">
              <TimeDisplay :iso="row.lastSyncAt" />
            </span>
          </span>
          <span
            v-else
            class="muted"
          >从未同步</span>
        </template>
      </el-table-column>
      <el-table-column
        label="标签"
        min-width="140"
      >
        <template #default="{ row }">
          <el-tag
            v-for="lid in row.labelIds ?? []"
            :key="lid"
            size="small"
            :color="labelMap[lid]?.color"
            effect="dark"
            class="label-chip"
          >
            {{ labelName(lid) }}
          </el-tag>
          <span
            v-if="!(row.labelIds ?? []).length"
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="操作"
        width="150"
        fixed="right"
      >
        <template #default="{ row }">
          <div class="row-actions">
            <el-button
              type="primary"
              link
              @click="$router.push(`/systemd/detail/${row.id as string}`)"
            >
              详情
            </el-button>
            <el-dropdown
              trigger="click"
              @command="(cmd) => onAction(cmd as SystemdAction, row as unknown as SystemdServiceVO)"
            >
              <el-button
                text
                aria-label="更多操作"
                class="row-more-btn"
              >
                更多<el-icon class="row-more-btn__icon">
                  <ArrowDown />
                </el-icon>
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="probe">
                    探活
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-if="canStart(row)"
                    command="start"
                  >
                    启动
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-if="row.serviceState === 'RUNNING'"
                    command="stop"
                  >
                    停止
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-if="canRestart(row)"
                    command="restart"
                  >
                    重启
                  </el-dropdown-item>
                  <el-dropdown-item
                    command="delete"
                    divided
                  >
                    删除
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
        </template>
      </el-table-column>
      <template #empty>
        <EmptyState />
      </template>
    </el-table>

    <div class="pagination">
      <el-pagination
        v-model:current-page="page.current"
        v-model:page-size="page.size"
        :total="total"
        :page-sizes="[10, 20, 50, 100]"
        layout="total, sizes, prev, pager, next"
        @size-change="reload"
        @current-change="reload"
      />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Plus, Search, Refresh, ArrowDown, WarningFilled, Filter } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import type { LabelMatchMode } from '@/types/api'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusChipBar from '@/components/common/StatusChipBar.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import {
  pageSystemd, deleteSystemd, startSystemd, stopSystemd, restartSystemd, statusSyncSystemd,
  getSystemdStateCounts, type SystemdServiceVO
} from '@/api/systemd'
import { useHostOptions, useProcessLabelOptions } from '@/composables/useOptions'
import { SYSTEMD_SERVICE_STATE, SYSTEMD_SERVICE_STATE_META, UNIT_FILE_STATE_META, UNIT_FILE_STATE_UNKNOWN_LABEL, unitFileStateHint } from '@/constants/enums'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { isCancelError } from '@/utils/errors'
import { confirmDeleteWithKeyword } from '@/utils/deleteConfirm'
import { confirmSystemdAction, systemdProbeToast } from '@/utils/systemdActionConfirm'

const { handle } = useErrorHandler()
const router = useRouter()

/**
 * 状态统计条顺序 (关注优先序): 需要人操作的状态在前 (追踪丢失 / 反复崩溃重启 / 失败),
 * 自动 / 正常的放后面 (变更中 / 运行中 / 已停止 / 未探测) — 元数据复用 SYSTEMD_SERVICE_STATE_META.
 */
const CHIP_STATE_META = {
  UNTRACKED: SYSTEMD_SERVICE_STATE_META.UNTRACKED,
  AUTO_RESTARTING: SYSTEMD_SERVICE_STATE_META.AUTO_RESTARTING,
  FAILED: SYSTEMD_SERVICE_STATE_META.FAILED,
  TRANSIENT: SYSTEMD_SERVICE_STATE_META.TRANSIENT,
  RUNNING: SYSTEMD_SERVICE_STATE_META.RUNNING,
  STOPPED: SYSTEMD_SERVICE_STATE_META.STOPPED,
  UNKNOWN: SYSTEMD_SERVICE_STATE_META.UNKNOWN
}

/** 全局状态分布 (不受关键字/标签等筛选影响); null = 加载中 */
const stateCounts = ref<Record<SystemdServiceVO['serviceState'], number> | null>(null)

/** 静默刷新状态分布 (fire-and-forget, 失败不打扰列表主流程 — 下次 reload 会再试) */
async function loadStateCounts() {
  try {
    stateCounts.value = await getSystemdStateCounts()
  } catch {
    /* 数量拉不到就保持上次值/'-', 不弹错 — 清单页主体是表格 */
  }
}

/** 点击统计 chip: 只切状态条件 (其他筛选不动), 回第一页立即生效; 再点已选 = 清空状态 */
function onChipSelect(key: string) {
  filter.state = key
  page.current = 1
  reload()
}

const loading = ref(false)
const rows = ref<SystemdServiceVO[]>([])
const total = ref(0)
const page = reactive({ current: 1, size: 10 })
const filter = reactive<{
  keyword: string
  state: string
  hostId: string
  labelIds: string[]
  labelMatch: LabelMatchMode
}>({
  keyword: '',
  state: '',
  hostId: '',
  labelIds: [],
  labelMatch: 'ALL'
})

/** 主机候选 (部署主机筛选下拉) — OPTIONS 通道投影 (SPEC_OPTION_CHANNEL §5.2: ip←label) */
const { items: hostItems } = useHostOptions()
const hosts = computed(() => hostItems.value.map((h) => ({ id: h.id, ip: h.label })))

/** 空态文案: 标签多选时点破 ALL/ANY 语义, 防止"以为没数据" */
const emptyText = computed(() => {
  if (filter.labelIds.length >= 2) {
    return filter.labelMatch === 'ALL' ? '无同时含全部所选标签的服务' : '无含任一所选标签的服务'
  }
  return '暂无数据'
})

/**
 * 服务标签字典 (id → 标签对象), 供列表标签列展示 (systemd 与进程共用 process_label 定义)
 * — OPTIONS 通道投影 (labelName←label / color←attrs.color)
 */
const { items: processLabelItems } = useProcessLabelOptions()
const labels = computed(() =>
  processLabelItems.value.map((l) => ({ id: l.id, labelName: l.label, color: l.attrs.color ?? undefined }))
)
const labelMap = computed(() => {
  const m: Record<string, (typeof labels.value)[number]> = {}
  for (const l of labels.value) m[l.id] = l
  return m
})
function labelName(id: string): string {
  return labelMap.value[id]?.labelName ?? id
}

/** unitFileState 中文 label (enabled=开机自启 / disabled=未自启 / masked=已屏蔽 / static=静态) */
function unitFileStateLabel(s: string): string {
  return UNIT_FILE_STATE_META[s]?.label ?? UNIT_FILE_STATE_UNKNOWN_LABEL
}

/** unitFileState → tag 颜色: enabled=开机自启, disabled=未自启, masked=屏蔽, static=静态 */
function unitFileStateTagType(s: string): 'success' | 'info' | 'danger' | 'warning' {
  return (UNIT_FILE_STATE_META[s]?.tagType ?? 'info') as 'success' | 'info' | 'danger' | 'warning'
}

/**
 * 可启动: STOPPED / FAILED (后端 start 门禁拒 RUNNING/TRANSIENT;
 * UNKNOWN/UNTRACKED/AUTO_RESTARTING 仅可探活 — 服务未安装 / unit 已丢失 /
 * 反复崩溃重启中, 启动无对象或无意义).
 */
function canStart(row: { serviceState?: SystemdServiceVO['serviceState'] }): boolean {
  return (
    row.serviceState === SYSTEMD_SERVICE_STATE.STOPPED ||
    row.serviceState === SYSTEMD_SERVICE_STATE.FAILED
  )
}

/** 可重启: RUNNING / STOPPED / FAILED (TRANSIENT 后端放行但列表不暴露瞬态操作;
 *  AUTO_RESTARTING 反复崩溃重启中, 重启无法打断 systemd 反复拉起 → 隐藏) */
function canRestart(row: { serviceState?: SystemdServiceVO['serviceState'] }): boolean {
  const s = row.serviceState
  return s === 'RUNNING' || s === 'STOPPED' || s === 'FAILED'
}

async function reload() {
  loading.value = true
  try {
    const r = await pageSystemd(
      { current: page.current, size: page.size },
      {
        keyword: filter.keyword || undefined,
        state: filter.state ? (filter.state as SystemdServiceVO['serviceState']) : undefined,
        hostId: filter.hostId || undefined,
        labelIds: filter.labelIds.length ? filter.labelIds : undefined,
        labelMatch: filter.labelIds.length >= 2 ? filter.labelMatch : undefined
      }
    )
    rows.value = r.records
    total.value = r.total
  } catch (e) {
    handle(e)
  } finally {
    loading.value = false
    // 每次列表查询后顺带静默刷新状态分布 — 启停/删除/状态同步等会改变状态分布,
    // 在 reload 出口统一挂钩即可覆盖全部触发路径 (含进入页面)
    loadStateCounts()
  }
}

/** 已启用的高级筛选数量 (更多筛选按钮计数): 部署主机 */
const advancedCount = computed(() => (filter.hostId ? 1 : 0))

/** 清空高级筛选并重查 (与「重置」行为对齐: 清完立刻生效) */
function clearAdvanced() {
  filter.hostId = ''
  page.current = 1
  reload()
}

function resetFilter() {
  filter.keyword = ''
  filter.state = ''
  filter.hostId = ''
  filter.labelIds = []
  filter.labelMatch = 'ALL'
  page.current = 1
  reload()
}

type SystemdAction = 'probe' | 'start' | 'stop' | 'restart' | 'delete'

async function onAction(action: SystemdAction, row: SystemdServiceVO) {
  const id = row.id as string
  try {
    if (action === 'probe') {
      // 同步探活: 阻塞返回最新状态, 失败也返 200 (原因在 lastSyncError 里展示);
      // toast 类型/文案由共享层判定 — 失败走 warning (2026-09-14 与详情页对齐: 此前失败也发 success)
      const r = await statusSyncSystemd(id)
      const stateLabel = SYSTEMD_SERVICE_STATE_META[r.serviceState]?.label ?? r.serviceState
      ElMessage(systemdProbeToast({
        stateLabel,
        lastSyncSuccess: r.lastSyncSuccess,
        lastSyncError: r.lastSyncError
      }))
    } else if (action === 'start') {
      // 变更确认 — 与详情页共用同一确认层 (2026-09-14 对齐: 此前列表页三个变更操作均裸提交)
      if (!await confirmSystemdAction('start', row)) return
      const r = await startSystemd(id)
      ElMessage.success(`已提交启动任务: ${r.id}`)
      router.push({ path: `/task/${r.id}`, query: { from: 'systemd-list' } })
      return
    } else if (action === 'stop') {
      if (!await confirmSystemdAction('stop', row)) return
      const r = await stopSystemd(id)
      ElMessage.success(`已提交停止任务: ${r.id}`)
      router.push({ path: `/task/${r.id}`, query: { from: 'systemd-list' } })
      return
    } else if (action === 'restart') {
      if (!await confirmSystemdAction('restart', row)) return
      const r = await restartSystemd(id)
      ElMessage.success(`已提交重启任务: ${r.id}`)
      router.push({ path: `/task/${r.id}`, query: { from: 'systemd-list' } })
      return
    } else {
      // delete (v4: 任何状态可删除; GitHub 式输入「删除」确认; RUNNING 时说明 unit 不会被停止)
      const running = row.serviceState === 'RUNNING'
      const ok = await confirmDeleteWithKeyword({
        title: running ? '强制删除纳管' : '删除纳管',
        message: `删除纳管 ${row.unitName} 后无法恢复，平台将不再管理该服务。`
          + (running ? 'unit 当前仍在运行（由 systemd 托管），删除纳管记录后 unit 不会被停止，仅平台不再管理。' : '')
      })
      if (!ok) return
      await deleteSystemd(id)
      ElMessage.success('已删除')
    }
    reload()
  } catch (e) {
    // 变更确认弹窗的取消已在确认层内消化 (返回 false 提前 return);
    // 这里兜 API 错误弹 toast + 防御性取消识别
    if (!isCancelError(e)) handle(e)
  }
}

onMounted(() => {
  // 表格数据不依赖映射 — 立即拉; 主机/账号/标签映射由 useOptions composable 自动并行拉取,
  // 缺失时表格显示 id 兜底, 迟到后响应式自动补全
  reload()
})
</script>

<style scoped>
/* 筛选条布局与 label 颜色走全局 .filter-bar--advanced / .filter-bar (index.scss), 不在此处覆盖 */

/* 标签筛选: 多选下拉 + 全部/任一 语义开关 */
.label-filter {
  display: inline-flex;
  gap: 8px;
  align-items: center;
}

.state-cell {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.sync-warn-icon {
  color: #E6A23C;
  font-size: 14px;
  cursor: help;
}

.sync-failed {
  color: #E6A23C;
}

.row-actions {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-space-2);
}

.row-more-btn {
  display: inline-flex;
  align-items: center;
  padding: 4px 6px;
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-secondary);
}

.row-more-btn:hover {
  color: var(--sp-brand-primary);
}

.row-more-btn__icon {
  margin-left: 2px;
  font-size: 10px;
}

.muted {
  color: var(--sp-text-muted);
}

.label-chip {
  margin-right: 4px;
  margin-bottom: 2px;
  color: var(--sp-surface-raised);
  border: 0;
}
</style>

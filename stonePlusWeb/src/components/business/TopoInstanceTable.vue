<template>
  <div class="tit">
    <!-- 批量条 (SPEC_TOPO_BATCH_BAR_UX §4 方案 X): 按后果从轻到重分区排序 —
         即时 (探活/启动) → 影响进程 (停止/重启) → 登记可逆 (移出收 danger 下拉) → 清空;
         危险操作离开勾选后的鼠标落点区, 容器中性, 后果说明由各确认弹窗承载 (无尾部提示文字) -->
    <div
      v-if="canSelect && selectedIds.size"
      class="batchbar"
    >
      <span class="cnt">
        已选 <b>{{ selectedIds.size }}</b> 个实例 · {{ selectedHostCount }} 台主机
      </span>
      <template v-if="canOperateProcess">
        <el-button
          size="small"
          :loading="probing"
          plain
          @click="batchProbe"
        >
          批量探活
        </el-button>
        <el-button
          size="small"
          type="success"
          plain
          @click="openBatch('start')"
        >
          批量启动
        </el-button>
        <el-divider direction="vertical" />
        <el-button
          size="small"
          type="warning"
          plain
          @click="openBatch('stop')"
        >
          批量停止
        </el-button>
        <el-button
          size="small"
          type="info"
          plain
          @click="openBatch('restart')"
        >
          批量重启
        </el-button>
      </template>
      <template v-if="canOperateTopo">
        <el-divider
          v-if="canOperateProcess"
          direction="vertical"
        />
        <!-- 移出两变体收进一个 danger 下拉 (与行内「更多」菜单同款交互), 红字菜单项 -->
        <el-dropdown
          trigger="click"
          @command="onRemoveCommand"
        >
          <el-button
            size="small"
            type="danger"
            plain
          >
            移出<el-icon class="remove-btn__icon">
              <arrow-down />
            </el-icon>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item
                command="svc"
                style="color: var(--el-color-danger);"
              >
                移出服务集
              </el-dropdown-item>
              <el-dropdown-item
                v-if="currentClusterId"
                command="clu"
                style="color: var(--el-color-danger);"
              >
                移出本集群
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </template>
      <el-button
        size="small"
        @click="clearSelection"
      >
        清空选择
      </el-button>
    </div>

    <el-table
      ref="tableRef"
      v-loading="loading"
      :data="instances"
      empty-text="暂无实例"
      @selection-change="onSelectionChange"
      @sort-change="onSortChange"
    >
      <el-table-column
        v-if="canSelect"
        type="selection"
        width="42"
      />
      <!-- 状态列与通用服务清单同款: 业务态 tag + 候选角标 + DEBUG 徽标 -->
      <el-table-column
        label="状态"
        width="128"
      >
        <template #default="{ row }">
          <div class="state-cell">
            <StatusTag
              :value="(row as TopoInstanceVO).businessState"
              :meta-map="PROCESS_BUSINESS_STATE_META"
            />
            <el-tooltip
              v-if="matchCountBadge((row as TopoInstanceVO).businessState, (row as TopoInstanceVO).lastMatchCount)"
              content="最近一次特征匹配的候选数（保存特征 / 启动 / 批量绑定后刷新）：0=无候选，1=唯一，N=歧义需调整特征"
              placement="top"
            >
              <span>
                <el-tag
                  :type="matchCountBadge((row as TopoInstanceVO).businessState, (row as TopoInstanceVO).lastMatchCount)!.type"
                  size="small"
                  effect="plain"
                  class="match-count-badge"
                >
                  {{ matchCountBadge((row as TopoInstanceVO).businessState, (row as TopoInstanceVO).lastMatchCount)!.text }}
                </el-tag>
              </span>
            </el-tooltip>
            <el-tooltip
              content="以调试模式启动（控制台输出写入部署目录 .stoneplus-debug-start.log），排障完成后请停止并恢复正常启动"
              placement="top"
            >
              <el-tag
                v-if="(row as TopoInstanceVO).debugRunning === true"
                size="small"
                type="warning"
                effect="dark"
              >
                DEBUG
              </el-tag>
            </el-tooltip>
          </div>
        </template>
      </el-table-column>
      <el-table-column
        label="服务名"
        min-width="140"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          <el-link
            type="primary"
            @click="goProcess(row as TopoInstanceVO)"
          >
            {{ (row as TopoInstanceVO).processName }}
          </el-link>
        </template>
      </el-table-column>
      <el-table-column
        prop="ip"
        label="部署主机"
        width="150"
      >
        <template #default="{ row }">
          <!-- 部署路径收进点击弹出 (详情页列宽有限; 完整路径看这里, 同详情页身份卡口径) -->
          <el-popover
            placement="top"
            :width="360"
            trigger="click"
          >
            <template #reference>
              <span class="ip-clickable">{{ (row as TopoInstanceVO).ip }}</span>
            </template>
            <div class="path-pop">
              <div class="path-pop__row">
                <span class="path-pop__lb">主机</span>
                <span>{{ (row as TopoInstanceVO).username }}@{{ (row as TopoInstanceVO).ip }}</span>
              </div>
              <div class="path-pop__row">
                <span class="path-pop__lb">部署路径</span>
                <code class="path-pop__path">{{ (row as TopoInstanceVO).deployPath }}</code>
              </div>
            </div>
          </el-popover>
        </template>
      </el-table-column>
      <el-table-column
        prop="username"
        label="启动账号"
        width="92"
      />
      <el-table-column
        label="最近探活"
        width="110"
      >
        <template #header>
          <el-tooltip
            content="平台最近一次确认服务状态的时刻（手动探活与定时探活都会刷新；连接失败不计入）。用于判断该服务当前状态是否仍然可信"
            placement="top"
          >
            <span class="th-hint">
              最近探活<el-icon class="th-hint__icon">
                <QuestionFilled />
              </el-icon>
            </span>
          </el-tooltip>
        </template>
        <template #default="{ row }">
          <span v-if="(row as TopoInstanceVO).lastHealthCheckAt"><TimeDisplay :iso="(row as TopoInstanceVO).lastHealthCheckAt" /></span>
          <span
            v-else
            class="muted"
          >从未探活</span>
        </template>
      </el-table-column>
      <!-- 已运行 (2026-11-10): sortable=custom 三态 (升=刚启动在前/降=最久在前/取消),
           数据来自父级 — 排序事件上抛由父级决定 (paged 走后端 uptimeOrder, 拉全分组走前端排) -->
      <el-table-column
        prop="processStartTime"
        label="已运行"
        width="120"
        sortable="custom"
      >
        <template #default="{ row }">
          <el-tooltip
            v-if="(row as TopoInstanceVO).processStartTime"
            :content="`启动于 ${formatUtc((row as TopoInstanceVO).processStartTime, settings.timezone)}`"
            placement="top"
          >
            <span>{{ formatDuration((row as TopoInstanceVO).processStartTime) }}</span>
          </el-tooltip>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="监听端口"
        width="150"
      >
        <template #header>
          <el-tooltip
            content="服务最近一次探活时采集到的 TCP 监听端口快照（仅运行中的服务显示；未探活、采集失败或当前未监听显示“未知”）。点击端口可查看全部"
            placement="top"
          >
            <span class="th-hint">
              监听端口<el-icon class="th-hint__icon">
                <QuestionFilled />
              </el-icon>
            </span>
          </el-tooltip>
        </template>
        <template #default="{ row }">
          <ListeningPortChips
            :state="(row as TopoInstanceVO).businessState"
            :ports="(row as TopoInstanceVO).listeningPorts"
          />
        </template>
      </el-table-column>
      <el-table-column
        label="标签"
        min-width="140"
      >
        <template #default="{ row }">
          <el-tag
            v-for="lid in (row as TopoInstanceVO).labelIds ?? []"
            :key="lid"
            size="small"
            :color="labelMap[lid]?.color"
            effect="dark"
            class="label-chip"
          >
            {{ labelName(lid) }}
          </el-tag>
          <span
            v-if="!((row as TopoInstanceVO).labelIds ?? []).length"
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="所在集群"
        min-width="130"
      >
        <template #default="{ row }">
          <template v-if="(row as TopoInstanceVO).clusterNames?.length">
            <el-tag
              v-for="cn in (row as TopoInstanceVO).clusterNames"
              :key="cn"
              size="small"
              type="info"
              effect="plain"
              class="clu-chip"
            >
              {{ cn }}
            </el-tag>
          </template>
          <el-tag
            v-else
            size="small"
            type="warning"
            effect="plain"
          >
            未指定集群
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        v-if="showActions"
        label="操作"
        width="120"
        fixed="right"
      >
        <template #default="{ row }">
          <el-dropdown
            trigger="click"
            @command="(cmd: string) => onRowCommand(cmd, row as TopoInstanceVO)"
          >
            <el-button
              text
              aria-label="更多操作"
              class="row-more-btn"
            >
              更多<el-icon class="row-more-btn__icon">
                <arrow-down />
              </el-icon>
            </el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <!-- 进程动作层 (探活/启停) — 确认弹窗与跳转逻辑与通用服务清单一致 -->
                <template v-if="canOperateProcess">
                  <el-dropdown-item
                    v-if="canStart(row as TopoInstanceVO)"
                    command="start"
                  >
                    启动
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-if="(row as TopoInstanceVO).businessState === 'ACTIVE'"
                    command="health-check"
                  >
                    探活
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-if="(row as TopoInstanceVO).businessState === 'ACTIVE'"
                    command="stop"
                  >
                    <el-tooltip
                      :content="PROCESS_ACTION_HELP.gracefulStop"
                      placement="left"
                      :hide-after="0"
                    >
                      <span>优雅停止</span>
                    </el-tooltip>
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-if="(row as TopoInstanceVO).businessState === 'ACTIVE'"
                    command="force-stop"
                  >
                    <el-tooltip
                      :content="PROCESS_ACTION_HELP.forceStop"
                      placement="left"
                      :hide-after="0"
                    >
                      <span>强制停止</span>
                    </el-tooltip>
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-if="canRestart(row as TopoInstanceVO)"
                    command="restart"
                  >
                    <el-tooltip
                      :content="PROCESS_ACTION_HELP.gracefulRestart"
                      placement="left"
                      :hide-after="0"
                    >
                      <span>优雅重启</span>
                    </el-tooltip>
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-if="canRestart(row as TopoInstanceVO)"
                    command="force-restart"
                  >
                    <el-tooltip
                      :content="PROCESS_ACTION_HELP.forceRestart"
                      placement="left"
                      :hide-after="0"
                    >
                      <span>强制重启</span>
                    </el-tooltip>
                  </el-dropdown-item>
                </template>
                <!-- 拓扑登记层 — 移出本集群不再单独拎出, 统一收进更多 -->
                <template v-if="canOperateTopo">
                  <el-dropdown-item
                    command="adjust-clusters"
                    :divided="canOperateProcess"
                  >
                    调整所在集群
                  </el-dropdown-item>
                  <el-dropdown-item command="adjust-service">
                    调整服务集
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-if="currentClusterId"
                    command="leave-cluster"
                  >
                    移出本集群
                  </el-dropdown-item>
                  <el-dropdown-item
                    command="unbind"
                    divided
                  >
                    移出服务集
                  </el-dropdown-item>
                </template>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination
      v-if="paged"
      :current-page="pageRef.current"
      :page-size="pageRef.size"
      class="pager"
      :total="total"
      :page-sizes="[10, 20, 50]"
      layout="total, sizes, prev, pager, next"
      @size-change="(s: number) => emit('page-change', { size: s })"
      @current-change="(p: number) => emit('page-change', { current: p })"
    />

    <TopoBindDialog
      v-if="bindTarget"
      v-model="bindVisible"
      :instance-id="bindTarget.id ?? ''"
      :current-service-name="bindTarget.serviceName"
      @bound="emitChanged"
    />

    <TopoClusterAdjustDialog
      v-if="adjustTarget"
      v-model="adjustVisible"
      :instance="adjustTarget"
      @changed="emitChanged"
    />

    <!-- 批量进程操作确认弹窗 (与清单页同一组件): stop 的 force/观察窗、start/restart 的 force/debug 由其承载 -->
    <ProcessBatchConfirmDialog
      :visible="batchConfirmVisible"
      :op="batchOp"
      :count="batchEligible.length"
      :host-count="batchHostCount"
      :active-count="batchActiveCount"
      :submitting="batchSubmitting"
      @update:visible="batchConfirmVisible = $event"
      @confirm="onBatchConfirm"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ArrowDown, QuestionFilled } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import StatusTag from '@/components/common/StatusTag.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import ListeningPortChips from '@/components/business/ListeningPortChips.vue'
import TopoBindDialog from '@/components/business/TopoBindDialog.vue'
import TopoClusterAdjustDialog from '@/components/business/TopoClusterAdjustDialog.vue'
import ProcessBatchConfirmDialog from '@/views/process/ProcessBatchConfirmDialog.vue'
import {
  unbindTopoInstances, removeTopoMembership,
  type TopoInstanceVO
} from '@/api/topo'
import {
  startProcess, stopProcess, restartProcess, healthCheckProcess,
  submitBatchOp, type ProcessBatchOp, type ProcessBatchSubmitVO
} from '@/api/process'
import {
  PROCESS_BUSINESS_STATE_META, PROCESS_BUSINESS_STATE
} from '@/constants/enums'
import { PROCESS_ACTION_HELP } from '@/constants/processActionHelp'
import { matchCountBadge, batchCandidateByState, PROCESS_BATCH_MAX_ITEMS, PROCESS_BATCH_OP_META } from '@/constants/processBatch'
import {
  confirmStartProcess, confirmStopProcess, confirmRestartProcess, processProbeToast,
  PROBE_STATUS_LABEL
} from '@/utils/processActionConfirm'
import { removeKeywordConfirmMessage } from '@/utils/topoRemoveTable'
import { confirmDeleteWithKeyword } from '@/utils/deleteConfirm'
import { isCancelError } from '@/utils/errors'
import { formatDuration, formatUtc } from '@/utils/datetime'
import { useProcessLabelOptions } from '@/composables/useOptions'
import { useAuthStore } from '@/stores/auth'
import { useSettingsStore } from '@/stores/settings'
import { useErrorHandler } from '@/composables/useErrorHandler'

/**
 * 拓扑实例表 (详情页共用): 发布单元页整页表 / 服务集详情分组表 同一份列与行操作。
 * 列与交互对齐通用服务清单交集项 (状态列含候选角标/DEBUG 徽标、服务名链详情、最近探活、
 * 标签、监听端口口径); 部署路径不占列 —— 点击部署主机弹出完整路径。
 * 行操作收敛在一个「更多」菜单: 进程动作层 (启动/探活/停止/重启, 确认弹窗与任务跳转与
 * 清单同款, 2026-11-09) + 拓扑登记层 (调整所在集群/调整服务集/移出本集群/移出服务集)。
 * 异步任务跳转带 from=topo&fromId=回程路径 (taskFromTargets.ts 'topo' 来源), 返回不丢状态
 * (发布单元页分页在 query 里)。
 */
const props = withDefaults(defineProps<{
  instances: TopoInstanceVO[]
  loading?: boolean
  /** 勾选列 + 批量条 (发布单元页整组移出用) */
  selectable?: boolean
  /** 传入时启用「移出本集群」菜单项 (发布单元页 = 当前发布单元的集群) */
  currentClusterId?: string
  /** 移出确认框里显示的集群名 (与 currentClusterId 配套) */
  currentClusterName?: string
  /** 异步任务详情「返回」的回程路径 (默认 /topo 矩阵) */
  returnPath?: string
  /** 分页模式: 传 total/page 由父级重查 (发布单元页); 缺省不渲染分页 (服务集详情已拉全) */
  paged?: boolean
  total?: number
  page?: { current: number; size: number }
}>(), {
  loading: false,
  selectable: false,
  currentClusterId: '',
  currentClusterName: '',
  returnPath: '',
  paged: false,
  total: 0,
  page: undefined
})

const emit = defineEmits<{
  /** 任何写操作成功后触发, 父级重查数据 */
  (e: 'changed'): void
  /** paged 模式翻页 (受控分页: 父级把目标页写进自己的状态/query 后重查) */
  (e: 'page-change', patch: { current?: number; size?: number }): void
  /** 「已运行」表头排序 (2026-11-10): asc=刚启动在前 / desc=最久在前 / null=取消回默认 */
  (e: 'sort-change', order: 'asc' | 'desc' | null): void
}>()

const auth = useAuthStore()
const settings = useSettingsStore()
const router = useRouter()
const { handle } = useErrorHandler()
const canOperateTopo = computed(() => auth.hasPermission('topology:operate'))
const canOperateProcess = computed(() => auth.hasPermission('process:operate'))
const showActions = computed(() => canOperateTopo.value || canOperateProcess.value)
/** 勾选列/批量条: 移出类 (topology:operate) 或进程批量 (process:operate) 任一即可 (2026-11-28 批量进程操作) */
const canSelect = computed(() => props.selectable && (canOperateTopo.value || canOperateProcess.value))

const tableRef = ref()
const selectedIds = ref(new Set<string>())
/** 勾选行快照: 归属 (名称/服务集/集群) 供批量移出确认框; processId/业务态/ip 供批量进程操作 (预筛/影响面/提交) */
interface SelectedMeta {
  processName: string
  serviceName: string
  clusterNames: string[]
  processId?: string
  businessState?: string
  ip?: string
}
const selectedMeta = ref(new Map<string, SelectedMeta>())
/** 已选去重主机数 (批量条摘要前置可见; 与确认弹窗影响面口径同源) */
const selectedHostCount = computed(() =>
  new Set([...selectedMeta.value.values()].map((m) => m.ip).filter(Boolean)).size)
const pageRef = computed(() => props.page ?? { current: 1, size: 20 })

const onSelectionChange = (rows: unknown[]) => {
  const list = rows as TopoInstanceVO[]
  selectedIds.value = new Set(list.map((r) => r.id!))
  selectedMeta.value = new Map(list.map((r) => [r.id!, {
    processName: r.processName,
    serviceName: r.serviceName ?? '',
    clusterNames: r.clusterNames ?? [],
    processId: r.processId ?? undefined,
    businessState: r.businessState,
    ip: r.ip
  }]))
}
const clearSelection = () => {
  tableRef.value?.clearSelection?.()
  selectedIds.value = new Set()
  selectedMeta.value = new Map()
}
const emitChanged = () => {
  clearSelection()
  emit('changed')
}

/* ---------- 标签字典 (options 通道, 口径同清单/批量加入页) ---------- */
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

/* ---------- 状态门控 (口径同清单 canStart / 重启门控) ---------- */
function canStart(row: TopoInstanceVO): boolean {
  return (
    row.businessState === PROCESS_BUSINESS_STATE.DRAFT ||
    row.businessState === PROCESS_BUSINESS_STATE.STOPPED ||
    row.businessState === PROCESS_BUSINESS_STATE.FAILED ||
    row.businessState === PROCESS_BUSINESS_STATE.UNTRACKED
  )
}
function canRestart(row: TopoInstanceVO): boolean {
  return row.businessState === 'ACTIVE' || row.businessState === 'READY'
}

/* ---------- 行操作: 命令分流 ---------- */
const bindVisible = ref(false)
const bindTarget = ref<TopoInstanceVO | null>(null)
const adjustVisible = ref(false)
const adjustTarget = ref<TopoInstanceVO | null>(null)

const onRowCommand = (cmd: string, it: TopoInstanceVO) => {
  if (cmd === 'adjust-clusters') {
    adjustTarget.value = it
    adjustVisible.value = true
  } else if (cmd === 'adjust-service') {
    bindTarget.value = it
    bindVisible.value = true
  } else if (cmd === 'leave-cluster') {
    void leaveCluster(it)
  } else if (cmd === 'unbind') {
    void unbindOne(it)
  } else {
    void onProcessAction(cmd, it)
  }
}

/** 确认层入参 (ProcessActionTarget 四元, 其余一元 name=processName) */
const actionTarget = (it: TopoInstanceVO) => ({
  name: it.processName,
  mainPid: it.mainPid,
  execStart: it.execStart,
  execStop: it.execStop
})

/** 异步任务跳转: from=topo, fromId=回程路径 (任务详情「返回详情页」) */
const goTask = (taskId: string) => {
  void router.push({
    path: `/task/${taskId}`,
    query: { from: 'topo', fromId: props.returnPath || '/topo' }
  })
}

/** 服务名 → 服务详情 (2026-11-10): 同样带 from=topo&fromId=回程路径, 详情页据此显示「返回详情页」 */
const goProcess = (it: TopoInstanceVO) => {
  if (!it.processId) return
  void router.push({
    path: `/process/detail/${it.processId}`,
    query: { from: 'topo', fromId: props.returnPath || '/topo' }
  })
}

/** el-table 排序事件 → 归一为 asc/desc/null 上抛 */
const onSortChange = ({ order }: { order?: 'ascending' | 'descending' | null }) => {
  emit('sort-change', order === 'ascending' ? 'asc' : order === 'descending' ? 'desc' : null)
}

async function onProcessAction(action: string, it: TopoInstanceVO) {
  const id = it.processId
  try {
    if (action === 'start') {
      const c = await confirmStartProcess(actionTarget(it))
      if (!c.confirmed) return
      const r = await startProcess(id, c.debug)
      ElMessage.success(c.debug
        ? `已提交调试启动任务: ${r.id} — 失败时可在部署目录 .stoneplus-debug-start.log 查看输出`
        : `已提交启动任务: ${r.id}`)
      goTask(r.id)
      return
    } else if (action === 'stop') {
      const c = await confirmStopProcess(actionTarget(it))
      if (!c.confirmed) return
      const r = await stopProcess(id, false, c.reviveWatchSeconds)
      ElMessage.success(`已提交停止任务: ${r.id}`)
      goTask(r.id)
      return
    } else if (action === 'force-stop') {
      const c = await confirmStopProcess(actionTarget(it), { force: true })
      if (!c.confirmed) return
      const r = await stopProcess(id, true, c.reviveWatchSeconds)
      ElMessage.success(`已提交强制停止任务: ${r.id}`)
      goTask(r.id)
      return
    } else if (action === 'restart') {
      const ok = await confirmRestartProcess(actionTarget(it))
      if (!ok) return
      const r = await restartProcess(id)
      ElMessage.success(`已提交重启任务: ${r.id}`)
      goTask(r.id)
      return
    } else if (action === 'force-restart') {
      const ok = await confirmRestartProcess(actionTarget(it), { force: true })
      if (!ok) return
      const r = await restartProcess(id, false, true)
      ElMessage.success(`已提交强制重启任务: ${r.id}`)
      goTask(r.id)
      return
    } else if (action === 'health-check') {
      // 同步探活: toast 类型/文案由共享层判定; 探活会刷新业务态与最近探活 → 通知父级重查
      const r = await healthCheckProcess(id)
      ElMessage(processProbeToast({ status: r.status, message: r.message }))
      emitChanged()
      return
    }
  } catch (e) {
    if (!isCancelError(e)) handle(e)
  }
}

/* ---------- 拓扑登记层 ---------- */
const unbindOne = async (it: TopoInstanceVO) => {
  try {
    await ElMessageBox.confirm(
      `将把该实例移出服务集「${it.serviceName ?? ''}」，并同时清空其所在集群记录。通用服务本身不受影响：进程不会停止，之后可随时重新加入。`,
      `移出服务集「${it.processName}」`,
      { confirmButtonText: '确认移出', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await unbindTopoInstances({ instanceIds: [it.id!] })
    ElMessage.success(`已移出「${it.processName}」`)
    emitChanged()
  } catch (e) {
    handle(e)
  }
}

const leaveCluster = async (it: TopoInstanceVO) => {
  const cluName = props.currentClusterName || '当前集群'
  try {
    await ElMessageBox.confirm(
      `将把该实例从集群「${cluName}」移出（当前属于服务集「${it.serviceName ?? ''}」）。只解除实例与集群的关联：实例仍属于其服务集，进程不会停止。若它不在其他集群，之后会显示为「未指定集群」。`,
      `从集群「${cluName}」移出「${it.processName}」`,
      { confirmButtonText: '确认移出', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await removeTopoMembership(it.id!, props.currentClusterId)
    ElMessage.success(`已从集群「${cluName}」移出`)
    emitChanged()
  } catch (e) {
    handle(e)
  }
}

/* ---------- 批量 (勾选行) ---------- */
/** 勾选行 → 明细表行 (共享构建器, 口径同批量移出页) */
const metasOf = (ids: string[]) =>
  ids.map((id) => {
    const m = selectedMeta.value.get(id)
    return { processName: m?.processName ?? id, serviceName: m?.serviceName ?? '', clusterNames: m?.clusterNames ?? [] }
  })

/** 批量条移出下拉分流 (SPEC_TOPO_BATCH_BAR_UX §4): svc→移出服务集, clu→移出本集群 */
const onRemoveCommand = (cmd: string) => {
  if (cmd === 'svc') void batchUnbind()
  else if (cmd === 'clu') void batchLeaveCluster()
}

/* 移出确认走关键词弹窗 (输入「移出」; GitHub 风格输错不关窗) — 明细表与关键词输入合并单弹窗,
 * 复用平台 confirmDeleteWithKeyword 模式; 仅批量条加门槛, 行内单实例移出保持轻确认框 */
const batchUnbind = async () => {
  const ids = [...selectedIds.value]
  if (!ids.length) return
  const ok = await confirmDeleteWithKeyword({
    title: '批量移出服务集',
    message: removeKeywordConfirmMessage(metasOf(ids), { mode: 'svc' }),
    keyword: '移出',
    confirmButtonText: `确认移出 ${ids.length} 个`
  })
  if (!ok) return
  try {
    await unbindTopoInstances({ instanceIds: ids })
    ElMessage.success(`已移出 ${ids.length} 个实例`)
    emitChanged()
  } catch (e) {
    handle(e)
  }
}

const batchLeaveCluster = async () => {
  const ids = [...selectedIds.value]
  if (!ids.length || !props.currentClusterId) return
  const cluName = props.currentClusterName || '当前集群'
  const ok = await confirmDeleteWithKeyword({
    title: `批量移出集群「${cluName}」`,
    message: removeKeywordConfirmMessage(metasOf(ids), { mode: 'clu', clusterName: cluName }),
    keyword: '移出',
    confirmButtonText: `确认移出 ${ids.length} 个`
  })
  if (!ok) return
  try {
    const results = await Promise.allSettled(ids.map((id) => removeTopoMembership(id, props.currentClusterId)))
    const failed = results.filter((r) => r.status === 'rejected').length
    if (failed) ElMessage.warning(`已移出 ${ids.length - failed} 个，${failed} 个失败`)
    else ElMessage.success(`已把 ${ids.length} 个实例移出集群「${cluName}」`)
    emitChanged()
  } catch (e) {
    handle(e)
  }
}

/* ---------- 批量进程操作 (2026-11-28, 复用清单批量链路) ----------
 * 提交键是 processId (后端 process 批量端点吃 processIds, 不是 topo instance id);
 * 勾选快照按业务态预筛 (batchCandidateByState 只看态 — topo 行无 matchPatterns,
 * start 的无特征行交后端 skipped 兜底); 上限/跳过明细/确认弹窗口径与清单页一致。 */
const batchOp = ref<ProcessBatchOp | ''>('')
const batchEligible = ref<SelectedMeta[]>([])
const batchConfirmVisible = ref(false)
const batchSubmitting = ref(false)
const probing = ref(false)
/** 探活是同步 SSH 操作 — 8 并发逐批推进, 避免上百条同时开连接 */
const PROBE_CONCURRENCY = 8

const openBatch = (op: ProcessBatchOp) => {
  const eligible = [...selectedIds.value]
    .map((id) => selectedMeta.value.get(id))
    .filter((m): m is SelectedMeta => !!m?.processId && batchCandidateByState(op, m.businessState))
  if (!eligible.length) {
    ElMessage.warning(`选中实例中没有可批量${PROCESS_BATCH_OP_META[op].actionLabel}的 — 业务态不满足条件`)
    return
  }
  if (eligible.length > PROCESS_BATCH_MAX_ITEMS) {
    ElMessage.warning(`单批最多 ${PROCESS_BATCH_MAX_ITEMS} 条，当前合格 ${eligible.length} 条 — 请先缩小勾选范围`)
    return
  }
  batchOp.value = op
  batchEligible.value = eligible
  batchConfirmVisible.value = true
}

/** 影响面 (确认弹窗): 合格行的去重主机数 / 运行中数 */
const batchHostCount = computed(() =>
  new Set(batchEligible.value.map((m) => m.ip).filter(Boolean)).size)
const batchActiveCount = computed(() =>
  batchEligible.value.filter((m) => m.businessState === PROCESS_BUSINESS_STATE.ACTIVE).length)

const onBatchConfirm = async (params: { force: boolean; reviveWatchSeconds?: number; debug: boolean }) => {
  const op = batchOp.value
  if (!op || !batchEligible.value.length) return
  batchSubmitting.value = true
  try {
    const r: ProcessBatchSubmitVO = await submitBatchOp(
      op,
      batchEligible.value.map((m) => m.processId!),
      {
        force: params.force,
        ...(params.reviveWatchSeconds !== undefined ? { reviveWatchSeconds: params.reviveWatchSeconds } : {}),
        debug: params.debug
      }
    )
    batchConfirmVisible.value = false
    // 部分 skipped → 显式告知 (后端 as-of-now 状态门剔除, 口径同清单页)
    if (r.skipped.length > 0) {
      const detail = r.skipped.slice(0, 3).map((s) => `${s.name ?? s.processId}（${s.reason}）`).join('、')
      ElMessage.warning(`已提交批量任务，其中 ${r.skipped.length} 条被跳过: ${detail}${r.skipped.length > 3 ? ' 等' : ''}`)
    } else {
      ElMessage.success(`已提交批量任务: ${r.task.id}`)
    }
    // ProcessBatchSubmitVO 的嵌套 task 未被 R<> 剥可选性 — id 缺失时不跳转 (极端异常, 留在当前页重查)
    if (r.task.id) goTask(r.task.id)
    else emitChanged()
  } catch (e) {
    // 全部不合格 → 后端 400 (message 含明细), 弹窗保持打开供调整 (口径同清单页)
    if (!isCancelError(e)) handle(e)
  } finally {
    batchSubmitting.value = false
  }
}

const batchProbe = async () => {
  const eligible = [...selectedIds.value]
    .map((id) => selectedMeta.value.get(id))
    .filter((m): m is SelectedMeta => !!m?.processId && m.businessState === PROCESS_BUSINESS_STATE.ACTIVE)
  if (!eligible.length) {
    ElMessage.warning('选中实例中没有运行中的服务可探活（探活仅对运行中实例有意义）')
    return
  }
  if (eligible.length > PROCESS_BATCH_MAX_ITEMS) {
    ElMessage.warning(`单批最多 ${PROCESS_BATCH_MAX_ITEMS} 条，当前 ${eligible.length} 条 — 请先缩小勾选范围`)
    return
  }
  probing.value = true
  try {
    const counts: Record<string, number> = {}
    let failed = 0
    for (let i = 0; i < eligible.length; i += PROBE_CONCURRENCY) {
      const chunk = eligible.slice(i, i + PROBE_CONCURRENCY)
      const results = await Promise.allSettled(chunk.map((m) => healthCheckProcess(m.processId!)))
      for (const r of results) {
        if (r.status === 'fulfilled') counts[r.value.status] = (counts[r.value.status] ?? 0) + 1
        else failed += 1
      }
    }
    const parts = Object.entries(counts).map(([st, n]) => `${PROBE_STATUS_LABEL[st] ?? st} ${n}`)
    if (failed) parts.push(`请求失败 ${failed}`)
    const hasWarn = (counts.FAILED ?? 0) + (counts.DRIFT_MULTI ?? 0) + failed > 0
    if (hasWarn) ElMessage.warning(`批量探活完成：${parts.join(' · ')}`)
    else ElMessage.success(`批量探活完成：${parts.join(' · ')}`)
    emitChanged()
  } catch (e) {
    handle(e)
  } finally {
    probing.value = false
  }
}
</script>

<style scoped>
.tit {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.state-cell {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.match-count-badge {
  flex-shrink: 0;
}
.muted {
  color: var(--el-text-color-placeholder);
  font-size: 12px;
}
.th-hint {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  cursor: help;
}
.th-hint__icon {
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}
.ip-clickable {
  cursor: pointer;
  border-bottom: 1px dashed var(--el-border-color);
}
.ip-clickable:hover {
  color: var(--el-color-primary);
  border-bottom-color: var(--el-color-primary);
}
.path-pop__row {
  display: flex;
  gap: 8px;
  align-items: baseline;
  padding: 2px 0;
  font-size: 13px;
}
.path-pop__lb {
  flex-shrink: 0;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.path-pop__path {
  word-break: break-all;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
}
.label-chip {
  margin-right: 4px;
  margin-bottom: 2px;
  color: var(--sp-surface-raised);
  border: 0;
}
.clu-chip {
  margin-right: 4px;
}
.row-more-btn {
  padding: 4px 6px;
}
.row-more-btn__icon {
  margin-left: 2px;
}
/* 批量条中性容器 (SPEC_TOPO_BATCH_BAR_UX §4): 红色语义只留在移出下拉钮与菜单项 */
.batchbar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  border: 1px solid var(--el-border-color-lighter);
  background: var(--el-fill-color-light);
  border-radius: 8px;
  padding: 8px 12px;
}
.batchbar .cnt {
  font-size: 13px;
}
.batchbar .cnt b {
  color: var(--el-text-color-primary);
}
.remove-btn__icon {
  margin-left: 2px;
}
.pager {
  display: flex;
  justify-content: flex-end;
}
</style>

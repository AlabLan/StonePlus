<template>
  <PageHeader
    :title="detail?.name || `调度 ${id.slice(0, 8)}`"
    :subtitle="detail ? `${formatOperationName(detail.opName)} · ${detail.cronExpression} · ${detail.timezone}` : '正在加载'"
  >
    <template #actions>
      <el-button
        v-if="detail?.enabled"
        type="primary"
        :icon="VideoPlay"
        :loading="acting"
        @click="onTrigger"
      >
        立即触发
      </el-button>
      <el-button
        v-if="detail?.enabled"
        :icon="VideoPause"
        :loading="acting"
        @click="onDisable"
      >
        停用
      </el-button>
      <el-button
        v-else
        type="success"
        :icon="VideoPlay"
        :loading="acting"
        @click="onEnable"
      >
        启用
      </el-button>
      <el-button
        :icon="Edit"
        :disabled="!detail"
        @click="enterEdit"
      >
        修改
      </el-button>
      <el-button
        :icon="Delete"
        :disabled="!detail"
        @click="onDelete"
      >
        删除
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <!-- ============ 概览卡片 ============ -->
    <el-card
      v-if="detail"
      shadow="never"
      class="info-card"
    >
      <template #header>
        <div class="card-header">
          <span>概览</span>
          <el-tag
            v-if="detail.enabled"
            type="success"
            size="small"
          >
            已启用
          </el-tag>
          <el-tag
            v-else
            type="info"
            size="small"
          >
            已停用
          </el-tag>
        </div>
      </template>

      <div class="info-grid">
        <div class="info-item">
          <span class="info-label">作业类型</span>
          <span>{{ formatOperationName(detail.opName) }}</span>
        </div>
        <div class="info-item">
          <span class="info-label">目标范围</span>
          <span v-if="detail.targetFilter?.mode === 'ALL'">全量</span>
          <span v-else-if="detail.targetFilter?.mode === 'SPECIFY'">
            <template v-if="isProcessOp">
              指定 {{ detail.targetFilter.ids?.length || 0 }} 个服务
            </template>
            <template v-else>
              指定 {{ detail.targetFilter.ids?.length || 0 }} 个
            </template>
          </span>
          <span v-else-if="detail.targetFilter?.mode === 'LABEL'">
            按标签（{{ detail.targetFilter.labelIds?.length || 0 }} 个）
          </span>
          <span v-else-if="detail.targetFilter?.mode === 'EXPIRING_WITHIN'">
            临期账号（{{ detail.targetFilter.expireWithinDays ?? 7 }} 天内，含已过期）
          </span>
          <span v-else-if="detail.targetFilter?.mode === 'SERVICE_REFERENCED'">
            服务引用账号（触发时实时重算，含已禁用主机下的账号）
          </span>
          <span
            v-else
            class="muted"
          >-</span>
        </div>
        <div class="info-item">
          <span class="info-label">cron</span>
          <code class="cron-cell">{{ detail.cronExpression }}</code>
        </div>
        <div class="info-item">
          <span class="info-label">时区</span>
          <span>{{ detail.timezone }}</span>
        </div>
        <div class="info-item">
          <span class="info-label">创建者</span>
          <span>{{ detail.creator || '-' }}</span>
        </div>
        <div class="info-item">
          <span class="info-label">创建时间</span>
          <TimeDisplay :iso="detail.createTime" />
        </div>
        <div class="info-item">
          <span class="info-label">更新时间</span>
          <TimeDisplay :iso="detail.updateTime" />
        </div>
        <div class="info-item">
          <span class="info-label">下次触发</span>
          <span v-if="detail.nextFireTime">{{ formatUtc(detail.nextFireTime, settings.timezone) }}</span>
          <span
            v-else
            class="muted"
          >-</span>
        </div>
        <div class="info-item">
          <span class="info-label">上次触发</span>
          <span v-if="detail.lastFireTime">{{ formatUtc(detail.lastFireTime, settings.timezone) }}</span>
          <span
            v-else
            class="muted"
          >-</span>
        </div>
      </div>
    </el-card>

    <!-- ============ 编辑卡片 (inline) ============ -->
    <el-card
      v-if="detail && editing"
      shadow="never"
      class="info-card"
    >
      <template #header>
        <div class="card-header">
          <span>编辑</span>
          <span class="muted">修改后保存将触发 Quartz reschedule（仅 cron/时区变更才会重置 nextFireTime）</span>
        </div>
      </template>
      <el-form
        ref="editFormRef"
        :model="editForm"
        :rules="editFormRules"
        label-width="120px"
      >
        <el-form-item label="作业类型">
          <el-input
            :model-value="formatOperationName(detail?.opName)"
            disabled
            style="max-width: 360px"
          >
            <template #append>
              <el-tooltip
                content="作业类型决定目标语义（账号 / 主机 / 服务），创建后不可修改"
                placement="top"
              >
                <span class="lock-hint">🔒 不可修改</span>
              </el-tooltip>
            </template>
          </el-input>
        </el-form-item>

        <ScheduleFormFields
          ref="fieldsRef"
          v-model="editForm"
          :op-name="detail?.opName ?? ''"
          :show-templates="true"
        />

        <el-form-item>
          <el-button
            type="primary"
            :loading="saving"
            @click="onSave"
          >
            保存
          </el-button>
          <el-button @click="cancelEdit">
            取消
          </el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- ============ 执行历史 ============ -->
    <el-card
      shadow="never"
      class="info-card"
    >
      <template #header>
        <span>执行历史 ({{ historyTotal }})</span>
      </template>

      <el-table
        v-loading="historyLoading"
        :data="historyRows"
        size="small"
        style="width: 100%"
      >
        <el-table-column
          label="状态"
          width="100"
        >
          <template #default="{ row }">
            <TaskStatusBadge :status="row.status as TaskStatus" />
          </template>
        </el-table-column>
        <el-table-column
          label="触发"
          width="90"
        >
          <template #default="{ row }">
            <StatusTag
              :value="row.triggerType"
              :meta-map="TASK_TRIGGER_TYPE_META"
            />
          </template>
        </el-table-column>
        <el-table-column
          label="操作员"
          width="120"
        >
          <template #default="{ row }">
            <span v-if="row.operator">{{ row.operator }}</span>
            <span
              v-else
              class="muted"
            >-</span>
          </template>
        </el-table-column>
        <el-table-column
          label="进度"
          width="200"
        >
          <template #default="{ row }">
            <el-progress
              :percentage="row.totalCount ? Math.floor((row.successCount / row.totalCount) * 100) : 0"
              :stroke-width="12"
              :status="historyProgressStatus(row.status)"
            />
            <span
              class="muted"
              style="margin-left: 6px; font-size: var(--sp-font-size-xs)"
            >
              {{ row.successCount }}/{{ row.totalCount }}
            </span>
          </template>
        </el-table-column>
        <el-table-column
          label="创建时间"
          width="180"
        >
          <template #default="{ row }">
            <TimeDisplay :iso="row.createTime" />
          </template>
        </el-table-column>
        <el-table-column
          label="操作"
          width="100"
          fixed="right"
        >
          <template #default="{ row }">
            <el-button
              text
              type="primary"
              size="small"
              @click="$router.push({
                path: `/task/${row.id as string}`,
                query: { from: 'scheduled-tasks', fromId: props.id }
              })"
            >
              详情
            </el-button>
          </template>
        </el-table-column>
        <template #empty>
          <EmptyState description="该调度尚无执行记录" />
        </template>
      </el-table>
      <div class="pagination">
        <el-pagination
          v-model:current-page="historyPage.current"
          v-model:page-size="historyPage.size"
          :total="historyTotal"
          :page-sizes="[10, 20, 50]"
          layout="total, sizes, prev, pager, next"
          @size-change="loadHistory"
          @current-change="loadHistory"
        />
      </div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { VideoPlay, VideoPause, Edit, Delete } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import TaskStatusBadge from '@/components/common/TaskStatusBadge.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import ScheduleFormFields, { type ScheduleFormModel } from '@/components/business/ScheduleFormFields.vue'
import {
  getSchedule,
  updateSchedule,
  enableSchedule,
  disableSchedule,
  triggerSchedule,
  deleteSchedule,
  listScheduleTasks,
  type ScheduledTaskVO,
  type TargetFilter
} from '@/api/schedule'
import type { TaskVO } from '@/api/task'
import { TASK_TRIGGER_TYPE_META, type TaskStatus } from '@/constants/enums'
import { useSettingsStore } from '@/stores/settings'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { isCancelError } from '@/utils/errors'
import { formatOperationName } from '@/utils/operationLabel'
import { formatUtc } from '@/utils/datetime'

const props = defineProps<{ id: string }>()
const router = useRouter()
const settings = useSettingsStore()
const { handle } = useErrorHandler()

const detail = ref<ScheduledTaskVO | null>(null)
const acting = ref(false)
const saving = ref(false)
const editing = ref(false)

const editFormRef = ref<FormInstance>()
/** 共享字段组件 — 提供校验规则 */
const fieldsRef = ref<InstanceType<typeof ScheduleFormFields>>()
const editForm = reactive<ScheduleFormModel>({
  name: '',
  targetMode: 'ALL',
  selectedIds: [],
  selectedLabelIds: [],
  expireWithinDays: 7,
  cronExpression: '',
  timezone: 'Asia/Shanghai'
})

/** 共享字段校验 (编辑页 opName 锁定, 无 opName 校验) */
const editFormRules = computed<FormRules>(() => fieldsRef.value?.rules ?? {})

/** 进程纳管 op (processHealthCheck / processRestart) — 概览 SPECIFY 文案区分纳管 */
const isProcessOp = computed(
  () => detail.value?.opName === 'processHealthCheck' || detail.value?.opName === 'processRestart'
)

// ============== 概览 ==============
async function load() {
  try {
    detail.value = await getSchedule(props.id)
  } catch (e) {
    handle(e)
  }
}

// ============== 启停 / 触发 / 删除 ==============
async function onEnable() {
  acting.value = true
  try {
    detail.value = await enableSchedule(props.id)
    ElMessage.success('已启用')
  } catch (e) {
    handle(e)
  } finally {
    acting.value = false
  }
}

async function onDisable() {
  acting.value = true
  try {
    detail.value = await disableSchedule(props.id)
    ElMessage.success('已停用')
  } catch (e) {
    handle(e)
  } finally {
    acting.value = false
  }
}

async function onTrigger() {
  acting.value = true
  try {
    await triggerSchedule(props.id)
    ElMessage.success('已触发，请稍后刷新查看执行记录')
    await loadHistory()
  } catch (e) {
    handle(e)
  } finally {
    acting.value = false
  }
}

async function onDelete() {
  try {
    await ElMessageBox.confirm(
      `删除调度 ${detail.value?.name} 后无法恢复，确认继续？历史执行记录保留。`,
      '删除调度',
      {
        type: 'warning',
        confirmButtonText: '确认删除',
        cancelButtonText: '取消'
      }
    )
  } catch (e) {
    if (isCancelError(e)) return
    handle(e)
    return
  }
  try {
    await deleteSchedule(props.id)
    ElMessage.success('已删除')
    router.replace('/scheduled-tasks')
  } catch (e) {
    handle(e)
  }
}

// ============== 编辑 ==============
function enterEdit() {
  if (!detail.value) return
  editForm.name = detail.value.name || ''
  editForm.cronExpression = detail.value.cronExpression || ''
  editForm.timezone = detail.value.timezone || 'Asia/Shanghai'
  // schema.d.ts 尚未 gen:api（新模式未进 schema），按手写 TargetFilter 联合类型读，兼容 SERVICE_REFERENCED
  const tf = detail.value.targetFilter as TargetFilter | undefined
  if (tf?.mode === 'SPECIFY') {
    editForm.targetMode = 'SPECIFY'
    editForm.selectedIds = [...(tf.ids || [])]
    editForm.selectedLabelIds = []
  } else if (tf?.mode === 'LABEL') {
    editForm.targetMode = 'LABEL'
    editForm.selectedLabelIds = [...(tf.labelIds || [])]
    editForm.selectedIds = []
  } else if (tf?.mode === 'EXPIRING_WITHIN') {
    editForm.targetMode = 'EXPIRING_WITHIN'
    editForm.expireWithinDays = tf.expireWithinDays ?? 7
    editForm.selectedIds = []
    editForm.selectedLabelIds = []
  } else if (tf?.mode === 'SERVICE_REFERENCED') {
    editForm.targetMode = 'SERVICE_REFERENCED'
    editForm.selectedIds = []
    editForm.selectedLabelIds = []
  } else {
    editForm.targetMode = 'ALL'
    editForm.selectedIds = []
    editForm.selectedLabelIds = []
  }
  editing.value = true
}

function cancelEdit() {
  editing.value = false
}

async function onSave() {
  if (!editFormRef.value) return
  try {
    await editFormRef.value.validate()
  } catch {
    return
  }
  saving.value = true
  try {
    const targetFilter: TargetFilter =
      editForm.targetMode === 'ALL'
        ? { mode: 'ALL', ids: null }
        : editForm.targetMode === 'EXPIRING_WITHIN'
          ? { mode: 'EXPIRING_WITHIN', ids: null, expireWithinDays: editForm.expireWithinDays }
          : editForm.targetMode === 'SERVICE_REFERENCED'
            ? { mode: 'SERVICE_REFERENCED', ids: null }
            : editForm.targetMode === 'LABEL'
              ? { mode: 'LABEL', ids: null, labelIds: [...editForm.selectedLabelIds] }
              : { mode: 'SPECIFY', ids: [...editForm.selectedIds] }

    detail.value = await updateSchedule(props.id, {
      name: editForm.name.trim(),
      targetFilter,
      cronExpression: editForm.cronExpression.trim(),
      timezone: editForm.timezone
    })
    ElMessage.success('已保存')
    editing.value = false
  } catch (e) {
    handle(e)
  } finally {
    saving.value = false
  }
}

// ============== 执行历史 ==============
const historyRows = ref<TaskVO[]>([])
const historyTotal = ref(0)
const historyLoading = ref(false)
const historyPage = reactive({ current: 1, size: 10 })

async function loadHistory() {
  historyLoading.value = true
  try {
    const r = await listScheduleTasks(props.id, {
      current: historyPage.current,
      size: historyPage.size
    })
    historyRows.value = r.records
    historyTotal.value = r.total
  } catch (e) {
    handle(e)
  } finally {
    historyLoading.value = false
  }
}

function historyProgressStatus(s: string | undefined): 'success' | 'exception' | 'warning' | undefined {
  if (s === 'FAILED') return 'exception'
  if (s === 'PARTIAL') return 'warning'
  if (s === 'SUCCESS' || s === 'SKIPPED' || s === 'CANCELLED') return 'success'
  return undefined
}

onMounted(() => {
  load()
  loadHistory()
})
</script>

<style scoped>
.card-header {
  display: flex;
  align-items: center;
  gap: var(--sp-space-2);
}

.lock-hint {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-xs);
  white-space: nowrap;
}

.info-card {
  margin-bottom: var(--sp-space-4);
  width: 100%;
}

/* 表格撑满卡片: 部分列固定宽度, 弹性列用 min-width, 配合 table-layout: fixed
   让列宽按比例分剩余空间, 避免列宽总和不足导致表格看起来比卡片窄 */
.cron-preview__table,
.info-card :deep(.el-table) {
  width: 100%;
}

.info-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 12px 24px;
}

.info-item {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.info-label {
  flex-shrink: 0;
  width: 80px;
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}

.cron-cell {
  font-family: var(--sp-font-mono, 'SFMono-Regular', Menlo, monospace);
  font-size: var(--sp-font-size-xs);
  background: var(--sp-bg-soft);
  padding: 2px 6px;
  border-radius: 3px;
  color: var(--sp-text-secondary);
}

.pagination {
  display: flex;
  justify-content: flex-end;
  margin-top: var(--sp-space-3);
}

.form-help-preview {
  margin-top: 8px;
}
</style>

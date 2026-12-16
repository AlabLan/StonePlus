<template>
  <PageHeader
    :title="task?.taskName || task?.uploadFileName || '分发任务详情'"
    :subtitle="task ? (task.taskName ? `Excel: ${task.uploadFileName}` : '') : ''"
  >
    <template #actions>
      <template v-if="task && task.status === 'DRAFT'">
        <el-button
          type="primary"
          :loading="preflighting"
          @click="onPreflight"
        >
          预检
        </el-button>
        <el-button
          :disabled="task.preflightStatus === 'NONE'"
          @click="onSubmitClick"
        >
          执行
        </el-button>
        <el-button @click="reuploadVisible = true">
          重新上传 Excel
        </el-button>
        <el-button
          type="danger"
          plain
          @click="onDelete"
        >
          删除
        </el-button>
      </template>
      <el-button
        v-if="task && isTaskTerminal"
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
    <!-- 任务摘要 -->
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
          :meta-map="FILE_DIST_TASK_STATUS_META"
        />
      </el-descriptions-item>
      <el-descriptions-item label="行数">
        {{ task.rowCount }} (有效 {{ task.validCount }} / 无效 {{ task.invalidCount }})
      </el-descriptions-item>
      <el-descriptions-item label="预检">
        <StatusTag
          :value="task.preflightStatus"
          :meta-map="FILE_DIST_PREFLIGHT_STATUS_META"
        />
      </el-descriptions-item>
      <el-descriptions-item label="操作人">
        {{ task.operator }}
      </el-descriptions-item>
      <el-descriptions-item
        v-if="isTaskTerminal"
        label="执行结果"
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
        <span
          v-if="task.invalidCount > 0"
          class="muted"
        > · 无效 {{ task.invalidCount }} 行未参与执行</span>
        <span
          v-if="task.durationMs"
          class="muted"
        > · 耗时 {{ formatDuration(task.durationMs) }}</span>
      </el-descriptions-item>
      <el-descriptions-item
        v-if="task.errorMessage"
        label="任务信息"
        :span="3"
      >
        <span class="result-failed">{{ task.errorMessage }}</span>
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
    </el-descriptions>

    <el-alert
      v-if="task && task.status === 'DRAFT' && task.preflightStatus === 'NONE'"
      class="draft-hint"
      type="info"
      :closable="false"
      show-icon
      title="提交执行前需要先预检: 平台会逐台连接源/目标主机, 检查源文件存在性与大小、目标目录可写、磁盘余量与同名文件, 结果直接标注到下方行上。"
    />

    <!-- 行筛选: 状态 = chip 条; 同名已存在 = 单 chip 切换 (唯一值得圈出的异常子集);
         模式/目标已存在时 = 常显下拉; 源/目标 = 表头文本, 可组合; 纯前端 + 客户端分页 -->
    <StatusChipBar
      v-if="rows.length > 0"
      :model-value="chipStatus"
      :meta="ROW_CHIP_META"
      :counts="rowCounts"
      @update:model-value="onChipStatus"
    />
    <div
      v-if="rows.length > 0"
      class="preflight-filter-row"
    >
      <button
        type="button"
        class="conflict-chip"
        :class="{ 'is-active': conflictOnly, 'is-zero': conflictCount === 0 }"
        @click="toggleConflictOnly"
      >
        <span class="conflict-chip__label">同名已存在</span>
        <span class="conflict-chip__count">{{ conflictCount }}</span>
      </button>
      <span class="filter-spacer" />
      <div class="filter-selects">
        <el-select
          v-model="modeFilterValues"
          multiple
          collapse-tags
          clearable
          size="small"
          placeholder="模式"
          class="filter-select"
        >
          <el-option
            label="文件"
            value="FILE"
          />
          <el-option
            label="目录"
            value="DIR"
          />
        </el-select>
        <el-select
          v-model="policySelectValues"
          multiple
          collapse-tags
          clearable
          size="small"
          placeholder="目标已存在时"
          class="filter-select"
        >
          <el-option
            v-for="policy in policyOptions"
            :key="policy.value"
            :label="policy.label"
            :value="policy.value"
          />
        </el-select>
      </div>
    </div>

    <el-table
      v-loading="rowLoading && rows.length === 0"
      :data="pagedRows"
      row-key="id"
    >
      <el-table-column type="expand">
        <template #default="{ row }">
          <div class="row-expand">
            <p>
              <span class="expand-label">源</span>
              {{ formatEndpoint(row as FileDistRowVO, true) }}
            </p>
            <p>
              <span class="expand-label">目标</span>
              {{ formatEndpoint(row as FileDistRowVO, false) }}
            </p>
            <p v-if="row.preCommand">
              <span class="expand-label">传输前命令</span>
              <code>{{ row.preCommand }}</code>
            </p>
            <p v-if="row.postCommand">
              <span class="expand-label">传输后命令</span>
              <code>{{ row.postCommand }}</code>
            </p>
            <p v-if="row.srcMd5">
              <span class="expand-label">源 MD5</span>
              <code>{{ row.srcMd5 }}</code>
            </p>
            <p v-if="row.dstMd5">
              <span class="expand-label">目标 MD5</span>
              <code>{{ row.dstMd5 }}</code>
            </p>
            <p v-if="row.backupPath">
              <span class="expand-label">备份路径</span>
              <code>{{ row.backupPath }}</code>
            </p>
            <p
              v-if="row.errorMessage"
              class="row-error"
            >
              <span class="expand-label">失败原因</span>
              {{ row.errorMessage }}
            </p>
            <el-button
              link
              type="primary"
              @click="openCommandLog(row as FileDistRowVO)"
            >
              查看命令日志
            </el-button>
          </div>
        </template>
      </el-table-column>
      <el-table-column
        label="行号"
        prop="rowNum"
        width="70"
      />
      <el-table-column
        label="源"
        min-width="230"
      >
        <template #header>
          <div class="col-filter">
            <span>源</span>
            <el-input
              v-model="srcFilter"
              size="small"
              clearable
              placeholder="IP/账号/路径"
            />
          </div>
        </template>
        <template #default="{ row }">
          <div class="cell-endpoint">
            <StatusTag
              :value="row.srcLocation"
              :meta-map="FILE_DIST_SRC_LOCATION_META"
            />
            <StatusTag
              :value="row.srcType"
              :meta-map="FILE_DIST_SRC_TYPE_META"
            />
            <span class="cell-path">{{ row.srcLocation === 'LOCAL' ? '本机' : row.srcIp }}</span>
            <span class="cell-path muted">{{ row.srcPath }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column
        label="目标"
        min-width="230"
      >
        <template #header>
          <div class="col-filter">
            <span>目标</span>
            <el-input
              v-model="dstFilter"
              size="small"
              clearable
              placeholder="IP/账号/路径"
            />
          </div>
        </template>
        <template #default="{ row }">
          <div class="cell-endpoint">
            <span class="cell-path">{{ row.dstIp }} ({{ row.dstUsername }})</span>
            <span class="cell-path">{{ landingPath(row as FileDistRowVO) }}</span>
            <el-tooltip
              v-if="row.dstName"
              :content="`目标名称 ${row.dstName}（Excel 填写）· 源名称 ${String(row.srcPath).substring(String(row.srcPath).lastIndexOf('/') + 1)}`"
              placement="top"
            >
              <el-tag
                type="primary"
                size="small"
                effect="plain"
              >
                改名: {{ row.dstName }}
              </el-tag>
            </el-tooltip>
            <el-tag
              v-if="row.mkdirFlag"
              type="info"
              size="small"
              effect="plain"
            >
              父目录不存在时自动创建
            </el-tag>
          </div>
        </template>
      </el-table-column>
      <el-table-column
        label="目标已存在时"
        width="110"
      >
        <template #default="{ row }">
          <span class="cell-path">{{ policyLabel(row as FileDistRowVO) }}</span>
        </template>
      </el-table-column>
      <el-table-column
        label="预检结果"
        width="150"
        sortable
        :sort-method="precheckSort"
      >
        <template #default="{ row }">
          <!-- 三种远端事实: 同名已存在 / 无同名 / 父目录不存在 (后者与自动创建勾选组合) -->
          <el-tag
            v-if="row.dstExists === true"
            type="warning"
            size="small"
            effect="light"
          >
            同名已存在
          </el-tag>
          <el-tag
            v-else-if="row.dstParentExists === false && row.mkdirFlag"
            type="primary"
            size="small"
            effect="plain"
          >
            无同名 · 父目录将创建
          </el-tag>
          <el-tag
            v-else-if="row.dstParentExists === false"
            type="danger"
            size="small"
            effect="plain"
          >
            父目录不存在
          </el-tag>
          <span
            v-else-if="row.dstExists === false"
            class="muted"
          >无同名</span>
          <span
            v-else
            class="muted"
          >未预检</span>
        </template>
      </el-table-column>
      <el-table-column
        label="预期结果"
        width="120"
        sortable
        :sort-method="expectationSort"
      >
        <template #default="{ row }">
          <span :class="expectationClass(row as FileDistRowVO)">{{ expectedOutcome(row as FileDistRowVO) }}</span>
        </template>
      </el-table-column>
      <el-table-column
        label="状态"
        width="170"
      >
        <template #default="{ row }">
          <StatusTag
            :value="row.status"
            :meta-map="FILE_DIST_ITEM_STATUS_META"
          />
          <div
            v-if="row.status === 'RUNNING' && row.stage"
            class="stage-text"
          >
            {{ FILE_DIST_STAGE_META[row.stage as FileDistStage] ?? row.stage }}
          </div>
        </template>
      </el-table-column>
      <el-table-column
        label="传输量"
        width="190"
      >
        <template #default="{ row }">
          <template v-if="row.status === 'RUNNING' && row.stage === 'TRANSFER'">
            <el-progress
              :percentage="transferPercent(row as FileDistRowVO)"
              :stroke-width="12"
            />
            <div class="stage-text">
              {{ formatBytes(row.bytesTransferred) }}<span v-if="row.srcFileSize"> / {{ formatBytes(row.srcFileSize) }}</span>
              <span v-if="speeds.get(row.id)"> · {{ formatBytes(speeds.get(row.id)) }}/s (估算)</span>
            </div>
          </template>
          <span
            v-else-if="transferSummary(row as FileDistRowVO)"
            class="transfer-done"
          >{{ transferSummary(row as FileDistRowVO) }}</span>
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
      v-if="!rowLoading && rows.length === 0"
      description="暂无行数据"
    />

    <!-- 客户端分页 (筛选后的行集切片; 行数护栏 100, 不需要后端分页) -->
    <el-pagination
      v-model:current-page="rowPage.current"
      v-model:page-size="rowPage.size"
      class="row-pagination"
      layout="total, sizes, prev, pager, next"
      :total="filteredRows.length"
      :page-sizes="[10, 20, 50, 100]"
    />
  </div>

  <!-- 执行确认: 明示跳过无效行 -->
  <el-dialog
    v-model="submitVisible"
    title="确认执行"
    width="440px"
  >
    <p v-if="invalidRowCount > 0">
      将执行 <b>{{ executableRowCount }}</b> 行, 跳过 <b>{{ invalidRowCount }}</b> 行无效行 (静态校验或预检失败)。
      无效行的修复方式是修改 Excel 后在本页「重新上传」, 会覆盖当前草稿。
    </p>
    <p v-else>
      将执行 <b>{{ executableRowCount }}</b> 行。
    </p>
    <p class="muted">
      每行的阶段与传输进度会实时刷新在本页; 任务执行后不支持中途取消, 请确认无误再提交。
    </p>
    <template #footer>
      <el-button @click="submitVisible = false">
        再检查一下
      </el-button>
      <el-button
        type="primary"
        :loading="submitting"
        @click="onSubmit"
      >
        开始执行
      </el-button>
    </template>
  </el-dialog>

  <!-- 重新上传: 覆盖当前 DRAFT 行集 -->
  <el-dialog
    v-model="reuploadVisible"
    title="重新上传 Excel (覆盖当前草稿)"
    width="480px"
    @closed="onReuploadClosed"
  >
    <el-alert
      class="upload-tip"
      type="warning"
      :closable="false"
      show-icon
    >
      <p>上传后当前草稿的行集将被整体替换 (包括预检结果), 任务本身保留。</p>
      <p>支持在草稿态反复修正; 已提交或已结束的任务不可覆盖。</p>
    </el-alert>
    <el-form
      label-width="80px"
      class="upload-form"
    >
      <el-form-item label="任务名称">
        <el-input
          v-model="reuploadName"
          maxlength="128"
          placeholder="选填, 修改后覆盖原名称"
        />
      </el-form-item>
    </el-form>
    <el-upload
      drag
      accept=".xlsx"
      :auto-upload="false"
      :limit="1"
      :on-change="onReuploadPicked"
      :file-list="reuploadFileList"
    >
      <el-icon class="el-icon--upload">
        <UploadFilled />
      </el-icon>
      <div class="el-upload__text">
        拖拽 .xlsx 到此处, 或点击选择
      </div>
    </el-upload>
    <template #footer>
      <el-button @click="reuploadVisible = false">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="reuploading"
        :disabled="!reuploadFile"
        @click="onReupload"
      >
        覆盖草稿
      </el-button>
    </template>
  </el-dialog>

  <!-- 命令日志抽屉 -->
  <el-drawer
    v-model="logVisible"
    :title="`第 ${logRow?.rowNum ?? ''} 行命令日志`"
    size="560px"
  >
    <div
      v-if="logLoading"
      v-loading="logLoading"
      class="log-loading"
    />
    <template v-else-if="logEntries.length > 0">
      <div
        v-for="(entry, index) in logEntries"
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
          <span class="log-stage">{{ FILE_DIST_STAGE_META[entry.stage as FileDistStage] ?? entry.stage }}</span>
          <span :class="entry.exitCode === 0 ? 'log-ok' : 'log-fail'">
            exit {{ entry.exitCode ?? '-' }}
          </span>
          <span class="muted">{{ formatDuration(entry.durationMs) }}</span>
        </div>
        <pre class="log-command">{{ entry.command }}</pre>
        <pre
          v-if="entry.stderrTail"
          class="log-output log-output--err"
        >{{ entry.stderrTail }}</pre>
        <pre
          v-else-if="entry.stdoutTail"
          class="log-output"
        >{{ entry.stdoutTail }}</pre>
      </div>
    </template>
    <el-empty
      v-else
      description="该行没有命令记录"
    />
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { Refresh, UploadFilled } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import StatusChipBar from '@/components/common/StatusChipBar.vue'
import { useFileDistPolling } from '@/composables/useFileDistPolling'
import {
  deleteFileDistTask,
  getFileDistRow,
  importFileDistExcel,
  preflightFileDist,
  submitFileDist
} from '@/api/fileDist'
import type { FileDistRowVO } from '@/api/fileDist'
import {
  FILE_DIST_EXIST_POLICY_META,
  FILE_DIST_ITEM_STATUS_META,
  FILE_DIST_PREFLIGHT_STATUS_META,
  FILE_DIST_SRC_LOCATION_META,
  FILE_DIST_SRC_TYPE_META,
  FILE_DIST_STAGE_META,
  FILE_DIST_TASK_STATUS_META,
  FILE_DIST_TASK_TERMINAL_STATUSES
} from '@/constants/enums'
import type { FileDistExistPolicy, FileDistStage } from '@/constants/enums'

interface CommandLogEntry {
  stage: string
  command: string
  exitCode: number | null
  stdoutTail: string | null
  stderrTail: string | null
  durationMs: number
  source: 'USER' | 'PLATFORM'
}

const props = defineProps<{ taskId: string }>()
const router = useRouter()

const { task, rows, loading: rowLoading, speeds, start, refetch } = useFileDistPolling(
  computed(() => props.taskId)
)

const preflighting = ref(false)
const submitVisible = ref(false)
const submitting = ref(false)
const reuploadVisible = ref(false)
const reuploading = ref(false)
const reuploadFile = ref<File | null>(null)
const reuploadFileList = ref<{ name: string }[]>([])
/** 重传时的任务名称 (打开对话框时预填当前名称, 可改名; 留空保持原名) */
const reuploadName = ref('')

// ============== 行级筛选 (状态 chip 条 + 同名已存在单 chip + 模式/目标已存在时下拉 + 源/目标文本) ==============

/** 状态: chip 条单选; 同名已存在: 单 chip 切换 (异常子集); 模式/目标已存在时: 多选下拉; 源/目标: 表头文本输入 */
const statusFilterValues = ref<string[]>([])
const conflictOnly = ref(false)
const modeFilterValues = ref<string[]>([])
const policySelectValues = ref<string[]>([])
const srcFilter = ref('')
const dstFilter = ref('')

const logVisible = ref(false)
const logLoading = ref(false)
const logRow = ref<FileDistRowVO | null>(null)
const logEntries = ref<CommandLogEntry[]>([])

const isTaskTerminal = computed(
  () => task.value != null && FILE_DIST_TASK_TERMINAL_STATUSES.has(task.value.status)
)

/** chip 条顺序 = 关注优先序 (需要人处理的在前); 计数为全量行口径 */
const ROW_CHIP_META: Record<string, { label: string; tagType: string }> = {
  INVALID: FILE_DIST_ITEM_STATUS_META.INVALID,
  RUNNING: FILE_DIST_ITEM_STATUS_META.RUNNING,
  PENDING: FILE_DIST_ITEM_STATUS_META.PENDING,
  FAILED: FILE_DIST_ITEM_STATUS_META.FAILED,
  SUCCESS: FILE_DIST_ITEM_STATUS_META.SUCCESS,
  SKIPPED: FILE_DIST_ITEM_STATUS_META.SKIPPED,
  CANCELLED: FILE_DIST_ITEM_STATUS_META.CANCELLED
}

/** 同名已存在单 chip — 预检三态里唯一值得圈出的异常子集; 其余情况靠预检结果列与排序 */
const conflictCount = computed(
  () => rows.value.filter((row) => row.dstExists === true).length
)

function toggleConflictOnly() {
  conflictOnly.value = !conflictOnly.value
  rowPage.value.current = 1
}

/** 目标已存在时常显下拉选项 (声明维度, 与 Excel 列头同词) */
const policyOptions = (Object.keys(FILE_DIST_EXIST_POLICY_META) as FileDistExistPolicy[])
  .map((key) => ({ label: FILE_DIST_EXIST_POLICY_META[key].label, value: key }))

function policyLabel(row: FileDistRowVO): string {
  return FILE_DIST_EXIST_POLICY_META[row.existPolicy as FileDistExistPolicy]?.label ?? row.existPolicy
}

const rowCounts = computed<Record<string, number>>(() => {
  const counts: Record<string, number> = {}
  for (const row of rows.value) {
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

const filteredRows = computed(() => {
  const srcKeyword = srcFilter.value.trim().toLowerCase()
  const dstKeyword = dstFilter.value.trim().toLowerCase()
  return rows.value.filter((row) => {
    if (statusFilterValues.value.length > 0 && !statusFilterValues.value.includes(row.status)) {
      return false
    }
    if (conflictOnly.value && row.dstExists !== true) {
      return false
    }
    if (modeFilterValues.value.length > 0 && !modeFilterValues.value.includes(row.srcType)) {
      return false
    }
    if (policySelectValues.value.length > 0 && !policySelectValues.value.includes(row.existPolicy)) {
      return false
    }
    if (srcKeyword) {
      const src = [row.srcIp, row.srcUsername, row.srcPath].filter(Boolean).join(' ').toLowerCase()
      if (!src.includes(srcKeyword)) return false
    }
    if (dstKeyword) {
      const dst = [row.dstIp, row.dstUsername, row.dstPath, row.dstName]
        .filter(Boolean).join(' ').toLowerCase()
      if (!dst.includes(dstKeyword)) return false
    }
    return true
  })
})

/** 客户端分页切片 — 筛选/行集变化时回到第一页 */
const rowPage = ref({ current: 1, size: 20 })
const pagedRows = computed(() => {
  const start = (rowPage.value.current - 1) * rowPage.value.size
  return filteredRows.value.slice(start, start + rowPage.value.size)
})
watch(
  [statusFilterValues, conflictOnly, modeFilterValues, policySelectValues, srcFilter, dstFilter],
  () => {
    rowPage.value.current = 1
  }
)
watch(rows, () => {
  // 行集整体替换 (重传覆盖) 或轮询刷新后, 页码可能越界 → 回到第一页
  const maxPage = Math.max(1, Math.ceil(filteredRows.value.length / rowPage.value.size))
  if (rowPage.value.current > maxPage) {
    rowPage.value.current = 1
  }
})

const invalidRowCount = computed(
  () => rows.value.filter((row) => row.status === 'INVALID').length
)
const executableRowCount = computed(
  () => rows.value.filter((row) => row.status === 'PENDING').length
)

// ============== 运行中动态耗时 (1s tick, 镜像 TaskDetailView observeTimer 模式) ==============

const nowTick = ref(Date.now())
let tickTimer: ReturnType<typeof setInterval> | null = null

const runningElapsedMs = computed<number | null>(() => {
  const t = task.value
  if (!t || t.status !== 'RUNNING' || !t.startedAt) return null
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
})

// 重传对话框打开时预填当前任务名称 (可改名, 留空保持原名)
watch(reuploadVisible, (visible) => {
  if (visible) {
    reuploadName.value = task.value?.taskName ?? ''
  }
})

function transferPercent(row: FileDistRowVO): number {
  if (!row.srcFileSize) return 0
  return Math.min(100, Math.floor(((row.bytesTransferred ?? 0) / row.srcFileSize) * 100))
}

/**
 * 终态行的传输量摘要 — "共 X · 平均 Y/s" (成功) / "已传 X · 平均 Y/s" (失败/取消).
 * 平均速度 = 已传字节 / 行耗时; 传输中断的行已传值是失败瞬间回写的, 据实展示.
 */
function transferSummary(row: FileDistRowVO): string | null {
  if (row.status === 'PENDING' || row.status === 'RUNNING' || row.status === 'INVALID') return null
  const total = (row.bytesTransferred ?? 0) > 0
    ? row.bytesTransferred!
    : (row.status === 'SUCCESS' ? row.srcFileSize ?? 0 : 0)
  if (total <= 0) return null
  const label = row.status === 'SUCCESS' ? '共' : '已传'
  if (!row.durationMs || row.durationMs <= 0) return `${label} ${formatBytes(total)}`
  const avg = total / (row.durationMs / 1000)
  return `${label} ${formatBytes(total)} · 平均 ${formatBytes(avg)}/s`
}

function formatBytes(bytes: number | null | undefined): string {
  if (bytes == null) return '-'
  if (bytes >= 1024 ** 3) return `${(bytes / 1024 ** 3).toFixed(2)} GB`
  if (bytes >= 1024 ** 2) return `${(bytes / 1024 ** 2).toFixed(1)} MB`
  if (bytes >= 1024) return `${(bytes / 1024).toFixed(0)} KB`
  return `${bytes} B`
}

function formatDuration(ms: number | null | undefined): string {
  if (ms == null) return '-'
  if (ms < 1000) return `${ms}ms`
  const s = Math.floor(ms / 1000)
  if (s < 60) return `${s}s`
  const m = Math.floor(s / 60)
  if (m < 60) return `${m}m${s % 60}s`
  return `${Math.floor(m / 60)}h${m % 60}m`
}

/** 最终落位完整路径 = {目标父目录}/{目标名称 || 源名称} (与后端 targetPathOf 语义一致) */
function landingPath(row: FileDistRowVO): string {
  const name = row.dstName || row.srcPath.substring(row.srcPath.lastIndexOf('/') + 1)
  return row.dstPath.endsWith('/') ? row.dstPath + name : `${row.dstPath}/${name}`
}

/**
 * 预期结果 = 预检快照 × 声明规则的静态推演 (预检时点的预测, 执行前后不变;
 * 实际结果由状态列负责 — 两列相邻可对照"预期 vs 实际"的偏差, 如预检说同名而
 * 执行时已被删, 实际落位 ≠ 预期跳过, 这正是 TOCTOU 窗口的可见化).
 */
function expectedOutcome(row: FileDistRowVO): string {
  if (row.status === 'INVALID') return '—'
  if (row.dstExists == null) return '未知（预检后可知）'
  if (row.dstExists === false) return '正常落位'
  if (row.existPolicy === 'SKIP') return '跳过'
  if (row.existPolicy === 'BACKUP_OVERWRITE') return '备份后覆盖'
  return '覆盖'
}

function expectationClass(row: FileDistRowVO): string {
  if (row.dstExists === true && row.status !== 'INVALID') return 'expect-conflict'
  return 'muted'
}

/** 预检结果排序 (异常优先): 同名已存在 → 父目录不存在 → 父目录将创建 → 无同名 → 未预检 */
function precheckSort(a: FileDistRowVO, b: FileDistRowVO): number {
  const rank = (row: FileDistRowVO) => {
    if (row.dstExists === true) return 0
    if (row.dstParentExists === false) return row.mkdirFlag ? 2 : 1
    if (row.dstExists === false) return 3
    return 4
  }
  return rank(a) - rank(b)
}

/** 预期结果排序: 冲突推演 → 正常落位 → 未知 → 无效 (异常预期优先) */
function expectationSort(a: FileDistRowVO, b: FileDistRowVO): number {
  const rank = (row: FileDistRowVO) => {
    if (row.status === 'INVALID') return 3
    if (row.dstExists == null) return 2
    if (row.dstExists === false) return 1
    return 0
  }
  return rank(a) - rank(b)
}

function formatEndpoint(row: FileDistRowVO, isSource: boolean): string {
  if (isSource) {
    return row.srcLocation === 'LOCAL'
      ? `平台本机 ${row.srcPath} (${FILE_DIST_SRC_TYPE_META[row.srcType]?.label ?? row.srcType})`
      : `${row.srcIp} (${row.srcUsername}) ${row.srcPath}`
  }
  const renamed = row.dstName ? `（已改名：目标名称 ${row.dstName}）` : '（与源同名）'
  return `${row.dstIp} (${row.dstUsername}) 父目录 ${row.dstPath} → 落位 ${landingPath(row)}${renamed}`
}

// ============== 动作 ==============

async function onPreflight() {
  preflighting.value = true
  try {
    const result = await preflightFileDist(props.taskId)
    await refetch()
    if (result.failCount === 0) {
      ElMessage.success(
        `预检通过: ${result.passCount} 行可执行${result.noteCount > 0 ? `, ${result.noteCount} 行目标同名文件已标注` : ''}`
      )
    } else {
      ElMessage.warning(
        `预检完成: 通过 ${result.passCount} 行, 失败 ${result.failCount} 行 (已标注, 可用状态筛选查看)${result.noteCount > 0 ? `, ${result.noteCount} 行同名提示` : ''}`
      )
    }
  } finally {
    preflighting.value = false
  }
}

function onSubmitClick() {
  if (executableRowCount.value === 0) {
    ElMessage.warning('没有可执行的行, 请修正后重新上传 Excel')
    return
  }
  submitVisible.value = true
}

async function onSubmit() {
  submitting.value = true
  try {
    await submitFileDist(props.taskId, invalidRowCount.value > 0)
    submitVisible.value = false
    ElMessage.success('已提交, 任务开始执行')
    start()
  } finally {
    submitting.value = false
  }
}

function onReuploadPicked(file: { raw?: File }) {
  if (!file.raw) return
  reuploadFile.value = file.raw
  reuploadFileList.value = [{ name: file.raw.name }]
}

function onReuploadClosed() {
  reuploadFile.value = null
  reuploadFileList.value = []
  reuploadName.value = ''
}

async function onReupload() {
  if (!reuploadFile.value) return
  reuploading.value = true
  try {
    const result = await importFileDistExcel(reuploadFile.value, {
      draftId: props.taskId,
      taskName: reuploadName.value.trim() || undefined
    })
    ElMessage.success(
      `已覆盖草稿: 共 ${result.rowCount} 行, 有效 ${result.validCount}, 无效 ${result.invalidCount}; 预检结果已清空, 请重新预检`
    )
    reuploadVisible.value = false
    // 行集整体替换 → 筛选状态重置回全部, 避免旧筛选口径掩盖新行
    statusFilterValues.value = []
    conflictOnly.value = false
    modeFilterValues.value = []
    policySelectValues.value = []
    srcFilter.value = ''
    dstFilter.value = ''
    rowPage.value.current = 1
    await refetch()
  } finally {
    reuploading.value = false
  }
}

async function onDelete() {
  await ElMessageBox.confirm(
    '删除后任务与全部行结果 (含命令日志) 一并清除, 不可恢复。确定删除?',
    '删除任务',
    { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
  )
  await deleteFileDistTask(props.taskId)
  ElMessage.success('已删除')
  router.push('/file-dist')
}

async function openCommandLog(row: FileDistRowVO) {
  logRow.value = row
  logEntries.value = []
  logVisible.value = true
  logLoading.value = true
  try {
    const detail = await getFileDistRow(props.taskId, row.id)
    if (detail.commandLog) {
      try {
        logEntries.value = JSON.parse(detail.commandLog) as CommandLogEntry[]
      } catch {
        ElMessage.error('命令日志解析失败')
      }
    }
  } finally {
    logLoading.value = false
  }
}

function refresh() {
  refetch()
}

// DRAFT / 终态不需要持续轮询; 提交后 start() 已在跑, 这里兜底一次性加载
onMounted(() => {
  if (task.value == null) refetch()
})

// 任务从 DRAFT 被提交 (其他入口) 等状态变化的兜底: 非终态且无定时器时补启轮询
watch(
  () => task.value?.status,
  (status) => {
    if (status && !FILE_DIST_TASK_TERMINAL_STATUSES.has(status)) start()
  }
)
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

.upload-form {
  margin-bottom: 8px;
}

.draft-hint {
  margin-bottom: 12px;
}

.row-search {
  width: 320px;
  margin-bottom: 12px;
}

.col-filter {
  display: flex;
  flex-direction: column;
  gap: 4px;
  align-items: flex-start;
}

.col-filter .el-input {
  width: 100%;
}

/* 预检维度单 chip (同名已存在) + 常显筛选下拉 (模式 / 目标已存在时) 的水平带 */
.preflight-filter-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}

.filter-spacer {
  flex: 1;
}

.conflict-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 12px;
  border: 1px solid var(--el-border-color);
  border-radius: 999px;
  background: var(--el-bg-color);
  cursor: pointer;
  font-size: 13px;
  line-height: 20px;
  color: var(--el-text-color-primary);
  transition: border-color 0.15s, background-color 0.15s;
}

.conflict-chip:hover {
  border-color: var(--el-border-color-darker);
}

.conflict-chip.is-active {
  border-color: var(--el-color-warning);
  background: var(--el-color-warning-light-9);
}

.conflict-chip.is-zero {
  color: var(--el-text-color-secondary);
}

.conflict-chip__count {
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.conflict-chip.is-zero .conflict-chip__count {
  font-weight: 400;
  color: var(--el-text-color-secondary);
}

.filter-selects {
  display: flex;
  gap: 8px;
  align-items: center;
}

.filter-select {
  width: 140px;
}

.expect-conflict {
  color: var(--el-color-warning-dark-2);
  font-weight: 600;
  font-size: 12px;
}

.row-pagination {
  margin-top: 12px;
  justify-content: flex-end;
}

.muted {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.result-success {
  color: var(--el-color-success);
}

.result-failed {
  color: var(--el-color-danger);
}

.stage-text {
  margin-top: 2px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.4;
}

.transfer-done {
  color: var(--el-text-color-regular);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  line-height: 1.4;
  word-break: break-all;
}

.cell-endpoint {
  display: flex;
  flex-direction: column;
  gap: 2px;
  align-items: flex-start;
}

.cell-path {
  word-break: break-all;
  line-height: 1.4;
}

.row-expand {
  padding: 4px 16px;
}

.row-expand p {
  margin: 4px 0;
  line-height: 1.6;
}

.expand-label {
  display: inline-block;
  min-width: 84px;
  color: var(--el-text-color-secondary);
}

.row-error {
  color: var(--el-color-danger);
}

.row-expand code {
  padding: 1px 6px;
  background: var(--el-fill-color-light);
  border-radius: 4px;
  font-size: 12px;
  word-break: break-all;
}

.log-loading {
  min-height: 200px;
}

.log-entry {
  margin-bottom: 16px;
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

.upload-tip p {
  margin: 2px 0;
}
</style>

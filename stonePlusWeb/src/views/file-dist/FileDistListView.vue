<template>
  <PageHeader
    title="文件分发"
    subtitle="Excel 编排的批量文件传输: 上传任务模板 → 预检 → 执行 → 行级结果"
  >
    <template #actions>
      <el-button
        :icon="QuestionFilled"
        @click="router.push('/file-dist/help')"
      >
        帮助
      </el-button>
      <el-button
        :icon="Download"
        :loading="templateLoading"
        @click="onDownloadTemplate"
      >
        下载模板
      </el-button>
      <el-button
        type="primary"
        :icon="Upload"
        @click="uploadVisible = true"
      >
        上传 Excel
      </el-button>
      <el-button
        :icon="Refresh"
        @click="reload"
      >
        刷新
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <el-form
      :inline="true"
      class="filter-bar"
    >
      <el-form-item label="状态">
        <el-select
          v-model="filter.status"
          clearable
          placeholder="全部"
          style="width: 140px"
          @change="reload"
        >
          <el-option
            v-for="(meta, key) in FILE_DIST_TASK_STATUS_META"
            :key="key"
            :label="meta.label"
            :value="key"
          />
        </el-select>
      </el-form-item>
    </el-form>

    <el-table
      v-loading="loading"
      :data="records"
    >
      <el-table-column
        label="任务名称"
        min-width="220"
      >
        <template #default="{ row }">
          <el-link
            type="primary"
            @click="goDetail(row.id)"
          >
            {{ row.taskName || row.uploadFileName || '(未命名)' }}
          </el-link>
          <div
            v-if="row.taskName"
            class="muted"
          >
            {{ row.uploadFileName }}
          </div>
        </template>
      </el-table-column>
      <el-table-column
        label="状态"
        width="100"
      >
        <template #default="{ row }">
          <StatusTag
            :value="row.status"
            :meta-map="FILE_DIST_TASK_STATUS_META"
          />
        </template>
      </el-table-column>
      <el-table-column
        label="行数 (有效/无效)"
        width="140"
      >
        <template #default="{ row }">
          {{ row.validCount }} / {{ row.invalidCount }}
          <span class="muted">共 {{ row.rowCount }}</span>
        </template>
      </el-table-column>
      <el-table-column
        label="预检"
        width="110"
      >
        <template #default="{ row }">
          <StatusTag
            :value="row.preflightStatus"
            :meta-map="FILE_DIST_PREFLIGHT_STATUS_META"
          />
        </template>
      </el-table-column>
      <el-table-column
        label="执行结果"
        width="200"
      >
        <template #default="{ row }">
          <template v-if="isTerminal(row.status)">
            <span class="result-success">成功 {{ row.successCount }}</span>
            <span
              v-if="row.failedCount > 0"
              class="result-failed"
            >· 失败 {{ row.failedCount }}</span>
            <span
              v-if="row.skippedCount > 0"
              class="muted"
            >· 跳过 {{ row.skippedCount }}</span>
            <span
              v-if="row.cancelledCount > 0"
              class="muted"
            >· 取消 {{ row.cancelledCount }}</span>
          </template>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="操作人"
        prop="operator"
        width="120"
        show-overflow-tooltip
      />
      <el-table-column
        label="创建时间"
        width="170"
      >
        <template #default="{ row }">
          <TimeDisplay
            :iso="row.createTime"
            format="YYYY-MM-DD HH:mm"
          />
        </template>
      </el-table-column>
      <el-table-column
        label="操作"
        width="120"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            link
            type="primary"
            @click="goDetail(row.id)"
          >
            查看
          </el-button>
          <el-button
            v-if="row.status === 'DRAFT' || isTerminal(row.status)"
            link
            type="danger"
            @click="onDelete(row as FileDistTaskVO)"
          >
            删除
          </el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination
      v-model:current-page="page.current"
      v-model:page-size="page.size"
      class="pagination"
      layout="total, prev, pager, next, sizes"
      :total="total"
      @change="load"
    />
  </div>

  <!-- 上传 Excel: 新建草稿 -->
  <el-dialog
    v-model="uploadVisible"
    title="上传分发任务 Excel"
    width="480px"
    @closed="onUploadClosed"
  >
    <el-alert
      class="upload-tip"
      type="info"
      :closable="false"
      show-icon
    >
      <p>填写 Excel 模板并上传，系统解析校验后生成草稿；预检通过后即可执行，将各行的文件或目录从源机器传输至目标机器。</p>
      <p>
        第一次使用请先
        <el-link
          type="primary"
          @click="onDownloadTemplate"
        >
          下载模板
        </el-link>
        参照示例行填写；详细说明见
        <el-link
          type="primary"
          @click="router.push('/file-dist/help')"
        >
          使用帮助
        </el-link>
        。
      </p>
    </el-alert>
    <el-form
      label-width="80px"
      class="upload-form"
    >
      <el-form-item label="任务名称">
        <el-input
          v-model="taskName"
          maxlength="128"
          placeholder="选填, 便于区分同一文件的多个任务; 不填则展示 Excel 文件名"
        />
      </el-form-item>
    </el-form>
    <el-upload
      drag
      accept=".xlsx"
      :auto-upload="false"
      :limit="1"
      :on-change="onFilePicked"
      :file-list="fileList"
    >
      <el-icon class="el-icon--upload">
        <UploadFilled />
      </el-icon>
      <div class="el-upload__text">
        拖拽 .xlsx 到此处, 或点击选择
      </div>
    </el-upload>
    <template #footer>
      <el-button @click="uploadVisible = false">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="uploading"
        :disabled="!pickedFile"
        @click="onUpload"
      >
        上传并解析
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Download, QuestionFilled, Refresh, Upload, UploadFilled } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import {
  deleteFileDistTask,
  downloadFileDistTemplate,
  importFileDistExcel,
  pageFileDistTasks
} from '@/api/fileDist'
import type { FileDistTaskVO } from '@/api/fileDist'
import {
  FILE_DIST_PREFLIGHT_STATUS_META,
  FILE_DIST_TASK_STATUS_META,
  FILE_DIST_TASK_TERMINAL_STATUSES
} from '@/constants/enums'

const router = useRouter()

const records = ref<FileDistTaskVO[]>([])
const total = ref(0)
const loading = ref(false)
const filter = reactive({ status: '' })
const page = reactive({ current: 1, size: 20 })

const uploadVisible = ref(false)
const uploading = ref(false)
const templateLoading = ref(false)
const pickedFile = ref<File | null>(null)
const fileList = ref<{ name: string }[]>([])
const taskName = ref('')

function isTerminal(status: string): boolean {
  return FILE_DIST_TASK_TERMINAL_STATUSES.has(status as never)
}

async function load() {
  loading.value = true
  try {
    const result = await pageFileDistTasks(
      { current: page.current, size: page.size },
      filter.status || undefined
    )
    records.value = result.records
    total.value = result.total
  } finally {
    loading.value = false
  }
}

function reload() {
  page.current = 1
  load()
}

function goDetail(taskId: string) {
  router.push(`/file-dist/${taskId}`)
}

async function onDownloadTemplate() {
  templateLoading.value = true
  try {
    const blob = await downloadFileDistTemplate()
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = 'stone-plus-file-dist-template.xlsx'
    link.click()
    URL.revokeObjectURL(url)
  } finally {
    templateLoading.value = false
  }
}

function onFilePicked(file: { raw?: File }) {
  if (!file.raw) return
  pickedFile.value = file.raw
  fileList.value = [{ name: file.raw.name }]
}

function onUploadClosed() {
  pickedFile.value = null
  fileList.value = []
  taskName.value = ''
}

async function onUpload() {
  if (!pickedFile.value) return
  uploading.value = true
  try {
    const result = await importFileDistExcel(pickedFile.value, { taskName: taskName.value.trim() || undefined })
    ElMessage.success(`解析完成: 共 ${result.rowCount} 行, 有效 ${result.validCount}, 无效 ${result.invalidCount}`)
    uploadVisible.value = false
    router.push(`/file-dist/${result.taskId}`)
  } finally {
    uploading.value = false
  }
}

async function onDelete(row: FileDistTaskVO) {
  await ElMessageBox.confirm(
    '删除后任务与全部行结果 (含命令日志) 一并清除, 不可恢复。确定删除?',
    '删除任务',
    { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
  )
  await deleteFileDistTask(row.id)
  ElMessage.success('已删除')
  load()
}

onMounted(load)
</script>

<style scoped>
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

.pagination {
  margin-top: 12px;
  justify-content: flex-end;
}

.upload-tip p {
  margin: 2px 0;
}

.upload-form {
  margin-bottom: 8px;
}

</style>

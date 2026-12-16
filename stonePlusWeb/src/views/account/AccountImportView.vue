<template>
  <PageHeader
    title="SSH账号导入"
    subtitle="使用 Excel 模板批量录入 SSH 账号并跟踪处理结果"
  >
    <template #actions>
      <el-button
        :icon="Download"
        @click="onDownloadTemplate"
      >
        下载模板
      </el-button>
      <el-upload
        :show-file-list="false"
        :before-upload="onUpload"
        :auto-upload="true"
        accept=".xlsx,.xls"
      >
        <el-button
          type="primary"
          :icon="Upload"
          :loading="uploading"
        >
          上传 Excel
        </el-button>
      </el-upload>
      <el-button
        :icon="Refresh"
        @click="reload"
      >
        刷新
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <el-alert
      type="info"
      :closable="false"
      show-icon
      title="导入流程说明"
      style="margin-bottom: 16px"
    >
      <ol style="margin: 8px 0 0 16px; padding: 0">
        <li>下载带有字段校验的 Excel 模板</li>
        <li>填写主机 IP、用户名、密码、账号权限和覆盖策略</li>
        <li>上传文件后，系统将在后台解析并保存数据</li>
        <li>导入完成后，系统会自动执行 SSH账号登录校验、SSH账号过期时间查询和新增主机信息采集</li>
      </ol>
    </el-alert>

    <el-table
      v-loading="loading"
      :data="rows"
    >
      <el-table-column type="expand">
        <template #default="{ row }">
          <ImportTaskRows :task-id="row.id" />
        </template>
      </el-table-column>
      <el-table-column
        prop="fileName"
        label="文件名"
        min-width="200"
        show-overflow-tooltip
      />
      <el-table-column
        label="状态"
        width="120"
      >
        <template #default="{ row }">
          <StatusTag
            :value="row.status"
            :meta-map="IMPORT_TASK_STATUS_META"
          />
        </template>
      </el-table-column>
      <el-table-column
        label="行统计"
        width="280"
      >
        <template #default="{ row }">
          <span>总数 {{ row.totalRows }}</span>
          <el-tag
            type="success"
            size="small"
            style="margin-left: 8px"
          >
            成功 {{ row.successCount }}
          </el-tag>
          <el-tag
            v-if="row.overwriteCount > 0"
            type="primary"
            size="small"
            style="margin-left: 4px"
          >
            覆盖 {{ row.overwriteCount }}
          </el-tag>
          <el-tag
            v-if="row.failCount > 0"
            type="danger"
            size="small"
            style="margin-left: 4px"
          >
            失败 {{ row.failCount }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        label="操作员"
        prop="operator"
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
        label="创建时间"
        width="180"
      >
        <template #default="{ row }">
          {{ formatUtc(row.createTime, settings.timezone) }}
        </template>
      </el-table-column>
      <el-table-column
        label="完成时间"
        width="180"
      >
        <template #default="{ row }">
          <span v-if="row.finishedAt">{{ formatUtc(row.finishedAt, settings.timezone) }}</span>
          <span
            v-else
            class="muted"
          >-</span>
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
        :page-sizes="[10, 20, 50]"
        layout="total, sizes, prev, pager, next"
        @size-change="reload"
        @current-change="reload"
      />
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { Download, Upload, Refresh } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import ImportTaskRows from '@/components/business/ImportTaskRows.vue'
import { useErrorHandler } from '@/composables/useErrorHandler'
import {
  pageImportTasks,
  uploadImportFile,
  downloadImportTemplate,
  type AccountImportTaskVO
} from '@/api/import'
import { IMPORT_TASK_STATUS_META } from '@/constants/enums'
import { formatUtc } from '@/utils/datetime'
import { useSettingsStore } from '@/stores/settings'

const settings = useSettingsStore()
const { handle } = useErrorHandler()
const loading = ref(false)
const uploading = ref(false)
const rows = ref<AccountImportTaskVO[]>([])
const total = ref(0)
const page = reactive({ current: 1, size: 10 })

async function reload() {
  loading.value = true
  try {
    const r = await pageImportTasks({ current: page.current, size: page.size })
    rows.value = r.records
    total.value = r.total
  } finally {
    loading.value = false
  }
}

async function onDownloadTemplate() {
  try {
    // blob 下载带 Authorization header — a 标签直链不带 token 会被后端 401 拒绝
    const blob = await downloadImportTemplate()
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = 'stone-plus-account-template.xlsx'
    document.body.appendChild(a)
    a.click()
    document.body.removeChild(a)
    URL.revokeObjectURL(url)
    ElMessage.success('模板下载已开始')
  } catch (e) {
    handle(e)
  }
}

async function onUpload(file: File): Promise<boolean> {
  uploading.value = true
  try {
    const r = await uploadImportFile(file)
    ElMessage.success(`文件已上传，导入任务 ${r.id} 正在处理中`)
    reload()
  } catch (e) {
    handle(e)
  } finally {
    uploading.value = false
  }
  return false // 阻止 el-upload 默认请求，统一复用项目 axios 封装。
}

onMounted(reload)
</script>

<style scoped>
ol li {
  line-height: 1.8;
}
</style>

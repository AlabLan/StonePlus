<template>
  <PageHeader
    title="服务导入"
    subtitle="使用 Excel 模板批量创建服务草稿并跟踪处理结果"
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
        <li>下载带有填写说明的 Excel 模板，按说明填写服务信息（IP、账号、服务名、部署路径、特征等）</li>
        <li>上传后系统会批量创建<b>草稿状态</b>的服务：主机或 SSH 账号不存在的行会失败并说明原因，不会自动创建</li>
        <li>同主机同 SSH 账号下已有同名服务时跳过，不覆盖已有配置（不同账号可在同一台机器运行同名实例）</li>
        <li>导入完成后请到服务详情页完成「特征匹配」，确认要管理的进程后即可启停</li>
      </ol>
    </el-alert>

    <el-table
      v-loading="loading"
      :data="rows"
    >
      <el-table-column type="expand">
        <template #default="{ row }">
          <ProcessImportRows :task-id="row.id" />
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
        width="260"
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
            v-if="row.skipCount > 0"
            type="info"
            size="small"
            style="margin-left: 4px"
          >
            跳过 {{ row.skipCount }}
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
import ProcessImportRows from '@/components/business/ProcessImportRows.vue'
import { useErrorHandler } from '@/composables/useErrorHandler'
import {
  pageProcessImportTasks,
  uploadProcessImportFile,
  downloadProcessImportTemplate,
  type ProcessImportTaskVO
} from '@/api/processImport'
import { IMPORT_TASK_STATUS_META } from '@/constants/enums'
import { formatUtc } from '@/utils/datetime'
import { useSettingsStore } from '@/stores/settings'

const settings = useSettingsStore()
const { handle } = useErrorHandler()
const loading = ref(false)
const uploading = ref(false)
const rows = ref<ProcessImportTaskVO[]>([])
const total = ref(0)
const page = reactive({ current: 1, size: 10 })

async function reload() {
  loading.value = true
  try {
    const r = await pageProcessImportTasks({ current: page.current, size: page.size })
    rows.value = r.records
    total.value = r.total
  } finally {
    loading.value = false
  }
}

async function onDownloadTemplate() {
  try {
    // blob 下载带 Authorization header — a 标签直链不带 token 会被后端 401 拒绝
    const blob = await downloadProcessImportTemplate()
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = 'stone-plus-process-import-template.xlsx'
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
    const r = await uploadProcessImportFile(file)
    // 一期同步导入: 返回时已是终态, 文案与账号导入的"正在处理中"区分
    if (r.failCount > 0 || r.skipCount > 0) {
      ElMessage.warning(
        `导入完成: 成功 ${r.successCount} 行, 跳过 ${r.skipCount} 行, 失败 ${r.failCount} 行 — 展开查看各行说明`
      )
    } else {
      ElMessage.success(`导入完成: 成功 ${r.successCount} 行`)
    }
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

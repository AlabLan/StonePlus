<template>
  <div class="rows-panel">
    <el-table
      v-loading="loading"
      :data="rows"
      size="small"
      max-height="400"
    >
      <el-table-column
        prop="rowNum"
        label="行号"
        width="80"
      />
      <el-table-column
        prop="ip"
        label="IP"
        width="140"
      >
        <template #default="{ row }">
          <span v-if="row.ip">{{ row.ip }}</span>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        prop="username"
        label="SSH用户名"
        width="120"
      >
        <template #default="{ row }">
          <span v-if="row.username">{{ row.username }}</span>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        prop="serviceName"
        label="服务名"
        min-width="140"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          <span v-if="row.serviceName">{{ row.serviceName }}</span>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="入口模式"
        width="110"
      >
        <template #default="{ row }">
          <!-- 文案/颜色复用 PROCESS_ENTRY_MODE_META 单一真相源, 不内联「已运行/待启动」 -->
          <el-tag
            v-if="row.entryMode"
            :type="entryMeta(row.entryMode).tagType"
            size="small"
            effect="plain"
          >
            {{ entryMeta(row.entryMode).label }}
          </el-tag>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="状态"
        width="100"
      >
        <template #default="{ row }">
          <StatusTag
            :value="row.status"
            :meta-map="IMPORT_ROW_STATUS_META"
          />
        </template>
      </el-table-column>
      <el-table-column
        label="服务"
        width="120"
      >
        <template #default="{ row }">
          <el-link
            v-if="row.processId"
            type="primary"
            @click="$router.push(`/process/detail/${row.processId}`)"
          >
            查看服务
          </el-link>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="说明"
        min-width="260"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          <el-text
            v-if="row.errorMessage"
            type="danger"
          >
            {{ row.errorMessage }}
          </el-text>
          <el-text
            v-else-if="row.warningMessage"
            type="warning"
          >
            {{ row.warningMessage }}
          </el-text>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <template #empty>
        <span class="muted">该任务没有行级结果，文件可能为空或解析失败</span>
      </template>
    </el-table>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { listProcessImportRows, type ProcessImportRowVO } from '@/api/processImport'
import { IMPORT_ROW_STATUS_META, PROCESS_ENTRY_MODE_META, type ProcessEntryMode } from '@/constants/enums'

const props = defineProps<{ taskId: string }>()

const loading = ref(false)
const rows = ref<ProcessImportRowVO[]>([])

/** el-table slot 的 row 是 any, 经此收窄再索引 meta (避免 TS7053) */
const entryMeta = (mode: string) => PROCESS_ENTRY_MODE_META[mode as ProcessEntryMode]

async function load() {
  loading.value = true
  try {
    rows.value = await listProcessImportRows(props.taskId)
  } finally {
    loading.value = false
  }
}

onMounted(load)
watch(() => props.taskId, load)
</script>

<style scoped>
.rows-panel {
  padding: 8px 24px;
  background: var(--sp-surface-subtle);
}
.muted {
  color: var(--sp-text-muted);
  font-size: 12px;
}
</style>

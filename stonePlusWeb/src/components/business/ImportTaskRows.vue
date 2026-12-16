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
        label="用户名"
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
        prop="accountType"
        label="类型"
        width="100"
      >
        <template #default="{ row }">
          <StatusTag
            v-if="row.accountType"
            :value="row.accountType"
            :meta-map="ACCOUNT_TYPE_META"
          />
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="覆盖"
        width="70"
      >
        <template #default="{ row }">
          <el-tag
            v-if="row.overwrite === true"
            type="warning"
            size="small"
            effect="plain"
          >
            是
          </el-tag>
          <el-tag
            v-else-if="row.overwrite === false"
            type="info"
            size="small"
            effect="plain"
          >
            否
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
        label="主机新建"
        width="90"
      >
        <template #default="{ row }">
          <el-tag
            v-if="row.hostCreated"
            type="success"
            size="small"
            effect="plain"
          >
            是
          </el-tag>
          <el-tag
            v-else
            type="info"
            size="small"
            effect="plain"
          >
            否
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        label="账号 ID"
        width="180"
      >
        <template #default="{ row }">
          <el-link
            v-if="row.accountId"
            type="primary"
            @click="$router.push(`/account/detail/${row.accountId}`)"
          >
            {{ row.accountId }}
          </el-link>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="错误信息"
        min-width="240"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          <el-text
            v-if="row.errorMessage"
            type="danger"
          >
            {{ row.errorMessage }}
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
import { listImportRows, type AccountImportRowVO } from '@/api/import'
import { ACCOUNT_TYPE_META, IMPORT_ROW_STATUS_META } from '@/constants/enums'

const props = defineProps<{ taskId: string }>()

const loading = ref(false)
const rows = ref<AccountImportRowVO[]>([])

async function load() {
  loading.value = true
  try {
    rows.value = await listImportRows(props.taskId)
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

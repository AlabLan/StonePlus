<template>
  <PageHeader
    title="执行记录"
    subtitle="查看主机信息采集、SSH账号登录校验和 SSH账号过期时间查询的执行情况"
  >
    <template #actions>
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
      :model="filter"
      class="filter-bar"
    >
      <el-form-item label="作业类型">
        <el-select
          v-model="filter.opName"
          clearable
          placeholder="全部"
          style="width: 180px"
        >
          <el-option
            v-for="option in OPERATION_OPTIONS"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="状态">
        <el-select
          v-model="filter.status"
          clearable
          placeholder="全部"
          style="width: 140px"
        >
          <el-option
            v-for="(meta, key) in TASK_STATUS_META"
            :key="key"
            :label="meta.label"
            :value="key"
          />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button
          type="primary"
          :icon="Search"
          @click="reload"
        >
          查询
        </el-button>
        <el-button
          :icon="Refresh"
          @click="reset"
        >
          重置
        </el-button>
      </el-form-item>
    </el-form>

    <el-table
      v-loading="loading"
      :data="rows"
    >
      <el-table-column
        label="作业类型"
        width="170"
      >
        <template #default="{ row }">
          {{ formatOperationName(row.opName) }}
        </template>
      </el-table-column>
      <el-table-column
        label="触发方式"
        width="100"
      >
        <template #default="{ row }">
          <StatusTag
            :value="row.triggerType"
            :meta-map="TASK_TRIGGER_TYPE_META"
          />
        </template>
      </el-table-column>
      <el-table-column
        label="状态"
        width="100"
      >
        <template #default="{ row }">
          <TaskStatusBadge :status="row.status" />
        </template>
      </el-table-column>
      <el-table-column
        label="进度"
        width="200"
      >
        <template #default="{ row }">
          <el-progress
            :percentage="row.totalCount ? Math.floor((row.successCount / row.totalCount) * 100) : 0"
            :status="progressStatus(row.status)"
            :stroke-width="14"
          />
          <span
            class="muted"
            style="margin-left: 6px"
          >
            {{ row.successCount }}/{{ row.totalCount }}
            <span
              v-if="row.failedCount > 0"
              class="progress-failed"
            > · 失败 {{ row.failedCount }} </span>
            <span
              v-if="row.skippedCount > 0"
              class="progress-skipped"
            > · 跳过 {{ row.skippedCount }} </span>
          </span>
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
            @click="$router.push(`/task/${row.id as string}`)"
          >
            详情
          </el-button>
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
import { onMounted, reactive, ref } from 'vue'
import { Search, Refresh } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import TaskStatusBadge from '@/components/common/TaskStatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import { pageTasks, type TaskVO } from '@/api/task'
import { TASK_STATUS_META, TASK_TRIGGER_TYPE_META, type TaskStatus } from '@/constants/enums'
import { OPERATION_OPTIONS, formatOperationName } from '@/utils/operationLabel'
const loading = ref(false)
const rows = ref<TaskVO[]>([])
const total = ref(0)
const page = reactive({ current: 1, size: 10 })
const filter = reactive<{ opName: string; status: string }>({
  opName: '',
  status: ''
})

async function reload() {
  loading.value = true
  try {
    const r = await pageTasks(
      { current: page.current, size: page.size },
      {
        opName: filter.opName || undefined,
        status: filter.status ? (filter.status as TaskStatus) : undefined
      }
    )
    rows.value = r.records
    total.value = r.total
  } finally {
    loading.value = false
  }
}

function reset() {
  filter.opName = ''
  filter.status = ''
  page.current = 1
  reload()
}

function progressStatus(s: string): 'success' | 'exception' | 'warning' {
  if (s === 'SUCCESS') return 'success'
  if (s === 'FAILED') return 'exception'
  if (s === 'PARTIAL') return 'warning'
  return 'success' // running 用 default
}

onMounted(reload)
</script>

<style scoped>
.progress-failed {
  color: var(--sp-danger);
}

.progress-skipped {
  color: var(--sp-text-muted);
}
</style>

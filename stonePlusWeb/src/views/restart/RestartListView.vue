<template>
  <PageHeader
    title="服务集重启"
    subtitle="按服务集与范围批量重启服务实例 (停止 → 启动 → 验证), 不涉及版本包与文件分发"
  >
    <template #actions>
      <el-button
        v-permission="'restart:operate'"
        type="primary"
        :icon="Plus"
        @click="router.push('/restart/wizard')"
      >
        新建重启
      </el-button>
      <el-button
        :icon="Refresh"
        @click="loadTasks()"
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
      <el-form-item label="服务集">
        <el-select
          v-model="filter.serviceId"
          clearable
          filterable
          placeholder="全部"
          style="width: 200px"
          @change="reloadTasks"
        >
          <el-option
            v-for="item in serviceItems"
            :key="item.id"
            :label="item.label"
            :value="item.id"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="状态">
        <el-select
          v-model="filter.status"
          clearable
          placeholder="全部"
          style="width: 140px"
          @change="reloadTasks"
        >
          <el-option
            v-for="(meta, key) in RESTART_TASK_STATUS_META"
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
        label="名称"
        min-width="220"
      >
        <template #default="{ row }">
          <el-link
            type="primary"
            @click="goDetail(row.id)"
          >
            {{ row.name || '(未命名)' }}
          </el-link>
        </template>
      </el-table-column>
      <el-table-column
        label="服务集"
        min-width="150"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          {{ row.serviceName || '-' }}
        </template>
      </el-table-column>
      <el-table-column
        label="状态"
        width="110"
      >
        <template #default="{ row }">
          <StatusTag
            :value="row.status"
            :meta-map="RESTART_TASK_STATUS_META"
          />
        </template>
      </el-table-column>
      <el-table-column
        label="批次"
        width="80"
      >
        <template #default="{ row }">
          {{ row.batchCount }} 批
        </template>
      </el-table-column>
      <el-table-column
        label="结果分布"
        min-width="180"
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
        width="110"
        show-overflow-tooltip
      />
      <el-table-column
        label="创建时间"
        width="160"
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
        width="110"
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
            @click="onDeleteTask(row as RestartTaskVO)"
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
      @change="() => loadTasks()"
    />
  </div>
</template>

<script setup lang="ts">
/**
 * 服务重启列表 (SPEC_RESTART §6.1) — 发版列表的裁剪复刻: 无制品库 Tab、
 * 无种类/关联列 (重启单无 kind 与回滚链)。在途单 10s 低频自刷, 全终态自停。
 */
import { onUnmounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Plus, Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import { useOptions } from '@/composables/useOptions'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { deleteRestartTask, pageRestartTasks, type RestartTaskVO } from '@/api/restart'
import { isCancelError } from '@/utils/errors'
import {
  RESTART_TASK_IN_FLIGHT_STATUSES,
  RESTART_TASK_STATUS_META,
  RESTART_TASK_TERMINAL_STATUSES,
  type RestartTaskStatus
} from '@/constants/enums'

const router = useRouter()
const { handle } = useErrorHandler()

// ============ 服务集下拉 (options 通道) ============
const { items: serviceItems } = useOptions('topo-service')

const records = ref<RestartTaskVO[]>([])
const total = ref(0)
const loading = ref(false)
const filter = reactive({ serviceId: '', status: '' })
const page = reactive({ current: 1, size: 20 })

function isTerminal(status: string): boolean {
  return RESTART_TASK_TERMINAL_STATUSES.has(status as RestartTaskStatus)
}

async function loadTasks(silent = false) {
  if (!silent) loading.value = true
  try {
    const result = await pageRestartTasks(
      { current: page.current, size: page.size },
      {
        serviceId: filter.serviceId || undefined,
        status: filter.status || undefined
      }
    )
    records.value = result.records
    total.value = result.total
    syncPolling()
  } catch (e) {
    if (!silent) handle(e)
  } finally {
    if (!silent) loading.value = false
  }
}

function reloadTasks() {
  page.current = 1
  loadTasks()
}

// ============ 列表低频自刷 (在途单存在时 10s 一刷, 全终态自停) ============
const POLL_INTERVAL_MS = 10_000
let pollTimer: ReturnType<typeof setInterval> | null = null

function syncPolling() {
  const hasInFlight = records.value.some((row) =>
    RESTART_TASK_IN_FLIGHT_STATUSES.has(row.status as RestartTaskStatus)
  )
  if (hasInFlight && pollTimer === null) {
    pollTimer = setInterval(() => void loadTasks(true), POLL_INTERVAL_MS)
  } else if (!hasInFlight && pollTimer !== null) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

onUnmounted(() => {
  if (pollTimer) clearInterval(pollTimer)
})

function goDetail(taskId: string) {
  router.push(`/restart/tasks/${taskId}`)
}

async function onDeleteTask(row: RestartTaskVO) {
  try {
    await ElMessageBox.confirm(
      '删除后重启单与全部批次、行结果 (含命令日志) 一并清除, 不可恢复。确定删除?',
      '删除重启单',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch (e) {
    if (!isCancelError(e)) handle(e)
    return
  }
  try {
    await deleteRestartTask(row.id)
    ElMessage.success('已删除')
    loadTasks()
  } catch (e) {
    handle(e)
  }
}

// 首次进入拉取 (refresh 按钮直接走全量)
loadTasks()
</script>

<style scoped>
.filter-bar {
  margin-bottom: 4px;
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

.pagination {
  margin-top: 12px;
  justify-content: flex-end;
}
</style>

<template>
  <PageHeader
    title="定时调度"
    subtitle="按 cron 表达式定时自动执行已有运维作业"
  >
    <template #actions>
      <el-button
        type="primary"
        :icon="Plus"
        @click="$router.push('/scheduled-tasks/create')"
      >
        新建调度
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <el-form
      :inline="true"
      :model="filter"
      class="filter-bar"
    >
      <el-form-item label="名称">
        <el-input
          v-model="filter.name"
          placeholder="调度名称"
          clearable
          style="width: 200px"
          @keyup.enter="reload"
        />
      </el-form-item>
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
          v-model="filter.enabled"
          clearable
          placeholder="全部"
          style="width: 130px"
        >
          <el-option
            label="已启用"
            :value="true"
          />
          <el-option
            label="已停用"
            :value="false"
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
        label="名称"
        min-width="160"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          <span>{{ row.name || '-' }}</span>
        </template>
      </el-table-column>
      <el-table-column
        label="作业类型"
        width="170"
      >
        <template #default="{ row }">
          {{ formatOperationName(row.opName) }}
        </template>
      </el-table-column>
      <el-table-column
        label="cron"
        width="170"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          <code class="cron-cell">{{ row.cronExpression }}</code>
        </template>
      </el-table-column>
      <el-table-column
        label="时区"
        width="150"
      >
        <template #default="{ row }">
          <span>{{ row.timezone }}</span>
        </template>
      </el-table-column>
      <el-table-column
        label="目标"
        width="100"
      >
        <template #default="{ row }">
          <el-tag
            v-if="row.targetFilter?.mode === 'ALL'"
            type="primary"
            size="small"
            effect="plain"
          >
            全量
          </el-tag>
          <el-tag
            v-else-if="row.targetFilter?.mode === 'SPECIFY'"
            type="info"
            size="small"
            effect="plain"
          >
            指定 {{ row.targetFilter.ids?.length || 0 }} 个
          </el-tag>
          <el-tag
            v-else-if="row.targetFilter?.mode === 'EXPIRING_WITHIN'"
            type="warning"
            size="small"
            effect="plain"
          >
            临期 {{ row.targetFilter.expireWithinDays ?? 7 }} 天
          </el-tag>
          <el-tag
            v-else-if="row.targetFilter?.mode === 'SERVICE_REFERENCED'"
            type="danger"
            size="small"
            effect="plain"
          >
            服务引用账号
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
          <el-tag
            v-if="row.enabled"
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
        </template>
      </el-table-column>
      <el-table-column
        label="创建者"
        width="120"
      >
        <template #default="{ row }">
          <span v-if="row.creator">{{ row.creator }}</span>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="下次触发"
        width="170"
      >
        <template #default="{ row }">
          <span v-if="row.nextFireTime">{{ formatUtc(row.nextFireTime, settings.timezone) }}</span>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="操作"
        width="180"
        fixed="right"
      >
        <template #default="{ row }">
          <div class="row-actions">
            <el-button
              type="primary"
              link
              @click="$router.push(`/scheduled-tasks/${row.id as string}`)"
            >
              详情
            </el-button>
            <el-dropdown
              trigger="click"
              @command="(cmd) => onAction(cmd as ScheduleAction, row as unknown as ScheduledTaskVO)"
            >
              <el-button
                text
                aria-label="更多操作"
                class="row-more-btn"
              >
                更多<el-icon class="row-more-btn__icon">
                  <ArrowDown />
                </el-icon>
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item
                    v-if="row.enabled"
                    command="trigger"
                  >
                    立即触发
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-if="row.enabled"
                    command="disable"
                  >
                    停用
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-else
                    command="enable"
                  >
                    启用
                  </el-dropdown-item>
                  <el-dropdown-item
                    command="delete"
                    divided
                  >
                    删除
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
        </template>
      </el-table-column>
      <template #empty>
        <EmptyState description="暂无定时调度" />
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
import { Plus, Search, Refresh, ArrowDown } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import {
  pageSchedules,
  enableSchedule,
  disableSchedule,
  triggerSchedule,
  deleteSchedule,
  type ScheduledTaskVO
} from '@/api/schedule'
import { useSettingsStore } from '@/stores/settings'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { isCancelError } from '@/utils/errors'
import { OPERATION_OPTIONS, formatOperationName } from '@/utils/operationLabel'
import { formatUtc } from '@/utils/datetime'

const settings = useSettingsStore()
const { handle } = useErrorHandler()

const loading = ref(false)
const rows = ref<ScheduledTaskVO[]>([])
const total = ref(0)
const page = reactive({ current: 1, size: 10 })
const filter = reactive<{ name: string; opName: string; enabled: '' | boolean }>({
  name: '',
  opName: '',
  enabled: ''
})

async function reload() {
  loading.value = true
  try {
    const r = await pageSchedules(
      { current: page.current, size: page.size },
      {
        name: filter.name || undefined,
        opName: filter.opName || undefined,
        enabled: filter.enabled === '' ? undefined : filter.enabled
      }
    )
    rows.value = r.records
    total.value = r.total
  } finally {
    loading.value = false
  }
}

function reset() {
  filter.name = ''
  filter.opName = ''
  filter.enabled = ''
  page.current = 1
  reload()
}

type ScheduleAction = 'enable' | 'disable' | 'trigger' | 'delete'

async function onAction(action: ScheduleAction, row: ScheduledTaskVO) {
  const id = row.id as string
  if (action === 'trigger') {
    try {
      await triggerSchedule(id)
      ElMessage.success(`已触发调度 ${row.name}，请稍后查看执行记录`)
    } catch (e) {
      handle(e)
    }
    return
  }
  if (action === 'enable') {
    try {
      await enableSchedule(id)
      ElMessage.success('已启用')
      reload()
    } catch (e) {
      handle(e)
    }
    return
  }
  if (action === 'disable') {
    try {
      await disableSchedule(id)
      ElMessage.success('已停用')
      reload()
    } catch (e) {
      handle(e)
    }
    return
  }
  // delete
  try {
    await ElMessageBox.confirm(
      `删除调度 ${row.name} 后无法恢复，确认继续？历史执行记录保留。`,
      '删除调度',
      {
        type: 'warning',
        confirmButtonText: '确认删除',
        cancelButtonText: '取消'
      }
    )
    await deleteSchedule(id)
    ElMessage.success('已删除')
    reload()
  } catch (e) {
    if (!isCancelError(e)) handle(e)
  }
}

onMounted(reload)
</script>

<style scoped>
.row-actions {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-space-2);
}

.row-more-btn {
  display: inline-flex;
  align-items: center;
  padding: 4px 6px;
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-secondary);
}

.row-more-btn:hover {
  color: var(--sp-brand-primary);
}

.row-more-btn__icon {
  margin-left: 2px;
  font-size: 10px;
}

.cron-cell {
  font-family: var(--sp-font-mono, 'SFMono-Regular', Menlo, monospace);
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-secondary);
}
</style>

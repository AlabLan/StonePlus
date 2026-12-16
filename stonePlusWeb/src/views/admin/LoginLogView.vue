<template>
  <PageHeader
    title="登录审计"
    subtitle="查看登录尝试记录 (含失败)"
  />

  <div class="page-body">
    <el-form
      :inline="true"
      :model="filter"
      class="filter-bar"
    >
      <el-form-item label="用户名">
        <el-input
          v-model="filter.username"
          clearable
          style="width: 160px"
          @keyup.enter="reload"
        />
      </el-form-item>
      <el-form-item label="结果">
        <el-select
          v-model="filter.success"
          clearable
          placeholder="全部"
          style="width: 120px"
        >
          <el-option
            label="成功"
            :value="true"
          />
          <el-option
            label="失败"
            :value="false"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="用户 ID">
        <el-input
          v-model="filter.userId"
          clearable
          style="width: 180px"
          @keyup.enter="reload"
        />
      </el-form-item>
      <el-form-item label="失败原因">
        <el-select
          v-model="filter.failureReason"
          clearable
          placeholder="全部"
          style="width: 140px"
        >
          <el-option
            v-for="(meta, key) in LOGIN_FAILURE_REASON_META"
            :key="key"
            :label="meta.label"
            :value="key"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="时间范围">
        <el-date-picker
          v-model="dateRange"
          type="datetimerange"
          range-separator="→"
          start-placeholder="开始"
          end-placeholder="结束"
          value-format="YYYY-MM-DDTHH:mm:ss[Z]"
          style="width: 360px"
        />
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
          @click="resetFilter"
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
        label="登录时间"
        min-width="170"
      >
        <template #default="{ row }">
          <TimeDisplay :iso="row.loginAt" />
        </template>
      </el-table-column>
      <el-table-column
        prop="username"
        label="用户名"
        min-width="120"
      />
      <el-table-column
        label="结果"
        width="100"
      >
        <template #default="{ row }">
          <el-tag
            v-if="row.success"
            type="success"
            size="small"
          >
            成功
          </el-tag>
          <el-tag
            v-else
            type="danger"
            size="small"
          >
            失败
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        label="失败原因"
        min-width="120"
      >
        <template #default="{ row }">
          <StatusTag
            v-if="!row.success && row.failureReason"
            :value="row.failureReason"
            :meta-map="LOGIN_FAILURE_REASON_META"
          />
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="IP"
        min-width="130"
      >
        <template #default="{ row }">
          <span>{{ row.ip || '-' }}</span>
        </template>
      </el-table-column>
      <el-table-column
        prop="device"
        label="设备"
        width="100"
      />
      <el-table-column
        prop="browser"
        label="浏览器"
        min-width="120"
        show-overflow-tooltip
      />
      <el-table-column
        prop="os"
        label="操作系统"
        min-width="120"
        show-overflow-tooltip
      />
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
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import * as adminApi from '@/api/admin'
import type { LoginLogVO, PageQueryOfUser } from '@/api/admin'
import { LOGIN_FAILURE_REASON_META } from '@/constants/enums'
import { toUtcIsoFromDate } from '@/utils/datetime'
import { useSettingsStore } from '@/stores/settings'
import { useErrorHandler } from '@/composables/useErrorHandler'

const settings = useSettingsStore()
const { handle } = useErrorHandler()

const loading = ref(false)
const rows = ref<LoginLogVO[]>([])
const total = ref(0)
const page = reactive({ current: 1, size: 10 })

const filter = reactive<{
  username: string
  success: boolean | ''
  userId: string
  failureReason: string
}>({
  username: '',
  success: '',
  userId: '',
  failureReason: ''
})

const dateRange = ref<[Date, Date] | null>(null)

async function reload() {
  loading.value = true
  try {
    const query: PageQueryOfUser = {
      current: page.current,
      size: page.size
    }
    let dateFrom: string | undefined
    let dateTo: string | undefined
    if (dateRange.value) {
      dateFrom = toUtcIsoFromDate(dateRange.value[0], settings.timezone)
      dateTo = toUtcIsoFromDate(dateRange.value[1], settings.timezone)
    }
    const r = await adminApi.pageLoginLogs(query, {
      username: filter.username || undefined,
      success: filter.success === '' ? undefined : (filter.success as boolean),
      userId: filter.userId || undefined,
      failureReason: (filter.failureReason || undefined) as 'USER_NOT_FOUND' | 'PASSWORD_INCORRECT' | 'USER_LOCKED' | undefined,
      dateFrom,
      dateTo
    })
    rows.value = r.records
    total.value = r.total
  } catch (e) {
    handle(e)
  } finally {
    loading.value = false
  }
}

function resetFilter() {
  filter.username = ''
  filter.success = ''
  filter.userId = ''
  filter.failureReason = ''
  dateRange.value = null
  page.current = 1
  reload()
}

onMounted(reload)
</script>
<template>
  <PageHeader
    title="在线会话"
    subtitle="查看当前在线会话，可强制下线"
  />

  <div class="page-body">
    <el-form
      :inline="true"
      :model="filter"
      class="filter-bar"
    >
      <el-form-item label="用户 ID">
        <el-input
          v-model="filter.userId"
          placeholder="可选"
          clearable
          style="width: 220px"
          @keyup.enter="reload"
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
      <el-form-item label="批量踢出">
        <el-input-number
          v-model="kickDays"
          :min="1"
          :max="3650"
          controls-position="right"
          style="width: 110px"
        />
        <span class="kick-suffix">天前会话</span>
        <el-button
          type="danger"
          plain
          :icon="Delete"
          @click="onBatchKick"
        >
          批量踢出
        </el-button>
      </el-form-item>
    </el-form>

    <el-table
      v-loading="loading"
      :data="rows"
    >
      <el-table-column
        prop="username"
        label="用户名"
        min-width="120"
      />
      <el-table-column
        label="角色"
        min-width="160"
      >
        <template #default="{ row }">
          <RoleTags :codes="row.roles" />
        </template>
      </el-table-column>
      <el-table-column
        label="登录时间"
        min-width="170"
      >
        <template #default="{ row }">
          <TimeDisplay :iso="row.loginAt" />
        </template>
      </el-table-column>
      <el-table-column
        label="登录 IP"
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
      <el-table-column
        label="Token (前 8 位)"
        min-width="140"
      >
        <template #default="{ row }">
          <code>{{ row.maskedToken }}</code>
        </template>
      </el-table-column>
      <el-table-column
        label="操作"
        width="180"
        fixed="right"
      >
        <template #default="{ row }">
          <div class="row-actions">
            <el-tag
              v-if="row.sessionId === currentSessionId"
              type="success"
              size="small"
            >
              当前
            </el-tag>
            <el-button
              type="danger"
              link
              :disabled="row.sessionId === currentSessionId"
              @click="onKill(row.sessionId, row.username)"
            >
              强制下线
            </el-button>
          </div>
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
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search, Refresh, Delete } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import RoleTags from '@/components/common/RoleTags.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import * as adminApi from '@/api/admin'
import type { PageQueryOfUser, SessionVO } from '@/api/admin'
import { useAuthStore } from '@/stores/auth'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { isCancelError } from '@/utils/errors'

const auth = useAuthStore()
const { handle } = useErrorHandler()

const currentSessionId = computed(() => auth.currentUser?.id ?? null) // 注: store 没存 sessionId, 占位防 TS 报错

const loading = ref(false)
const rows = ref<SessionVO[]>([])
const total = ref(0)
const page = reactive({ current: 1, size: 10 })
const filter = reactive({ userId: '' })
/** 批量踢出保留窗口 (天) */
const kickDays = ref(30)

async function reload() {
  loading.value = true
  try {
    const query: PageQueryOfUser = {
      current: page.current,
      size: page.size
    }
    const r = await adminApi.pageSessions(query, {
      userId: filter.userId || undefined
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
  filter.userId = ''
  page.current = 1
  reload()
}

async function onKill(sessionId: string, username: string) {
  try {
    await ElMessageBox.confirm(
      `确定强制下线用户 ${username}? 该用户 session 会被立即失效.`,
      '强制下线',
      { type: 'warning', confirmButtonText: '确认下线', cancelButtonText: '取消' }
    )
  } catch (e) {
    if (isCancelError(e)) return
    handle(e)
    return
  }
  try {
    await adminApi.killSession(sessionId)
    ElMessage.success('已下线')
    reload()
  } catch (e) {
    handle(e)
  }
}

/**
 * 批量踢出 — 所有 login_at 早于 (now - kickDays) 的在线会话一次性失效.
 * 注意: 会包含 admin 自己的旧会话 (语义: 清理超过保留窗口的全部在线会话).
 */
async function onBatchKick() {
  try {
    await ElMessageBox.confirm(
      `确定踢出 ${kickDays.value} 天前颁发的所有在线会话? 对应 token 会立即失效, 用户需重新登录 (包括您自己的旧会话).`,
      '批量踢出会话',
      { type: 'warning', confirmButtonText: '确认踢出', cancelButtonText: '取消' }
    )
  } catch (e) {
    if (isCancelError(e)) return
    handle(e)
    return
  }
  try {
    const kicked = await adminApi.kickSessionsBefore(`${kickDays.value}d`)
    ElMessage.success(`已踢出 ${kicked} 个会话`)
    reload()
  } catch (e) {
    handle(e)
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

.kick-suffix {
  margin: 0 var(--sp-space-2) 0 var(--sp-space-1);
  color: var(--sp-text-secondary);
  font-size: 13px;
  white-space: nowrap;
}
</style>
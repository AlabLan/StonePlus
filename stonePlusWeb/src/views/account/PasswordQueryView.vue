<template>
  <PageHeader
    title="SSH密码查询"
    subtitle="按 IP (可选 username) 查询账号明文密码; 高敏操作, 操作日志将被记录"
  />

  <div class="page-body">
    <el-alert
      type="warning"
      :closable="false"
      show-icon
      title="高敏字段: 仅供运维排障 / SSH 接管; 需高级用户或管理员角色, 操作日志将被记录"
      style="margin-bottom: var(--sp-space-4)"
    />

    <el-form
      :inline="true"
      :model="form"
      class="filter-bar"
      @submit.prevent="onQuery"
    >
      <el-form-item
        label="IP"
        required
      >
        <el-input
          v-model="form.ip"
          placeholder="如 10.0.0.1"
          clearable
          style="width: 220px"
          @keyup.enter="onQuery"
        />
      </el-form-item>
      <el-form-item label="用户名">
        <el-input
          v-model="form.username"
          placeholder="可选; 留空查询该 IP 下全部账号"
          clearable
          style="width: 240px"
          @keyup.enter="onQuery"
        />
      </el-form-item>
      <el-form-item>
        <el-button
          type="primary"
          :icon="Search"
          :loading="loading"
          @click="onQuery"
        >
          查询
        </el-button>
        <el-button
          :icon="Refresh"
          @click="onReset"
        >
          重置
        </el-button>
      </el-form-item>
    </el-form>

    <div
      v-loading="loading"
      class="password-query__result"
    >
      <template v-if="result === null">
        <EmptyState description="请输入 IP 后查询" />
      </template>

      <!-- USERNAME_NOT_FOUND / IP_HAS_NO_ACCOUNTS: 业务"无数据" -->
      <template v-else-if="result.status === 'USERNAME_NOT_FOUND'">
        <EmptyState :description="`账号 ${result.requestedUsername ?? ''} @ ${result.ip ?? ''} 不存在`" />
      </template>
      <template v-else-if="result.status === 'IP_HAS_NO_ACCOUNTS'">
        <EmptyState :description="`IP ${result.ip ?? ''} 下没有任何账号`" />
      </template>

      <!-- OK: 渲染账号列表 (count >= 1) -->
      <template v-else>
        <div class="password-query__summary muted">
          共 {{ result.count }} 个账号 @ {{ result.ip }}
          <span v-if="result.requestedUsername">（用户名: {{ result.requestedUsername }}）</span>
        </div>
        <el-table :data="result.accounts ?? []">
          <el-table-column
            label="账号 ID"
            width="200"
            prop="id"
          >
            <template #default="{ row }">
              <span class="password-query__mono">{{ row.id ?? '-' }}</span>
            </template>
          </el-table-column>
          <el-table-column
            label="用户名"
            width="180"
            prop="username"
          >
            <template #default="{ row }">
              <span class="password-query__mono">{{ row.username ?? '-' }}</span>
            </template>
          </el-table-column>
          <el-table-column
            label="密码"
            min-width="280"
          >
            <template #default="{ row }">
              <!--
                readonly + 复制按钮双通道: 用户可手动选中按 Ctrl/Cmd+C,
                也可点按钮一键复制.
              -->
              <el-input
                :model-value="row.password ?? ''"
                readonly
                :class="{ 'password-query__mono': true }"
              >
                <template #append>
                  <el-button
                    :icon="DocumentCopy"
                    @click="copyToClipboard(row.password)"
                  >
                    复制
                  </el-button>
                </template>
              </el-input>
            </template>
          </el-table-column>
          <template #empty>
            <EmptyState description="无账号" />
          </template>
        </el-table>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { Search, Refresh, DocumentCopy } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import { getPlainPasswordByIp, type PlainPasswordListVO } from '@/api/account'
import { copyToClipboard } from '@/composables/useClipboard'
import { useErrorHandler } from '@/composables/useErrorHandler'

const { handle } = useErrorHandler()

const form = reactive({ ip: '', username: '' })
const loading = ref(false)
/** null = 未查询; 已查询: 始终是 PlainPasswordListVO (status 区分三态) */
const result = ref<PlainPasswordListVO | null>(null)

async function onQuery() {
  const ip = form.ip.trim()
  if (!ip) return
  loading.value = true
  try {
    const username = form.username.trim()
    result.value = await getPlainPasswordByIp({
      ip,
      username: username ? username : undefined
    })
  } catch (e) {
    handle(e)
  } finally {
    loading.value = false
  }
}

function onReset() {
  form.ip = ''
  form.username = ''
  result.value = null
}
</script>

<style scoped>
.password-query__result {
  min-height: 240px;
}

.password-query__summary {
  margin-bottom: var(--sp-space-3);
}

.password-query__mono {
  font-family: var(--sp-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
}

.password-query__mono :deep(input) {
  font-family: var(--sp-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  cursor: text;
}
</style>

<template>
  <PageHeader
    title="临期账号"
    subtitle="N 天内密码过期的账号（含已过期），可勾选后一键延期"
  >
    <template #actions>
      <el-button
        type="primary"
        :icon="AlarmClock"
        :disabled="!selectedRows.length"
        @click="resetExpiryBatchSubmit"
      >
        延期选中账号（{{ selectedRows.length }}）
      </el-button>
      <el-button
        :icon="Operation"
        @click="$router.push('/op/expire')"
      >
        SSH账号过期时间查询
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <el-alert
      type="info"
      :closable="false"
      show-icon
      class="page-alert"
      title="数据基于最近一次「SSH账号过期时间查询」的快照"
      description="若列表可能过期，请先执行一次「SSH账号过期时间查询」刷新后再操作。已过期账号需同主机未过期的特权账号代为延期，若无可用特权账号将执行失败。"
    />

    <el-form
      :inline="true"
      :model="filter"
      class="filter-bar"
    >
      <el-form-item label="过期窗口">
        <el-input-number
          v-model="filter.days"
          :min="1"
          :max="365"
          :step="1"
          style="width: 140px"
        />
        <span
          class="muted"
          style="margin-left: 8px"
        >天内过期（含已过期）</span>
      </el-form-item>
      <el-form-item>
        <el-button
          type="primary"
          :icon="Search"
          @click="reload"
        >
          查询
        </el-button>
      </el-form-item>
    </el-form>

    <el-table
      v-loading="loading"
      :data="rows"
      @selection-change="onSelectionChange"
    >
      <el-table-column
        type="selection"
        width="46"
      />
      <el-table-column
        prop="ip"
        label="IP"
        width="130"
      />
      <el-table-column
        prop="hostname"
        label="主机名"
        min-width="90"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          <span>{{ row.hostname || '-' }}</span>
        </template>
      </el-table-column>
      <el-table-column
        prop="username"
        label="用户名"
        width="110"
      />
      <el-table-column
        label="类型"
        width="100"
      >
        <template #default="{ row }">
          <StatusTag
            :value="row.accountType"
            :meta-map="ACCOUNT_TYPE_META"
          />
        </template>
      </el-table-column>
      <el-table-column
        label="主机状态"
        width="100"
      >
        <template #default="{ row }">
          <StatusTag
            v-if="row.hostStatus"
            :value="row.hostStatus"
            :meta-map="HOST_STATUS_META"
          />
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <!-- 快照层: 日期算术 tag + 内联可信度注脚（待同步 / 查询失败）。
           快照不可信（AUTH_FAIL 或查询失败）时「已过期」降级为 warning, 不当成确定断言 -->
      <el-table-column
        label="密码过期时间"
        min-width="260"
      >
        <template #header>
          <span>密码过期时间</span>
          <el-tooltip
            placement="top"
            effect="dark"
          >
            <template #content>
              基于最近一次「SSH账号过期时间查询」快照的推断（含已过期）。<br>
              待同步 = 延期/新建后尚未回查；查询失败 = 最近一次查询失败，日期为上次成功值。<br>
              若同时报「密码错误」或「查询失败」，说明密码可能被改、旧密码查不到新日期，快照「已过期」会降级为「疑似过期(快照陈旧)」——此时应改密而非延期。
            </template>
            <el-icon class="header-help">
              <QuestionFilled />
            </el-icon>
          </el-tooltip>
        </template>
        <template #default="{ row }">
          <div>
            <el-tooltip
              v-if="isExpired(row as unknown as AccountDetailVO) && isSnapshotUnreliable(row as unknown as AccountDetailVO)"
              content="快照日期已过，但最近 SSH 校验报密码错误或过期时间查询失败——密码可能被改、旧密码查不到新日期，该「已过期」可能是假象，请先核实存密"
              placement="top"
            >
              <el-tag
                type="warning"
                size="small"
                effect="plain"
                style="margin-right: 6px"
              >
                疑似过期(快照陈旧)
              </el-tag>
            </el-tooltip>
            <el-tag
              v-else-if="isExpired(row as unknown as AccountDetailVO)"
              type="danger"
              size="small"
              effect="plain"
              style="margin-right: 6px"
            >
              已过期
            </el-tag>
            <el-tag
              v-else
              type="warning"
              size="small"
              effect="plain"
              style="margin-right: 6px"
            >
              {{ daysLeft(row as unknown as AccountDetailVO) }} 天后
            </el-tag>
            <span>{{ formatUtc((row as unknown as AccountDetailVO).passwordExpireTime, settings.timezone) }}</span>
          </div>
          <!-- 内联可信度注脚 -->
          <div class="snap-note">
            <el-tag
              v-if="(row as unknown as AccountDetailVO).passwordExpirePending"
              type="info"
              size="small"
              style="margin-right: 4px"
            >
              待同步
            </el-tag>
            <el-tooltip
              v-if="(row as unknown as AccountDetailVO).lastExpireQueryFailed"
              :content="`最近一次过期时间查询失败（${formatUtc((row as unknown as AccountDetailVO).lastExpireQueryTime, settings.timezone)}）——过期时间为上次成功查询的值，主机实况未知，建议先重新执行「SSH账号过期时间查询」`"
              placement="top"
            >
              <el-tag
                type="warning"
                effect="plain"
                size="small"
              >
                查询失败
              </el-tag>
            </el-tooltip>
          </div>
        </template>
      </el-table-column>
      <!-- 主机实测层: 最近一次 SSH 登录校验（结果 + 失败分类两段式），与账号清单页/详情页同口径。
           与快照列各自独立 —— 快照说 N 天后 + 实测说失败/密码过期 并排出现 = 快照已过时的直接证据 -->
      <el-table-column
        label="最近 SSH 校验"
        min-width="200"
      >
        <template #header>
          <span>最近 SSH 校验</span>
          <el-tooltip
            placement="top"
            effect="dark"
          >
            <template #content>
              主机实测（最近一次 SSH 登录校验，截至校验时间），与账号清单页同口径：<br>
              · 结果标签 = 成功 / 失败；失败时附中文分类标签（密码错误 / 密码过期 / 网络错误等）<br>
              · 密码过期 = 主机判已过期，且存密本身有效<br>
              · 未校验 = 从未做过 SSH 登录校验（不是正常）<br>
              与快照列并排看：快照说 N 天后、实测说失败，即快照已过时的证据
            </template>
            <el-icon class="header-help">
              <QuestionFilled />
            </el-icon>
          </el-tooltip>
        </template>
        <template #default="{ row }">
          <AccountCheckStatus :account="row as unknown as AccountDetailVO" />
          <span
            v-if="(row as unknown as AccountDetailVO).lastCheckTime"
            class="muted"
            style="margin-left: 6px"
          >
            {{ formatUtc((row as unknown as AccountDetailVO).lastCheckTime, settings.timezone) }}
          </span>
        </template>
      </el-table-column>
      <el-table-column
        label="操作"
        width="90"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            type="primary"
            link
            @click="$router.push(`/account/detail/${row.id as string}`)"
          >
            详情
          </el-button>
        </template>
      </el-table-column>
      <template #empty>
        <EmptyState description="当前窗口内没有临期账号" />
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
import { useRouter } from 'vue-router'
import { AlarmClock, Operation, QuestionFilled, Search } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import AccountCheckStatus from '@/components/business/AccountCheckStatus.vue'
import {
  pageExpiringAccounts,
  resetExpiryBatch,
  type AccountDetailVO
} from '@/api/account'
import { ACCOUNT_TYPE_META, HOST_STATUS_META } from '@/constants/enums'
import { formatUtc } from '@/utils/datetime'
// 快照层判定函数（实测层状态已统一到 AccountCheckStatus 组件）
import { daysLeft, isExpired, isSnapshotUnreliable } from '@/utils/accountRisk'
import { useSettingsStore } from '@/stores/settings'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { isCancelError } from '@/utils/errors'

const router = useRouter()
const settings = useSettingsStore()
const { handle } = useErrorHandler()
const loading = ref(false)
const rows = ref<AccountDetailVO[]>([])
const total = ref(0)
const page = reactive({ current: 1, size: 10 })
const filter = reactive({ days: 7 })
const selectedRows = ref<AccountDetailVO[]>([])

function onSelectionChange(sel: AccountDetailVO[]) {
  selectedRows.value = sel
}

async function reload() {
  loading.value = true
  try {
    const r = await pageExpiringAccounts(filter.days, { current: page.current, size: page.size })
    rows.value = r.records
    total.value = r.total
  } catch (e) {
    handle(e)
  } finally {
    loading.value = false
  }
}

async function resetExpiryBatchSubmit() {
  if (!selectedRows.value.length) return
  const ids = selectedRows.value.map((r) => r.id as string)
  try {
    await ElMessageBox.confirm(
      `即将对 ${selectedRows.value.length} 个临期账号执行密码延期（chage -d），确认继续？`,
      '批量延期',
      {
        type: 'warning',
        confirmButtonText: '确认延期',
        cancelButtonText: '取消'
      }
    )
  } catch (e) {
    if (isCancelError(e)) return
    handle(e)
    return
  }
  try {
    const r = await resetExpiryBatch({ accountIds: ids })
    ElMessage.success(`已提交密码延期任务：${r.id}`)
    router.push({ path: `/task/${r.id}`, query: { from: 'account-expiring' } })
  } catch (e) {
    handle(e)
  }
}

onMounted(reload)
</script>

<style scoped>
.page-alert {
  margin-bottom: var(--sp-space-4);
}

.header-help {
  margin-left: 4px;
  vertical-align: -2px;
  color: var(--el-text-color-secondary);
  cursor: help;
}

.snap-note {
  margin-top: 4px;
  line-height: 1;
}
</style>

<template>
  <PageHeader
    title="服务引用账号"
    subtitle="服务启停/探活所依赖账号的密码状态与影响的服务数"
  >
    <template #actions>
      <el-switch
        v-model="onlyRisk"
        active-text="仅看有风险"
        inactive-text="全部账号"
        @change="reload"
      />
      <el-button
        type="primary"
        :icon="Connection"
        :disabled="!selectedRows.length"
        @click="checkSshBatchSubmit"
      >
        立即检测（{{ selectedRows.length }}）
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <el-alert
      type="warning"
      :closable="false"
      show-icon
      class="page-alert"
      :title="'数据基于最近一次 SSH 登录校验 + 过期时间查询快照，并非实时探测；红/橙项尽快处理'"
    >
      <template #default>
        <div class="alert-line">
          整体新鲜度：{{ freshnessText }}
        </div>
        <div
          v-if="orphanServices.length"
          class="alert-line"
        >
          <el-link
            type="danger"
            underline="never"
            @click="orphanExpanded = !orphanExpanded"
          >
            {{ orphanServices.length }} 个服务引用了已删除的账号（必然连不上）
            {{ orphanExpanded ? '▴ 收起' : '▾ 展开' }}
          </el-link>
          <ul
            v-if="orphanExpanded"
            class="orphan-list"
          >
            <li
              v-for="s in orphanServices"
              :key="s.id || s.name"
            >
              <router-link :to="serviceDetailLink(s.id)">
                {{ s.name || '-' }}
              </router-link>
              <span class="muted"> · {{ s.hostIp || '-' }} · 账号已删除</span>
            </li>
          </ul>
        </div>
      </template>
    </el-alert>

    <el-form
      :inline="true"
      :model="filter"
      class="filter-bar"
    >
      <el-form-item label="关键字">
        <el-input
          v-model="filter.keyword"
          placeholder="IP / 主机名 / 用户名"
          clearable
          style="width: 220px"
          @keyup.enter="reload"
        />
      </el-form-item>
      <el-form-item label="风险筛选">
        <!-- 与页头开关同一 ref，双向联动 -->
        <el-switch
          v-model="onlyRisk"
          active-text="仅看有风险"
          @change="reload"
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
      </el-form-item>
    </el-form>

    <el-table
      ref="tableRef"
      v-loading="loading"
      :data="visibleRows"
      row-key="account.id"
      @selection-change="onSelectionChange"
    >
      <el-table-column
        type="selection"
        width="46"
      />
      <el-table-column
        type="expand"
        width="46"
      >
        <template #default="{ row }">
          <div class="service-expand">
            <div class="service-expand__head">
              引用服务（{{ row.services?.length ?? 0 }}）—— 活跃排前，全部状态保留；点服务名看详情
            </div>
            <el-table
              :data="sortedServices(row.services)"
              size="small"
              border
              :row-class-name="serviceRowClass"
            >
              <el-table-column
                label="服务名"
                min-width="200"
              >
                <template #default="{ row: s }">
                  <router-link :to="serviceDetailLink(s.id)">
                    {{ s.name || '-' }}
                  </router-link>
                </template>
              </el-table-column>
              <el-table-column
                label="业务状态"
                width="110"
              >
                <template #default="{ row: s }">
                  <StatusTag
                    :value="s.businessState"
                    :meta-map="PROCESS_BUSINESS_STATE_META"
                  />
                </template>
              </el-table-column>
              <el-table-column
                label="主机 IP"
                width="140"
              >
                <template #default="{ row: s }">
                  {{ s.hostIp || '-' }}
                </template>
              </el-table-column>
              <el-table-column
                label="启动账号"
                min-width="130"
              >
                <template #default="{ row: s }">
                  <span
                    v-if="s.accountDeleted || !s.username"
                    class="muted"
                  >未知账号</span>
                  <span v-else>{{ s.username }}</span>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </template>
      </el-table-column>
      <!-- 风险等级是唯一排序键：等级升序（1 最前），同级按活跃引用数降序 -->
      <el-table-column
        label="风险等级"
        width="120"
      >
        <template #header>
          <span>风险等级</span>
          <el-tooltip
            placement="top"
            effect="dark"
          >
            <template #content>
              前端按最近 SSH 校验（实测）+ 过期时间（快照）算六等级，按等级升序排序；同级按活跃引用数降序。<br>
              「仅看有风险」= 过滤掉等级 6「正常」。<br>
              未校验不伪装成正常，按等级 5 显示在正常之前。
            </template>
            <el-icon class="header-help">
              <QuestionFilled />
            </el-icon>
          </el-tooltip>
        </template>
        <template #default="{ row }">
          <el-tag
            :type="riskOf(row.account).tagType"
            effect="dark"
            size="small"
          >
            {{ riskOf(row.account).label }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="account.ip"
        label="IP"
        width="130"
      >
        <template #default="{ row }">
          {{ row.account?.ip || '-' }}
        </template>
      </el-table-column>
      <el-table-column
        label="主机名"
        min-width="100"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          {{ row.account?.hostname || '-' }}
        </template>
      </el-table-column>
      <el-table-column
        label="用户名"
        width="110"
      >
        <template #default="{ row }">
          {{ row.account?.username || '-' }}
        </template>
      </el-table-column>
      <el-table-column
        label="类型"
        width="100"
      >
        <template #default="{ row }">
          <StatusTag
            :value="row.account?.accountType"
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
            v-if="row.account?.hostStatus"
            :value="row.account.hostStatus"
            :meta-map="HOST_STATUS_META"
          />
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <!-- 实测层：最近一次 SSH 登录校验（结果 + 失败分类两段式），与账号清单页/临期页/详情页同口径 -->
      <el-table-column
        label="最近 SSH 校验"
        min-width="190"
      >
        <template #header>
          <span>最近 SSH 校验</span>
          <el-tooltip
            placement="top"
            effect="dark"
          >
            <template #content>
              最近一次 SSH 登录校验（与账号清单页同口径）：<br>
              · 结果标签 = 成功 / 失败；失败时附中文分类标签（密码错误 / 密码过期 / 网络错误等）<br>
              · 密码错误 = 认证失败，库存密码与主机不一致<br>
              · 未校验 = 从未做过 SSH 登录校验（不是正常）
            </template>
            <el-icon class="header-help">
              <QuestionFilled />
            </el-icon>
          </el-tooltip>
        </template>
        <template #default="{ row }">
          <AccountCheckStatus :account="row.account" />
        </template>
      </el-table-column>
      <!-- 快照层：过期时间 + 待同步/查询失败注脚，沿用临期页口径 -->
      <el-table-column
        label="密码有效期(快照)"
        min-width="220"
      >
        <template #default="{ row }">
          <div>
            <el-tooltip
              v-if="isExpired(row.account) && isSnapshotUnreliable(row.account)"
              content="快照日期已过，但最近 SSH 校验报密码错误或过期时间查询失败——密码可能被改、旧密码查不到新日期，该「已过期」可能是假象，请先核实存密"
              placement="top"
            >
              <el-tag
                type="warning"
                size="small"
                effect="plain"
              >
                疑似过期(快照陈旧)
              </el-tag>
            </el-tooltip>
            <el-tag
              v-else-if="isExpired(row.account)"
              type="danger"
              size="small"
              effect="plain"
            >
              已过期
            </el-tag>
            <el-tag
              v-else-if="row.account?.passwordExpireTime"
              type="warning"
              size="small"
              effect="plain"
            >
              {{ daysLeft(row.account) }} 天后
            </el-tag>
            <span
              v-else
              class="muted"
            >无快照</span>
            <span class="snap-date">{{ formatUtc(row.account?.passwordExpireTime, settings.timezone) }}</span>
          </div>
          <div class="snap-note">
            <el-tag
              v-if="row.account?.passwordExpirePending"
              type="info"
              size="small"
            >
              待同步
            </el-tag>
            <el-tooltip
              v-if="row.account?.lastExpireQueryFailed"
              :content="`最近一次过期时间查询失败（${formatUtc(row.account.lastExpireQueryTime, settings.timezone)}）——日期为上次成功查询值，主机实况未知`"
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
      <el-table-column
        label="引用服务"
        width="110"
      >
        <template #default="{ row }">
          <el-link
            type="primary"
            underline="never"
            @click="toggleExpand(row as ServiceReferencedAccountVO)"
          >
            {{ row.activeServiceCount ?? 0 }} / {{ row.totalServiceCount ?? 0 }}
          </el-link>
        </template>
      </el-table-column>
      <el-table-column
        label="最近校验"
        width="140"
      >
        <template #default="{ row }">
          <template v-if="row.account?.lastCheckTime">
            <div>{{ formatUtc(row.account.lastCheckTime, settings.timezone) }}</div>
            <div class="muted">
              {{ fromNow(row.account.lastCheckTime) }}
            </div>
          </template>
          <span
            v-else
            class="muted"
          >未校验</span>
        </template>
      </el-table-column>
      <el-table-column
        label="操作"
        width="150"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            type="primary"
            link
            @click="router.push(accountDetailLink(row.account?.id))"
          >
            详情
          </el-button>
          <el-dropdown
            trigger="click"
            @command="(cmd: string) => onRowCommand(cmd, row as ServiceReferencedAccountVO)"
          >
            <el-button
              type="primary"
              link
            >
              更多<el-icon class="row-more-btn__icon">
                <ArrowDown />
              </el-icon>
            </el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="change-password">
                  改密向导
                </el-dropdown-item>
                <el-dropdown-item command="reset-expiry">
                  延期
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </template>
      </el-table-column>
      <template #empty>
        <EmptyState description="当前范围内没有被服务引用的账号" />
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
/**
 * 服务引用账号 — 被服务引用的账号的「存密有效性 × 爆炸半径」体检报告（只读 + 下钻 + 立即检测）。
 * SPEC_SERVICE_REFERENCED_ACCOUNTS §4。风险等级算法唯一真相在 utils/accountRisk，本页与临期页共用。
 * 本页不是操作台：不做智能预填 / 进度条 / 独立整理台。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ArrowDown, Connection, QuestionFilled, Search } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import AccountCheckStatus from '@/components/business/AccountCheckStatus.vue'
import {
  pageServiceReferencedAccounts,
  checkSshBatch,
  resetExpirySingle,
  type ServiceBriefVO,
  type ServiceReferencedAccountVO
} from '@/api/account'
import {
  ACCOUNT_TYPE_META,
  HOST_STATUS_META,
  PROCESS_BUSINESS_STATE,
  PROCESS_BUSINESS_STATE_META
} from '@/constants/enums'
import { formatUtc, fromNow } from '@/utils/datetime'
import {
  assessRisk,
  daysLeft,
  filterRisky,
  isExpired,
  isSnapshotUnreliable,
  sortByRisk
} from '@/utils/accountRisk'
import { useSettingsStore } from '@/stores/settings'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { isCancelError } from '@/utils/errors'

const router = useRouter()
const settings = useSettingsStore()
const { handle } = useErrorHandler()

const loading = ref(false)
const rows = ref<ServiceReferencedAccountVO[]>([])
const total = ref(0)
const page = reactive({ current: 1, size: 10 })
const filter = reactive({ keyword: '' })
const onlyRisk = ref(true)
const selectedRows = ref<ServiceReferencedAccountVO[]>([])
const orphanExpanded = ref(false)

const tableRef = ref<{
  toggleRowExpansion: (row: ServiceReferencedAccountVO, expanded?: boolean) => void
  clearSelection: () => void
} | null>(null)

/** 前端口径过滤 + 排序：后端只做 onlyRisk 粗过滤，风险等级是前端唯一真相 */
const visibleRows = computed(() => {
  let list = rows.value
  if (onlyRisk.value) list = filterRisky(list)
  const kw = filter.keyword.trim().toLowerCase()
  if (kw) {
    list = list.filter((r) =>
      [r.account?.ip, r.account?.hostname, r.account?.username]
        .some((v) => (v ?? '').toLowerCase().includes(kw))
    )
  }
  return sortByRisk(list)
})

/** orphanServices 是页级信息（每行同口径下发），取当前页首行即可 */
const orphanServices = computed<ServiceBriefVO[]>(() => rows.value[0]?.orphanServices ?? [])

/** 整体新鲜度：取本页最近一次 SSH 校验时刻（ISO 字典序同格式可比） */
const freshnessText = computed(() => {
  const times = rows.value
    .map((r) => r.account?.lastCheckTime)
    .filter((t): t is string => !!t)
  if (!times.length) return '本页账号均未做过 SSH 登录校验（信号新鲜度为 0）'
  const latest = times.reduce((a, b) => (a > b ? a : b))
  return `本页账号最近一次 SSH 校验：${fromNow(latest)}（${formatUtc(latest, settings.timezone)}）`
})

function riskOf(row: ServiceReferencedAccountVO['account']) {
  return assessRisk(row)
}

function isActiveService(s: ServiceBriefVO): boolean {
  return s.businessState === PROCESS_BUSINESS_STATE.ACTIVE || s.businessState === PROCESS_BUSINESS_STATE.READY
}

/** 展开行：活跃排前（后端已排，前端兜底），全部业务态保留 */
function sortedServices(services: ServiceBriefVO[] | undefined): ServiceBriefVO[] {
  return [...(services ?? [])].sort((a, b) => Number(isActiveService(b)) - Number(isActiveService(a)))
}

function serviceRowClass({ row }: { row: ServiceBriefVO }): string {
  return isActiveService(row) ? '' : 'service-row--inactive'
}

function accountDetailLink(id: string | undefined) {
  return { path: `/account/detail/${id ?? ''}`, query: { from: 'account-service-refs' } }
}

function serviceDetailLink(id: string | undefined) {
  return { path: `/process/detail/${id ?? ''}`, query: { from: 'account-service-refs' } }
}

function toggleExpand(row: ServiceReferencedAccountVO) {
  tableRef.value?.toggleRowExpansion(row)
}

function onSelectionChange(sel: ServiceReferencedAccountVO[]) {
  selectedRows.value = sel
}

async function reload() {
  loading.value = true
  try {
    const r = await pageServiceReferencedAccounts(
      { current: page.current, size: page.size },
      { onlyRisk: onlyRisk.value }
    )
    rows.value = r.records
    total.value = r.total
    tableRef.value?.clearSelection()
  } catch (e) {
    handle(e)
  } finally {
    loading.value = false
  }
}

/** 立即检测：诊断动作，只发 SSH 探测 + 写检测记录，不改业务数据 */
async function checkSshBatchSubmit() {
  const ids = selectedRows.value
    .map((r) => r.account?.id)
    .filter((id): id is string => !!id)
  if (!ids.length) return
  try {
    const r = await checkSshBatch({ accountIds: ids })
    ElMessage.success(`已提交 SSH 登录校验任务：${r.id}`)
    router.push({ path: `/task/${r.id}`, query: { from: 'account-service-refs' } })
  } catch (e) {
    handle(e)
  }
}

function onRowCommand(cmd: string, row: ServiceReferencedAccountVO) {
  const id = row.account?.id
  if (!id) return
  if (cmd === 'change-password') {
    router.push({ path: '/op/change-password', query: { accountIds: id, from: 'account-service-refs' } })
  } else if (cmd === 'reset-expiry') {
    void submitResetExpiry(id)
  }
}

async function submitResetExpiry(id: string) {
  try {
    await ElMessageBox.confirm(
      '即将对该账号执行密码延期（chage -d），确认继续？',
      '延期账号',
      { type: 'warning', confirmButtonText: '确认延期', cancelButtonText: '取消' }
    )
  } catch (e) {
    if (isCancelError(e)) return
    handle(e)
    return
  }
  try {
    const r = await resetExpirySingle(id)
    ElMessage.success(`已提交密码延期任务：${r.id}`)
    router.push({ path: `/task/${r.id}`, query: { from: 'account-service-refs' } })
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

.alert-line {
  font-size: var(--sp-font-size-xs);
  line-height: 1.7;
}

.orphan-list {
  margin: 6px 0 0;
  padding-left: 18px;
  font-size: var(--sp-font-size-xs);
  line-height: 1.8;
}

.header-help {
  margin-left: 4px;
  vertical-align: -2px;
  color: var(--el-text-color-secondary);
  cursor: help;
}

.muted {
  color: var(--sp-text-muted);
}

.snap-date {
  margin-left: 6px;
  color: var(--sp-text-secondary);
  font-size: var(--sp-font-size-xs);
}

.snap-note {
  margin-top: 2px;
}

.service-expand {
  padding: 4px 12px 12px 44px;
}

.service-expand__head {
  margin-bottom: 6px;
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-xs);
}

.service-row--inactive {
  opacity: 0.55;
}

.row-more-btn__icon {
  margin-left: 2px;
  vertical-align: -2px;
}
</style>

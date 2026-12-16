<template>
  <PageHeader
    title="SSH账号清单"
    subtitle="统一管理主机 SSH 账号、校验状态和密码有效期"
  >
    <template #actions>
      <el-button
        type="primary"
        :icon="Plus"
        @click="$router.push('/account/create')"
      >
        新建 SSH账号
      </el-button>
      <el-button
        :icon="Upload"
        @click="$router.push('/account/import')"
      >
        批量导入
      </el-button>
      <el-dropdown
        v-if="canExport"
        trigger="click"
        @command="onExport"
      >
        <el-button
          :icon="Download"
          aria-label="导出账号"
        >
          导出账号<el-icon class="el-icon--right">
            <ArrowDown />
          </el-icon>
        </el-button>
        <template #dropdown>
          <!-- 范围即命令: failed=旧密码回灌, success=最近一次校验正常, all=全量(含未校验) -->
          <el-dropdown-menu>
            <el-dropdown-item command="failed">
              失败账号
            </el-dropdown-item>
            <el-dropdown-item command="success">
              校验正常账号
            </el-dropdown-item>
            <el-dropdown-item command="all">
              全部账号
            </el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
      <el-button
        :icon="Operation"
        @click="$router.push('/op/check')"
      >
        SSH账号登录校验
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <el-form
      :inline="true"
      :model="filter"
      class="filter-bar filter-bar--advanced"
    >
      <el-form-item label="关键字">
        <el-input
          v-model="filter.keyword"
          placeholder="IP / hostname / 用户名"
          clearable
          class="fb-keyword"
          @keyup.enter="reload"
        />
      </el-form-item>
      <el-form-item label="类型">
        <el-select
          v-model="filter.accountType"
          clearable
          placeholder="全部"
          class="fb-status"
        >
          <el-option
            v-for="(meta, key) in ACCOUNT_TYPE_META"
            :key="key"
            :label="meta.label"
            :value="key"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="标签">
        <div class="label-filter">
          <el-select
            v-model="filter.labelIds"
            multiple
            collapse-tags
            clearable
            placeholder="全部"
            class="fb-label"
          >
            <el-option
              v-for="l in labelOptions"
              :key="l.id"
              :label="l.labelName"
              :value="l.id"
            />
          </el-select>
          <el-radio-group
            v-model="filter.labelMatch"
            size="small"
          >
            <el-radio-button value="ALL">
              全部
            </el-radio-button>
            <el-radio-button value="ANY">
              任一
            </el-radio-button>
          </el-radio-group>
        </div>
      </el-form-item>
      <div class="filter-actions">
        <el-popover
          trigger="click"
          :width="400"
          placement="bottom-end"
        >
          <template #reference>
            <el-button :icon="Filter">
              更多筛选{{ advancedCount ? ` (${advancedCount})` : '' }}
            </el-button>
          </template>
          <div class="filter-adv-panel">
            <div class="filter-adv-row">
              <span class="filter-adv-label">最近校验</span>
              <el-select
                v-model="filter.lastCheckResult"
                clearable
                :teleported="false"
                placeholder="全部"
                style="flex: 1"
              >
                <el-option
                  v-for="(meta, key) in CHECK_RESULT_META"
                  :key="key"
                  :label="meta.label"
                  :value="key"
                />
                <el-option
                  label="未校验"
                  value="UNCHECKED"
                />
              </el-select>
            </div>
            <div class="filter-adv-row">
              <span class="filter-adv-label">失败分类</span>
              <el-select
                v-model="filter.lastCheckCategory"
                clearable
                :teleported="false"
                :disabled="filter.lastCheckResult !== 'FAILED'"
                placeholder="全部"
                style="flex: 1"
              >
                <el-option
                  v-for="(meta, key) in FAILURE_CATEGORY_META"
                  :key="key"
                  :label="meta.label"
                  :value="key"
                />
              </el-select>
            </div>
            <div class="filter-adv-footer">
              <el-button
                text
                type="primary"
                :disabled="!advancedCount"
                @click="clearAdvanced"
              >
                清空高级筛选
              </el-button>
            </div>
          </div>
        </el-popover>
        <el-button
          type="primary"
          :icon="Search"
          title="查询"
          @click="reload"
        >
          <span class="fb-btn-text">查询</span>
        </el-button>
        <el-button
          :icon="Refresh"
          title="重置"
          @click="reset"
        >
          <span class="fb-btn-text">重置</span>
        </el-button>
      </div>
    </el-form>

    <el-table
      v-loading="loading"
      :data="rows"
      :empty-text="emptyText"
    >
      <el-table-column
        prop="ip"
        label="IP"
        width="140"
      />
      <el-table-column
        prop="hostname"
        label="主机名"
        min-width="140"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          <span>{{ row.hostname || '-' }}</span>
        </template>
      </el-table-column>
      <el-table-column
        prop="username"
        label="用户名"
        width="140"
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
      <el-table-column
        label="最近 SSH 校验"
        min-width="220"
      >
        <template #default="{ row }">
          <AccountCheckStatus :account="row as unknown as AccountDetailVO" />
          <span
            v-if="row.lastCheckTime"
            class="muted"
            style="margin-left: 6px"
          >
            {{ formatUtc(row.lastCheckTime, settings.timezone) }}
          </span>
        </template>
      </el-table-column>
      <el-table-column
        label="标签"
        min-width="160"
      >
        <template #default="{ row }">
          <template v-if="(row.labelIds ?? []).length">
            <el-tag
              v-for="lid in row.labelIds"
              :key="lid"
              size="small"
              :color="labelsMap[lid]?.color"
              effect="dark"
              class="label-chip"
              style="margin-right: 4px"
            >
              {{ labelsMap[lid]?.labelName ?? lid }}
            </el-tag>
          </template>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="密码过期"
        width="170"
      >
        <template #default="{ row }">
          <span v-if="row.passwordExpireTime">
            {{ formatUtc(row.passwordExpireTime, settings.timezone) }}
            <el-tag
              v-if="row.passwordExpirePending"
              type="warning"
              size="small"
              style="margin-left: 4px"
            >
              待同步
            </el-tag>
          </span>
          <el-tag
            v-else-if="row.passwordExpirePending"
            type="warning"
            size="small"
          >
            待同步
          </el-tag>
          <el-tag
            v-else
            type="success"
            size="small"
          >
            永不过期
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        label="操作"
        :width="canOpenTerminal ? 310 : 150"
        fixed="right"
      >
        <template #default="{ row }">
          <div class="row-actions">
            <el-button
              v-if="canOpenTerminal"
              type="primary"
              link
              @click="$router.push({ path: '/files', query: { hostId: row.hostId, accountId: row.id, scope: 'HOST' } })"
            >
              文件
            </el-button>
            <el-button
              v-if="canOpenTerminal"
              type="primary"
              link
              @click="$router.push({ path: '/terminal', query: { hostId: row.hostId, accountId: row.id } })"
            >
              远程终端
            </el-button>
            <el-button
              type="primary"
              link
              @click="$router.push(`/account/detail/${row.id as string}`)"
            >
              详情
            </el-button>
            <el-dropdown
              trigger="click"
              @command="(cmd) => onAction(cmd as AccountAction, row as unknown as AccountDetailVO)"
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
                <!-- 与详情页头同一套规则: 上组=SSH 作业(频率序), 下组=平台动作, 危险项红字 -->
                <el-dropdown-menu>
                  <el-dropdown-item command="check">
                    SSH账号登录校验
                  </el-dropdown-item>
                  <el-dropdown-item command="expire">
                    SSH账号过期时间查询
                  </el-dropdown-item>
                  <el-dropdown-item command="resetExpiry">
                    SSH账号密码延期
                  </el-dropdown-item>
                  <el-dropdown-item
                    command="changePassword"
                    class="danger-action"
                  >
                    SSH账号密码修改
                  </el-dropdown-item>
                  <el-dropdown-item
                    command="password"
                    divided
                  >
                    查看密码
                  </el-dropdown-item>
                  <el-dropdown-item
                    command="delete"
                    divided
                    class="danger-action"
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

  <!-- ========== 查看密码 Dialog (高敏, 复用 PasswordDialog) ========== -->
  <PasswordDialog
    v-model="passwordDialogVisible"
    :loading="passwordDialogLoading"
    :data="passwordDialogData"
  />

  <!-- ========== 单台改密 Dialog (SPEC_CHANGE_PASSWORD §4.5 E2) ========== -->
  <ChangePasswordDialog
    v-model="changePasswordDialogVisible"
    :account="changePasswordTarget"
    @submitted="onChangePasswordSubmitted"
  />
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { Plus, Upload, Search, Refresh, Operation, ArrowDown, Filter, Download } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { LabelMatchMode } from '@/types/api'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import AccountCheckStatus from '@/components/business/AccountCheckStatus.vue'
import PasswordDialog from '@/components/business/PasswordDialog.vue'
import ChangePasswordDialog from '@/components/business/ChangePasswordDialog.vue'
import {
  pageAccounts,
  deleteAccount,
  checkSshSingle,
  getExpireTimeSingle,
  resetExpirySingle,
  getPlainPasswordById,
  exportAccounts,
  type AccountDetailVO,
  type AccountExportScope,
  type PlainPasswordVO
} from '@/api/account'
import type { TaskVO } from '@/api/task'
import { useAccountLabelOptions } from '@/composables/useOptions'
import { ACCOUNT_TYPE_META, HOST_STATUS_META, CHECK_RESULT_META, FAILURE_CATEGORY_META, type FailureCategory } from '@/constants/enums'
import { formatUtc } from '@/utils/datetime'
import { downloadBlob } from '@/utils/download'
import dayjs from 'dayjs'
import { useSettingsStore } from '@/stores/settings'
import { useAuthStore } from '@/stores/auth'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { isCancelError } from '@/utils/errors'

const settings = useSettingsStore()
const { handle } = useErrorHandler()
const router = useRouter()
const auth = useAuthStore()

/** 远程终端入口: 后端 WS 握手拒 GUEST — 非 GUEST 角色才显示 */
const canOpenTerminal = computed(() => auth.hasPermission('terminal:use'))

/**
 * 导出账号入口 (三范围 dropdown): 后端 @RequiresPermission("account:export") 与
 * "查看密码"同口径 — 前端仅做可见性对齐 (后端每次请求独立复核), 无权限不显示按钮.
 */
const canExport = computed(() => auth.hasPermission('account:export'))
const loading = ref(false)
const rows = ref<AccountDetailVO[]>([])
const total = ref(0)
const page = reactive({ current: 1, size: 10 })
const filter = reactive<{
  keyword: string
  accountType: string
  lastCheckResult: string
  lastCheckCategory: string
  labelIds: string[]
  labelMatch: LabelMatchMode
}>({
  keyword: '',
  accountType: '',
  lastCheckResult: '',
  lastCheckCategory: '',
  labelIds: [],
  labelMatch: 'ANY'
})

// 联动: 选失败分类 → 自动锁定"最近校验=失败"; 最近校验离开失败 → 清空分类 (避免无效组合)
watch(
  () => filter.lastCheckCategory,
  (v) => {
    if (v) filter.lastCheckResult = 'FAILED'
  }
)
watch(
  () => filter.lastCheckResult,
  (v) => {
    if (v && v !== 'FAILED') filter.lastCheckCategory = ''
  }
)

/**
 * 账号标签下拉 + id → label 映射 (标签列渲染用) — 走 OPTIONS 通道投影 (SPEC_OPTION_CHANNEL §5.2):
 * labelName←item.label, color←item.attrs.color
 */
const { items: accountLabelItems } = useAccountLabelOptions()
const labelOptions = computed(() =>
  accountLabelItems.value.map((l) => ({ id: l.id, labelName: l.label, color: l.attrs.color ?? undefined }))
)
const labelsMap = computed(() => {
  const map: Record<string, (typeof labelOptions.value)[number]> = {}
  for (const l of labelOptions.value) map[l.id] = l
  return map
})

/** 空态文案: 标签多选时点破 ALL/ANY 语义, 防止"以为没数据" */
const emptyText = computed(() => {
  if (filter.labelIds.length >= 2) {
    return filter.labelMatch === 'ALL' ? '无同时含全部所选标签的账号' : '无含任一所选标签的账号'
  }
  return '暂无数据'
})

async function reload() {
  loading.value = true
  try {
    const r = await pageAccounts(
      { current: page.current, size: page.size },
      {
        keyword: filter.keyword || undefined,
        accountType: filter.accountType ? (filter.accountType as AccountDetailVO['accountType']) : undefined,
        lastCheckResult: filter.lastCheckResult
          ? (filter.lastCheckResult as 'SUCCESS' | 'FAILED' | 'UNCHECKED')
          : undefined,
        lastCheckCategory: filter.lastCheckCategory
          ? (filter.lastCheckCategory as FailureCategory)
          : undefined,
        labelIds: filter.labelIds.length ? filter.labelIds : undefined,
        labelMatch: filter.labelIds.length >= 2 ? filter.labelMatch : undefined
      }
    )
    rows.value = r.records
    total.value = r.total
  } finally {
    loading.value = false
  }
}

/**
 * 已启用的高级筛选数量 (更多筛选按钮计数): 最近校验 / 失败分类。
 * 两者是联动对 (分类只在最近校验=失败时可选), 收进同一个 popover 面板。
 */
const advancedCount = computed(
  () => [filter.lastCheckResult, filter.lastCheckCategory].filter(Boolean).length
)

/** 清空高级筛选并重查 (与「重置」行为对齐: 清完立刻生效) */
function clearAdvanced() {
  filter.lastCheckResult = ''
  filter.lastCheckCategory = ''
  page.current = 1
  reload()
}

/** 各范围的确认文案 (标题 + 高敏警告) — failed 保留旧密码回灌语境的提醒 */
const EXPORT_CONFIRM: Record<AccountExportScope, { title: string; message: string }> = {
  failed: {
    title: '导出失败账号',
    message: '导出文件将包含全部 SSH 校验失败账号的明文密码，请妥善保管，同步完成后建议删除文件。'
  },
  success: {
    title: '导出校验正常账号',
    message: '导出文件将包含全部最近一次校验正常账号的明文密码，请妥善保管，防止泄露。'
  },
  all: {
    title: '导出全部账号',
    message: '导出文件将包含全部账号（含未校验）的明文密码，请妥善保管，防止泄露。'
  }
}

/**
 * 导出账号 (高敏: 文件含所选范围账号的明文密码).
 * 二次确认 → axios blob 下载 (token 在 header, 原生 <a> 直链会 401) → 成功 toast.
 * tz 传当前时区让后端格式化时间列, 与页面显示口径一致; 取消走 ElMessageBox reject, 不弹错误.
 * 文件名带 scope 片段, 防止多批导出文件落地后分不清范围.
 */
async function onExport(scope: AccountExportScope) {
  const { title, message } = EXPORT_CONFIRM[scope]
  try {
    await ElMessageBox.confirm(message, title, {
      type: 'warning',
      confirmButtonText: '导出',
      cancelButtonText: '取消'
    })
  } catch {
    return // 用户取消
  }
  try {
    const blob = await exportAccounts(scope, settings.timezone)
    downloadBlob(blob, `stone-plus-accounts-${scope}-${dayjs().format('YYYYMMDD-HHmmss')}.xlsx`)
    ElMessage.success('导出完成')
  } catch (e) {
    handle(e)
  }
}

function reset() {
  filter.keyword = ''
  filter.accountType = ''
  filter.lastCheckResult = ''
  filter.lastCheckCategory = ''
  filter.labelIds = []
  filter.labelMatch = 'ANY'
  page.current = 1
  reload()
}

type AccountAction = 'check' | 'expire' | 'resetExpiry' | 'changePassword' | 'password' | 'delete'

const passwordDialogVisible = ref(false)
const passwordDialogLoading = ref(false)
const passwordDialogData = ref<PlainPasswordVO | null>(null)

/** 单台改密弹窗 (E2): 目标账号 + 显隐 */
const changePasswordDialogVisible = ref(false)
const changePasswordTarget = ref<AccountDetailVO | null>(null)

/**
 * 改密提交成功后跳任务详情, from=account-list 让详情页有"返回账号列表".
 * 弹窗自身负责提交, 这里只做跳转 —— 避免"组件在弹窗里, 跳转在页面里"两处各写一遍.
 */
function onChangePasswordSubmitted(task: TaskVO) {
  router.push({ path: `/task/${task.id}`, query: { from: 'account-list' } })
}

async function onQueryPassword(row: AccountDetailVO) {
  // 高敏二次确认 (与"删除"对称, 防止误触泄露明文密码)
  try {
    await ElMessageBox.confirm(
      `即将以明文形式展示账号 ${row.username} @ ${row.ip} 的密码，请确认操作合法`,
      '查看明文密码',
      {
        type: 'warning',
        confirmButtonText: '我已确认，继续查看',
        cancelButtonText: '取消'
      }
    )
  } catch (e) {
    if (isCancelError(e)) return
    handle(e)
    return
  }
  passwordDialogVisible.value = true
  passwordDialogLoading.value = true
  passwordDialogData.value = null
  try {
    passwordDialogData.value = await getPlainPasswordById(row.id)
  } catch (e) {
    handle(e)
    passwordDialogVisible.value = false
  } finally {
    passwordDialogLoading.value = false
  }
}

async function onAction(action: AccountAction, row: AccountDetailVO) {
  if (action === 'check') {
    try {
      const r = await checkSshSingle(row.id)
      ElMessage.success(`已提交 SSH账号登录校验任务：${r.id}`)
      router.push({ path: `/task/${r.id}`, query: { from: 'account-list' } })
    } catch (e) {
      handle(e)
    }
    return
  }
  if (action === 'expire') {
    try {
      const r = await getExpireTimeSingle(row.id)
      ElMessage.success(`已提交 SSH账号过期时间查询任务：${r.id}`)
      router.push({ path: `/task/${r.id}`, query: { from: 'account-list' } })
    } catch (e) {
      handle(e)
    }
    return
  }
  if (action === 'resetExpiry') {
    try {
      const r = await resetExpirySingle(row.id)
      ElMessage.success(`已提交 SSH账号密码延期任务：${r.id}`)
      router.push({ path: `/task/${r.id}`, query: { from: 'account-list' } })
    } catch (e) {
      handle(e)
    }
    return
  }
  if (action === 'changePassword') {
    // 弹窗自己负责输入/生成/二次确认/提交, 这里只把目标递进去
    changePasswordTarget.value = row
    changePasswordDialogVisible.value = true
    return
  }
  if (action === 'password') {
    await onQueryPassword(row)
    return
  }
  // delete — 键入式二次确认: 删除不可恢复且行内按钮易误触, 光"点确认"不够,
  // 强制输入「删除」让用户停顿一下 (与详情页删除同一机制)
  try {
    await ElMessageBox.prompt(
      `即将永久删除账号 ${row.username}（@${row.ip}），此操作不可恢复。请输入「删除」二字以确认。`,
      '删除账号',
      {
        type: 'warning',
        confirmButtonText: '确认删除',
        cancelButtonText: '取消',
        inputPattern: /^删除$/,
        inputErrorMessage: '请输入「删除」二字以确认'
      }
    )
    await deleteAccount(row.id)
    ElMessage.success('已删除')
    reload()
  } catch (e) {
    // 用户取消 ElMessageBox → 字符串 'cancel'; 真正的 API 错误 → handle 弹 toast
    if (!isCancelError(e)) handle(e)
  }
}

onMounted(async () => {
  await reload()
})
</script>

<style scoped>
/* 标签筛选: 多选下拉 + 全部/任一 语义开关 */
.label-filter {
  display: inline-flex;
  gap: 8px;
  align-items: center;
}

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

/* 行内"更多"菜单里的危险项 (与详情页/主机详情页同一处理: 红字) */
:deep(.danger-action) {
  color: var(--sp-danger);
}
</style>

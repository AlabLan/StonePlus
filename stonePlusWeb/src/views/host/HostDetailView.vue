<template>
  <PageHeader
    :title="host?.hostname || host?.ip || '主机详情'"
    :subtitle="host?.ip"
  >
    <template #actions>
      <el-button
        type="primary"
        :icon="Operation"
        :loading="collecting"
        @click="onCollect"
      >
        主机信息采集
      </el-button>
      <el-dropdown
        trigger="click"
        @command="onMoreAction"
      >
        <el-button :icon="MoreFilled">
          更多
        </el-button>
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item command="edit">
              编辑主机
            </el-dropdown-item>
            <el-dropdown-item
              command="delete"
              divided
              class="danger-action"
            >
              删除主机
            </el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
    </template>
  </PageHeader>

  <!-- 采集账号选择: 用户可选指定账号, 不选时后端自动挑选可连接账号 -->
  <el-dialog
    v-model="collectDialogVisible"
    title="主机信息采集"
    width="480px"
  >
    <el-form label-width="96px">
      <el-form-item label="执行账号">
        <el-select
          v-model="collectAccountId"
          placeholder="自动选择最佳账号（推荐）"
          clearable
          filterable
          style="width: 100%"
        >
          <el-option
            v-for="a in accounts"
            :key="a.id"
            :value="a.id"
            :label="`${a.username} (${a.accountType})`"
          />
        </el-select>
        <div class="collect-hint">
          不选择时，系统自动挑选能连接的账号（优先最近校验通过的账号，普通账号也能完成资产采集）
        </div>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="collectDialogVisible = false">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="collecting"
        @click="doCollect"
      >
        开始采集
      </el-button>
    </template>
  </el-dialog>

  <div
    v-loading="loading"
    class="page-body"
  >
    <template v-if="host">
      <el-tabs v-model="activeTab">
        <!-- ========== 基本信息 ========== -->
        <el-tab-pane
          label="基本信息"
          name="basic"
        >
          <el-descriptions
            :column="3"
            border
          >
            <el-descriptions-item label="IP">
              {{ host.ip }}
            </el-descriptions-item>
            <el-descriptions-item label="第二 IP">
              {{ host.secondIp || '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="SSH 端口">
              {{ host.sshPort }}
            </el-descriptions-item>
            <el-descriptions-item label="主机名">
              {{ host.hostname || '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="系统">
              {{ host.osType || '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="状态">
              <StatusTag
                :value="host.status"
                :meta-map="HOST_STATUS_META"
              />
            </el-descriptions-item>
            <el-descriptions-item label="来源">
              <StatusTag
                :value="host.createdSource"
                :meta-map="CREATED_SOURCE_META"
              />
            </el-descriptions-item>
            <el-descriptions-item label="最近采集">
              {{ host.lastCollectedAt ? formatUtc(host.lastCollectedAt, settings.timezone) : '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="创建时间">
              {{ formatUtc(host.createTime, settings.timezone) }}
            </el-descriptions-item>
            <el-descriptions-item
              :span="3"
              label="描述"
            >
              {{ host.description || '-' }}
            </el-descriptions-item>
            <el-descriptions-item
              :span="3"
              label="标签"
            >
              <template v-if="(host.labelIds ?? []).length">
                <el-tag
                  v-for="lid in host.labelIds"
                  :key="lid"
                  size="small"
                  :color="labelsMap[lid]?.color"
                  effect="dark"
                  class="label-chip"
                  style="margin-right: 6px"
                >
                  {{ labelsMap[lid]?.labelName ?? lid }}
                </el-tag>
              </template>
              <span
                v-else
                class="muted"
              >未打标签</span>
            </el-descriptions-item>
            <el-descriptions-item
              v-if="host.lastCollectError"
              :span="3"
              label="最近采集错误"
            >
              <el-text type="danger">
                {{ host.lastCollectError }}
              </el-text>
            </el-descriptions-item>
          </el-descriptions>
        </el-tab-pane>

        <!-- ========== 资产信息 ========== -->
        <el-tab-pane
          label="资产信息"
          name="assets"
        >
          <el-descriptions
            :column="3"
            border
          >
            <el-descriptions-item label="发行版">
              {{ host.osDistribution || '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="系统版本">
              {{ host.osVersion || '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="内核">
              {{ host.kernelVersion || '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="架构">
              {{ host.arch || '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="虚拟化">
              {{ host.hypervisorType || '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="CPU 型号">
              {{ host.cpuModel || '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="物理核">
              {{ host.cpuPhysicalCores ?? '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="逻辑核">
              {{ host.cpuLogicalCores ?? '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="内存">
              {{ formatMemoryMb(host.memoryTotalMb) }}
            </el-descriptions-item>
            <el-descriptions-item label="磁盘">
              {{ formatDiskGb(host.diskTotalGb) }}
            </el-descriptions-item>
            <el-descriptions-item label="制造商">
              {{ host.manufacturer || '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="产品名">
              {{ host.productName || '-' }}
            </el-descriptions-item>
            <el-descriptions-item
              label="序列号"
              :span="3"
            >
              {{
                host.serialNumber || '-'
              }}
            </el-descriptions-item>
          </el-descriptions>
          <el-alert
            v-if="host.status === 'UNVERIFIED' || host.status === 'FAILED'"
            type="warning"
            :closable="false"
            style="margin-top: 16px"
            show-icon
          >
            资产信息尚未采集完整. 点击右上角"主机信息采集"按钮通过 SSH 采集.
          </el-alert>
        </el-tab-pane>

        <!-- ========== 账号 ========== -->
        <el-tab-pane
          label="账号"
          name="accounts"
        >
          <CheckStatsCard
            v-if="host"
            :stats="checkStats"
            :loading="checkStatsLoading"
            :scope="host.id"
            class="host-detail__stats"
          />
          <el-table
            v-loading="accountsLoading"
            :data="accounts"
            size="small"
          >
            <el-table-column
              prop="username"
              label="用户名"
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
              label="最近 SSH 校验"
              min-width="180"
            >
              <template #default="{ row }">
                <span
                  v-if="!row.lastCheckTime"
                  class="muted"
                >未校验</span>
                <template v-else>
                  <StatusTag
                    :value="row.lastCheckResult"
                    :meta-map="CHECK_RESULT_META"
                  />
                  <span
                    class="muted"
                    style="margin-left: 8px"
                  >
                    {{ formatUtc(row.lastCheckTime, settings.timezone) }}
                  </span>
                </template>
              </template>
            </el-table-column>
            <el-table-column
              label="过期时间"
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
              :width="canOpenTerminal ? 230 : 100"
            >
              <template #default="{ row }">
                <el-button
                  v-if="canOpenTerminal"
                  text
                  type="primary"
                  size="small"
                  @click="$router.push({ path: '/files', query: { hostId: host.id, accountId: row.id, scope: 'HOST' } })"
                >
                  文件
                </el-button>
                <el-button
                  v-if="canOpenTerminal"
                  text
                  type="primary"
                  size="small"
                  @click="$router.push({ path: '/terminal', query: { hostId: host.id, accountId: row.id } })"
                >
                  远程终端
                </el-button>
                <el-button
                  text
                  type="primary"
                  size="small"
                  @click="$router.push(`/account/detail/${row.id}`)"
                >
                  详情
                </el-button>
              </template>
            </el-table-column>
            <template #empty>
              <EmptyState />
            </template>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </template>
  </div>

  <HostFormDialog
    v-if="host"
    v-model="formVisible"
    :host="host"
    :labels="labelOptions"
    @saved="reload"
  />
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { MoreFilled, Operation } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import CheckStatsCard from '@/components/common/CheckStatsCard.vue'
import HostFormDialog from '@/components/business/HostFormDialog.vue'
import { getHost, deleteHost, collectHostInfoSingle } from '@/api/host'
import { pageAccounts, getAccountCheckStats, type AccountCheckStatsVO } from '@/api/account'
import { useHostLabelOptions } from '@/composables/useOptions'
import {
  HOST_STATUS_META,
  CREATED_SOURCE_META,
  ACCOUNT_TYPE_META,
  CHECK_RESULT_META
} from '@/constants/enums'
import { formatUtc } from '@/utils/datetime'
import { formatDiskGb, formatMemoryMb } from '@/utils/capacity'
import { useSettingsStore } from '@/stores/settings'
import { useAuthStore } from '@/stores/auth'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { isCancelError } from '@/utils/errors'
import type { HostVO, AccountDetailVO } from '@/api'

const props = defineProps<{ id: string }>()
const router = useRouter()
const settings = useSettingsStore()
const auth = useAuthStore()
const { handle } = useErrorHandler()

/** 远程终端入口: 后端 WS 握手拒 GUEST — 非 GUEST 角色才显示该入口 */
const canOpenTerminal = computed(() => auth.hasPermission('terminal:use'))

const loading = ref(false)
const host = ref<HostVO | null>(null)
const accounts = ref<AccountDetailVO[]>([])
const accountsLoading = ref(false)
const checkStats = ref<AccountCheckStatsVO | null>(null)
const checkStatsLoading = ref(false)
const activeTab = ref('basic')

const formVisible = ref(false)
const collecting = ref(false)

/** 采集账号选择弹窗: 空 = 自动选账号 (后端算法兜底) */
const collectDialogVisible = ref(false)
const collectAccountId = ref<string>('')

/**
 * 主机标签下拉 + id → label 映射 (标签展示用) — 走 OPTIONS 通道投影 (SPEC_OPTION_CHANNEL §5.2):
 * labelName←item.label, color←item.attrs.color
 */
const { items: hostLabelItems } = useHostLabelOptions()
const labelOptions = computed(() =>
  hostLabelItems.value.map((l) => ({ id: l.id, labelName: l.label, color: l.attrs.color ?? undefined }))
)
const labelsMap = computed(() => {
  const map: Record<string, (typeof labelOptions.value)[number]> = {}
  for (const l of labelOptions.value) map[l.id] = l
  return map
})

async function reload() {
  loading.value = true
  try {
    host.value = await getHost(props.id)
  } finally {
    loading.value = false
  }
}

async function loadAccounts() {
  accountsLoading.value = true
  try {
    const r = await pageAccounts({ current: 1, size: 50 }, { hostId: props.id })
    accounts.value = r.records
  } finally {
    accountsLoading.value = false
  }
}

async function loadCheckStats() {
  checkStatsLoading.value = true
  try {
    checkStats.value = await getAccountCheckStats({ hostId: props.id })
  } catch (e) {
    // 详情页允许 stats 失败不阻塞主流程 — 用 useErrorHandler 静默展示空态
    handle(e)
    checkStats.value = null
  } finally {
    checkStatsLoading.value = false
  }
}

async function onCollect() {
  // 打开账号选择弹窗: 用户可手动指定采集账号, 不选则走自动算法兜底
  collectAccountId.value = ''
  collectDialogVisible.value = true
}

async function doCollect() {
  if (!host.value) return
  if (accounts.value.length === 0) {
    ElMessage.warning('该主机暂无纳管账号，请先在账号管理中添加账号')
    return
  }
  collecting.value = true
  try {
    const r = await collectHostInfoSingle(host.value.id, collectAccountId.value || undefined)
    ElMessage.success(`已提交采集任务: ${r.id}`)
    collectDialogVisible.value = false
    router.push({ path: `/task/${r.id}`, query: { from: 'host', fromId: host.value.id } })
  } catch (e) {
    handle(e)
  } finally {
    collecting.value = false
  }
}

async function onMoreAction(command: string) {
  if (command === 'edit') {
    formVisible.value = true
    return
  }
  if (command !== 'delete' || !host.value) return

  try {
    await ElMessageBox.confirm(`删除主机 ${host.value.ip} 后无法恢复，确认继续？`, '删除主机', {
      type: 'warning',
      confirmButtonText: '确认删除',
      cancelButtonText: '取消'
    })
  } catch (e) {
    // 用户取消 → 静默
    if (isCancelError(e)) return
    handle(e)
    return
  }
  await onDelete()
}

async function onDelete() {
  if (!host.value) return
  try {
    await deleteHost(host.value.id)
    ElMessage.success('已删除')
    router.push('/host/list')
  } catch (e) {
    handle(e)
  }
}

onMounted(async () => {
  await Promise.all([reload(), loadAccounts(), loadCheckStats()])
})
</script>

<style scoped>
.page-body {
  min-height: 400px;
}

.host-detail__stats {
  margin-bottom: var(--sp-space-4);
}

.collect-hint {
  margin-top: var(--sp-space-1);
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-xs);
  line-height: 1.5;
}

:deep(.danger-action) {
  color: var(--sp-danger);
}
</style>

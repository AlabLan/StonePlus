<template>
  <div class="page-body">
    <PageHeader
      title="文件管理"
      :subtitle="contextSubtitle"
    >
      <template #actions>
        <el-button
          type="primary"
          :icon="Plus"
          :loading="hostsLoading"
          @click="openNewBrowse"
        >
          {{ hasContext ? '换一台主机' : '开始浏览' }}
        </el-button>
      </template>
    </PageHeader>

    <!-- 缺上下文: 空态引导新建浏览 (镜像远程终端的"新建会话"模式) -->
    <div
      v-if="!hasContext"
      class="fm-empty"
    >
      <EmptyState description="选择一台主机和一个 SSH 账号，开始浏览远端文件">
        <el-button
          type="primary"
          :icon="FolderOpened"
          @click="openNewBrowse"
        >
          开始浏览
        </el-button>
      </EmptyState>
    </div>

    <FileManagerPanel
      v-else
      :key="panelKey"
      :host-id="hostId"
      :account-id="accountId"
      :scope="scope"
      :scope-id="scopeId"
      :initial-path="initialPath"
      :initial-file="initialFile"
      :switchable="allowScopeSwitch"
      @path-change="onPathChange"
      @scope-change="onScopeChange"
    />

    <!-- 新建浏览: 先选主机 → 再选该主机账号 (与远程终端"新建会话"同模式) -->
    <el-dialog
      v-model="dialogVisible"
      title="浏览远端文件"
      width="480px"
      :close-on-click-modal="false"
    >
      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="dialog-hint"
      >
        以所选账号的身份浏览文件 — 能看到什么、能改什么，都由这个账号在远端的真实权限决定。
      </el-alert>
      <el-form
        label-width="80px"
        @submit.prevent
      >
        <el-form-item
          label="主机"
          required
        >
          <el-select
            v-model="selHostId"
            filterable
            placeholder="选择要浏览的主机"
            style="width: 100%"
            :loading="hostsLoading"
            @change="onHostChange"
          >
            <!-- 通道投影: ip←label / hostname←subLabel -->
            <el-option
              v-for="h in hosts"
              :key="h.id"
              :value="h.id"
              :label="h.label"
            >
              <span>{{ h.label }}</span>
              <span
                v-if="h.subLabel"
                class="muted"
                style="margin-left: 8px"
              >{{ h.subLabel }}</span>
            </el-option>
          </el-select>
        </el-form-item>
        <el-form-item
          label="账号"
          required
        >
          <el-select
            v-model="selAccountId"
            filterable
            :disabled="!selHostId"
            placeholder="选择该主机的登录账号"
            style="width: 100%"
            :loading="accountsLoading"
            :no-data-text="selHostId ? '该主机暂无账号，请先在 SSH账号清单中添加' : '请先选择主机'"
          >
            <el-option
              v-for="a in accounts"
              :key="a.id"
              :value="a.id"
              :label="a.username"
            >
              <span>{{ a.username }}</span>
              <span
                class="muted"
                style="margin-left: 8px"
              >{{ a.accountType }}</span>
            </el-option>
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">
          取消
        </el-button>
        <el-button
          type="primary"
          :disabled="!selHostId || !selAccountId"
          @click="confirmNewBrowse"
        >
          开始浏览
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { FolderOpened, Plus } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import FileManagerPanel from '@/views/file/FileManagerPanel.vue'
import type { ScopeKind } from '@/api/file'
import { getAccount, pageAccounts, type AccountDetailVO } from '@/api/account'
import { useHostOptions } from '@/composables/useOptions'
import { useErrorHandler } from '@/composables/useErrorHandler'

/**
 * 文件管理路由页 — 包 FileManagerPanel 并负责 URL 状态同步 (§11.2.2):
 * 当前位置 (path) 与入口 (hostId/accountId/scope/scopeId) 都在 query 上,
 * 刷新页面不丢位置, 复制链接可直接分享给同事, 各详情页入口深链直达.
 *
 * 一级菜单入口 (V13.1): 无 query 时空态引导; 「新建浏览」选主机→选账号,
 * 与远程终端"新建会话"同模式 — 不再要求用户先去账号清单找入口.
 */
const route = useRoute()
const router = useRouter()
const { handle } = useErrorHandler()

const hostId = computed(() => (route.query.hostId as string) ?? '')
const accountId = computed(() => (route.query.accountId as string) ?? '')
const scope = computed<ScopeKind>(() =>
  route.query.scope === 'PROCESS_DEPLOY' ? 'PROCESS_DEPLOY' : 'HOST'
)
const scopeId = computed(() => (route.query.scopeId as string) || undefined)
const initialPath = computed(() => (route.query.path as string) || undefined)
/**
 * 深链直达文件 (2026-09-10): process 详情页「查看启动日志」带 file=<日志文件名> 进来 —
 * 面板加载后自动以预览模式打开该文件 (scope root / initialPath + file 拼接).
 * 仅作初始打开用, 后续浏览不受影响.
 */
const initialFile = computed(() => (route.query.file as string) || undefined)
const allowScopeSwitch = computed(() => route.query.switchable === '1')

const hasContext = computed(() => !!hostId.value && !!accountId.value)

/** 服务入口的 scopeId 快照: onScopeChange 切到 HOST 会从 query 删掉 scopeId, 切回时靠它恢复 */
const originalScopeId = (route.query.scopeId as string) || undefined
const panelKey = computed(() => `${hostId.value}:${accountId.value}:${scope.value}:${scopeId.value ?? ''}`)

/** 上下文描述: 账号 username @ 主机 IP — 拉不到就静默 (列表页本身也能看出在哪台机器).
 * V13.5.1: 服务部署目录入口也要显示身份 —— "我在用哪个账号看文件"对所有入口同等重要,
 * 不能只在 HOST 入口显示 (此前部署目录入口只显示"已锁定", 用户不知道自己是哪个身份).
 */
const accountInfo = ref<{ username: string; ip: string } | null>(null)
const contextSubtitle = computed(() => {
  if (!hasContext.value) return '浏览远端主机上的文件：预览、编辑、上传下载、改权限'
  const who = accountInfo.value
    ? `以 SSH 账号 ${accountInfo.value.username} @ ${accountInfo.value.ip} 的身份浏览`
    : undefined
  if (scope.value === 'PROCESS_DEPLOY') {
    return who ? `${who}服务的部署目录（已锁定，不可越界）` : '浏览服务的部署目录（已锁定，不可越界）'
  }
  return who
})

onMounted(async () => {
  if (!accountId.value) return
  try {
    const account = await getAccount(accountId.value)
    accountInfo.value = { username: account.username, ip: account.ip }
  } catch {
    // 上下文描述是锦上添花, 失败不影响功能
  }
})

function onPathChange(path: string) {
  router.replace({ query: { ...route.query, path } })
}

function onScopeChange(next: ScopeKind) {
  // scopeId 只在入口 query 上有一次, 切到 HOST 被删后 computed 再也恢复不了
  // (PROCESS_DEPLOY 缺 scopeId 后端 30113 "必须提供 scopeId") — 进页面时记一份
  const query: Record<string, string> = { ...route.query, scope: next }
  // 旧 path 属于另一个 scope, 保留会被新入口当 initialPath 用 (HOST 路径进部署目录 → 30114 越界)
  delete query.path
  if (next === 'PROCESS_DEPLOY' && originalScopeId) query.scopeId = originalScopeId
  if (next === 'HOST') delete query.scopeId
  router.replace({ query })
}

// ============== 新建浏览 (选主机 → 选账号) ==============
const dialogVisible = ref(false)
/** 主机候选 — OPTIONS 通道 (SPEC_OPTION_CHANNEL §5.2); 投影 ip←label / hostname←subLabel */
const { items: hosts, loading: hostsLoading } = useHostOptions()
const selHostId = ref('')
const selAccountId = ref('')
const accounts = ref<AccountDetailVO[]>([])
const accountsLoading = ref(false)

async function openNewBrowse(): Promise<void> {
  if (!hosts.value.length && !hostsLoading.value) {
    ElMessage.warning('暂无可用主机，请先在主机资产中录入主机')
    return
  }
  dialogVisible.value = true
}

async function onHostChange(): Promise<void> {
  selAccountId.value = ''
  accounts.value = []
  if (!selHostId.value) return
  accountsLoading.value = true
  try {
    const r = await pageAccounts({ current: 1, size: 200 }, { hostId: selHostId.value })
    accounts.value = r.records
  } catch (e) {
    handle(e)
  } finally {
    accountsLoading.value = false
  }
}

function confirmNewBrowse(): void {
  if (!selHostId.value || !selAccountId.value) return
  dialogVisible.value = false
  router.push({
    path: '/files',
    query: { hostId: selHostId.value, accountId: selAccountId.value, scope: 'HOST' }
  })
}
</script>

<style scoped>
.fm-empty {
  padding: 48px 0;
}

.dialog-hint {
  margin-bottom: 14px;
}
</style>

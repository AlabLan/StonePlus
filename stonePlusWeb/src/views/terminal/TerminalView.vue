<template>
  <PageHeader
    title="远程终端"
    subtitle="同时接入多台主机的命令行终端，标签页随时切换"
  >
    <template #actions>
      <el-button
        v-if="canOpenTerminal"
        type="primary"
        :icon="Plus"
        :loading="hostsLoading && !hosts.length"
        :disabled="terminalEnabled === false"
        @click="openNewSession"
      >
        新建会话
      </el-button>
    </template>
  </PageHeader>

  <!-- 硬开关关闭: 全屏覆盖层 — 任何 tabs 都不展示, 引导用户回工作台 -->
  <div
    v-if="terminalEnabled === false"
    class="page-body terminal-disabled"
  >
    <el-result
      icon="info"
      title="远程终端功能暂未启用"
      sub-title="此功能当前已关闭。需要使用请联系系统管理员, 由管理员评估后开启。"
    >
      <template #extra>
        <el-button
          type="primary"
          @click="goWorkbench"
        >
          返回工作台
        </el-button>
      </template>
    </el-result>
  </div>

  <!-- 硬开关开启 (拉取中或已开): 原有正常空态 / 多 tab 内容 -->
  <template v-else>
    <!-- 无会话: 空态引导 -->
    <div
      v-if="tabs.length === 0"
      class="page-body terminal-empty"
    >
      <EmptyState description="还没有打开的终端会话">
        <el-button
          v-if="canOpenTerminal"
          type="primary"
          :icon="Plus"
          @click="openNewSession"
        >
          新建会话
        </el-button>
      </EmptyState>
    </div>

    <!-- 会话标签页 -->
    <div
      v-else
      class="terminal-card"
    >
      <el-tabs
        v-model="activeKey"
        type="card"
        closable
        class="terminal-tabs"
        @tab-remove="removeTab"
      >
        <el-tab-pane
          v-for="t in tabs"
          :key="t.key"
          :name="t.key"
          :closable="true"
        >
          <template #label>
            <span
              class="tab-label"
              :title="`${t.title} · ${tabStateText(t.phase)}`"
            >
              <span
                class="tab-dot"
                :class="`is-${t.phase}`"
              />
              {{ t.title }}
            </span>
          </template>
          <!-- 切标签由 el-tabs 自管显示/隐藏 (pane 不卸载): 后台会话保持连接 -->
          <TerminalPane
            :host-id="t.hostId"
            :account-id="t.accountId"
            :cwd="t.cwd"
            :from="t.from"
            :from-title="t.fromTitle"
            @phase-change="(p) => onPanePhase(t, p)"
          />
        </el-tab-pane>
      </el-tabs>
    </div>

    <!-- 新建会话: 先选主机 → 再选该主机账号 -->
    <el-dialog
      v-model="dialogVisible"
      title="新建终端会话"
      width="480px"
      :close-on-click-modal="false"
    >
      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="dialog-hint"
      >
        同一台主机的同一账号可以同时开多个标签, 互不影响.
        <template v-if="maxSessionsPerUser != null">
          每个登录用户最多同时开 <strong>{{ maxSessionsPerUser }}</strong> 个终端会话 (跨主机累计), 想再开就先关掉几个闲置的.
        </template>
        <template v-else>
          终端会话数受服务端上限限制 (跨主机累计), 想再开就先关掉几个闲置的.
        </template>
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
            placeholder="选择要接入的主机"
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
          @click="confirmNewSession"
        >
          打开终端
        </el-button>
      </template>
    </el-dialog>
  </template>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import TerminalPane from './TerminalPane.vue'
import { pageAccounts, getAccount, type AccountDetailVO } from '@/api/account'
import { useHostOptions } from '@/composables/useOptions'
import { getSystemFeatures } from '@/api/system'
import { useAuthStore } from '@/stores/auth'
import { useErrorHandler } from '@/composables/useErrorHandler'

/** 会话展示阶段 (与 TerminalPane 内部 Phase 字面量一致) */
type TabPhase = 'idle' | 'connecting' | 'open' | 'closed' | 'failed'

interface TerminalTab {
  key: number
  hostId: string
  accountId: string
  /** 标签标题 "ip · 用户名" (打开前已解析) */
  title: string
  phase: TabPhase
  /** 新会话初始工作目录 (服务详情页"终端"按钮带入部署目录); 空 = 不注入 */
  cwd?: string
  /** 来源页回程路径 (站内绝对路径), pane 据此显示"返回"按钮 */
  from?: string
  /** 返回按钮文案后缀 (「服务详情」→ 返回服务详情) */
  fromTitle?: string
}

const route = useRoute()
const auth = useAuthStore()
const { handle } = useErrorHandler()

const canOpenTerminal = computed(() => auth.hasPermission('terminal:use'))

/**
 * 单用户并发终端会话上限 — 由后端 {@code GET /system/features} 的 terminalMaxSessionsPerUser 下发
 * (= {@code stone-plus.terminal.limits.max-sessions-per-user}, application.yml 现配 10).
 * <p>
 * 口径: 同一登录用户<b>跨所有主机累计</b>的活跃会话数上限, <b>不是</b>按"主机+SSH账号"分组计数
 * (后端 {@code ShellSessionManager} 按 userId 统计) — 文案必须与之一致, 不能写成"每个账号 N 个".
 * <p>
 * null = 探测端点不可用 / 后端未带该字段 → 不展示具体数字, 由后端 WS 建连时的硬校验兜底.
 */
const maxSessionsPerUser = ref<number | null>(null)

/**
 * WebShell 硬开关状态 — onMounted 异步拉, 默认 null (拉取中) → 拉到后设 true/false.
 * <p>
 * 关闭时 (后端 stone-plus.terminal.enabled=false): 顶部显示全屏"功能暂未启用"覆盖层,
 * "新建会话"按钮置灰 + 提示, URL query 预开弹 ElMessage.warning 后不开 tab.
 * <p>
 * 状态生命周期:
 * <ul>
 *   <li>{@code null} — 拉取中, 暂不渲染覆盖层, 不阻塞用户操作 (避免探测延迟时的闪烁)</li>
 *   <li>{@code true} — 功能可用, 正常显示</li>
 *   <li>{@code false} — 功能关闭, 全屏覆盖层 + 按钮 disable + 路由 query 守卫生效</li>
 * </ul>
 */
const terminalEnabled = ref<boolean | null>(null)
const router = useRouter()

onMounted(async () => {
  const features = await getSystemFeatures()
  terminalEnabled.value = features.terminalEnabled
  maxSessionsPerUser.value = features.terminalMaxSessionsPerUser ?? null
})

// ============== 会话标签管理 ==============
const tabs = ref<TerminalTab[]>([])
const activeKey = ref<number>(0)
let nextKey = 1
/** 已消费过的 URL query 目标 — 防 watch 重复开同一会话 */
let consumedQueryTarget = ''

/** 同 (hostId, accountId) 的标签数 — 用于标题加序号 */
function sameTargetCount(hostId: string, accountId: string): number {
  return tabs.value.filter(t => t.hostId === hostId && t.accountId === accountId).length
}

/**
 * 构造标签标题: 同目标首个用 baseTitle, 第 N+1 个起加 " (N+1)".
 * <p>
 * 例: 第一个 = {@code 203.0.113.10 · appuser}, 第二个 = {@code 203.0.113.10 · appuser (2)}.
 * 不在删除后重排, 序号会"跳" — 但用户只关心目标 (ip + user) 不关心序号, 跳号不影响理解.
 */
function buildTabTitle(hostId: string, accountId: string, baseTitle: string): string {
  const n = sameTargetCount(hostId, accountId)
  return n === 0 ? baseTitle : `${baseTitle} (${n + 1})`
}

/**
 * 始终开新标签 — 同 (hostId, accountId) 支持并行多开.
 * <p>
 * 场景: 一个标签跑 tail -f 看实时日志, 另一个同目标标签执行 grep / awk / curl 排查,
 * 共享同一台主机的同一账号但维持各自独立的 SSH 长连接.
 * <p>
 * 后端单用户并发上限 ({@code stone-plus.terminal.limits.max-sessions-per-user}, application.yml 现配 10)
 * 仍然生效 — 超出时 WS 建连会在 error 帧返回业务异常, 由 pane 的 onError 展示.
 */
function openTab(
  hostId: string,
  accountId: string,
  baseTitle: string,
  opts: { cwd?: string; from?: string; fromTitle?: string } = {}
): boolean {
  const title = buildTabTitle(hostId, accountId, baseTitle)
  const tab: TerminalTab = { key: nextKey++, hostId, accountId, title, phase: 'idle', ...opts }
  tabs.value.push(tab)
  activeKey.value = tab.key
  return true
}

function onPanePhase(tab: TerminalTab, phase: TabPhase): void {
  tab.phase = phase
}

function removeTab(name: string | number): void {
  const key = Number(name)
  const index = tabs.value.findIndex((t) => t.key === key)
  if (index < 0) return
  const wasActive = activeKey.value === key
  tabs.value.splice(index, 1)
  if (wasActive) {
    // 激活相邻标签 (优先左边, 全关则空态)
    const next = tabs.value[Math.min(index, tabs.value.length - 1)]
    activeKey.value = next ? next.key : 0
  }
}

function tabStateText(phase: TabPhase): string {
  switch (phase) {
    case 'connecting':
      return '正在连接'
    case 'open':
      return '已连接'
    case 'closed':
      return '已断开'
    case 'failed':
      return '连接失败'
    default:
      return '未连接'
  }
}

// ============== 新建会话 (选主机 → 选账号) ==============
const dialogVisible = ref(false)
/** 主机候选 — OPTIONS 通道 (SPEC_OPTION_CHANNEL §5.2); 投影 ip←label / hostname←subLabel */
const { items: hosts, loading: hostsLoading } = useHostOptions()
const selHostId = ref('')
const selAccountId = ref('')
const accounts = ref<AccountDetailVO[]>([])
const accountsLoading = ref(false)

const selHost = computed(() => hosts.value.find((h) => h.id === selHostId.value) ?? null)
const selAccount = computed(() => accounts.value.find((a) => a.id === selAccountId.value) ?? null)

async function openNewSession(): Promise<void> {
  // 硬开关关闭 — 不开 dialog, 直接弹提示; 让用户知道是后端关了功能, 不是他自己的问题
  if (terminalEnabled.value === false) {
    ElMessage.warning('远程终端功能暂未启用, 请联系系统管理员处理')
    return
  }
  if (!hosts.value.length && !hostsLoading.value) {
    ElMessage.warning('暂无可用主机，请先在主机资产中录入主机')
    return
  }
  dialogVisible.value = true
}

/** "返回工作台" — 失败覆盖层 / 临时阻塞用 */
function goWorkbench(): void {
  router.push('/')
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

async function confirmNewSession(): Promise<void> {
  // 兜底: 用户在 dialog 打开期间 /system/features 状态变化 (极端), 关功能时不开 tab
  if (terminalEnabled.value === false) {
    dialogVisible.value = false
    ElMessage.warning('远程终端功能暂未启用, 请联系系统管理员处理')
    return
  }
  if (!selHost.value || !selAccount.value) return
  // 客户端预检 — 后端是硬校验 (ShellSessionManager 按 userId 统计活跃会话数).
  // 这里只按"本页已开的标签数"提前拦截, 跨设备/多标签页场景以后端报错为准.
  if (maxSessionsPerUser.value != null && tabs.value.length >= maxSessionsPerUser.value) {
    ElMessage.warning(
      `您当前已开 ${tabs.value.length} 个终端会话, 达到上限 ${maxSessionsPerUser.value} 个, 请先关闭闲置会话`
    )
    return
  }
  dialogVisible.value = false
  openTab(selHost.value.id, selAccount.value.id, `${selHost.value.label} · ${selAccount.value.username}`)
}

// ============== URL query 预开 (从主机详情 / 账号清单 / 账号详情 / 服务详情跳入) ==============
const queryHostId = computed(() => (typeof route.query.hostId === 'string' ? route.query.hostId : ''))
const queryAccountId = computed(() => (typeof route.query.accountId === 'string' ? route.query.accountId : ''))
/** 初始工作目录 — 服务详情页"终端"按钮带入部署目录 (encodeURIComponent 编码, 路由自动解码) */
const queryCwd = computed(() => (typeof route.query.cwd === 'string' ? route.query.cwd : ''))
/** 来源页回程路径 (键名 fromPath — query.from 保留给 taskFromTargets 来源枚举, 避免双语义) — 只认站内绝对路径 */
const queryFrom = computed(() => {
  const v = typeof route.query.fromPath === 'string' ? route.query.fromPath : ''
  return v.startsWith('/') ? v : ''
})
const queryFromTitle = computed(() => (typeof route.query.fromTitle === 'string' ? route.query.fromTitle : ''))

watch(
  [queryHostId, queryAccountId, queryCwd, queryFrom, queryFromTitle],
  async ([hostId, accountId, cwd, from, fromTitle]) => {
    if (!hostId || !accountId || !canOpenTerminal.value) return
    // 硬开关关闭 → URL 预开 (例如从主机详情点"远程终端") 不开 tab, 弹一次提示;
    // 也清掉 query 避免用户路由不变反复触发 watch
    if (terminalEnabled.value === false) {
      ElMessage.warning('远程终端功能暂未启用, 请联系系统管理员处理')
      router.replace({ path: '/terminal', query: {} })
      return
    }
    // 同一对 query 目标只触发一次开标签 — 之后同目标的并行多开由用户在页面上点"新建会话".
    // 目标键纳入 cwd/from: 同机同账号、不同部署目录 (服务 A vs 服务 B) 视为不同目标, 各开各的标签
    const target = `${hostId}:${accountId}:${cwd}:${from}`
    if (target === consumedQueryTarget) return
    consumedQueryTarget = target

    // 标题 "ip · 用户名" 尽力解析; 失败 (如账号已删) 仍打开让后端给出明确原因
    let title = `${hostId}`
    try {
      const acc = await getAccount(accountId)
      title = `${acc.ip ?? hostId} · ${acc.username}`
    } catch (e) {
      handle(e, { silent: true })
    }
    openTab(hostId, accountId, title, {
      cwd: cwd || undefined,
      from: from || undefined,
      fromTitle: fromTitle || undefined
    })
  },
  { immediate: true }
)
</script>

<style scoped>
.terminal-card {
  margin: var(--sp-space-2) var(--sp-space-4) var(--sp-space-4);
  overflow: hidden;
  height: calc(100vh - 56px - 118px);
  min-height: 380px;
  background: #0d1117;
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-lg);
  box-shadow: var(--sp-shadow-sm, none);
}

/* el-tabs 撑满卡片: header 固定, content 占剩余并让 pane 100% 高 */
.terminal-tabs {
  display: flex;
  flex-direction: column;
  height: 100%;
  padding: 0;
}

.terminal-tabs :deep(.el-tabs__header) {
  flex-shrink: 0;
  margin: 0;
  padding: 6px 8px 0;
  background: #161b22;
  border-bottom: 1px solid rgba(255, 255, 255, 0.06);
}

.terminal-tabs :deep(.el-tabs__nav) {
  border: 0;
}

.terminal-tabs :deep(.el-tabs__item) {
  height: 30px;
  line-height: 30px;
  color: #8b949e;
  background: transparent;
  border: 0;
  border-radius: 6px 6px 0 0;
}

.terminal-tabs :deep(.el-tabs__item.is-active) {
  color: #e6edf3;
  background: #0d1117;
}

.terminal-tabs :deep(.el-tabs__content) {
  flex: 1;
  min-height: 0;
  overflow: hidden;
}

.terminal-tabs :deep(.el-tab-pane) {
  height: 100%;
}

/* 深色背景下关闭图标可见 */
.terminal-tabs :deep(.el-tabs__item .el-icon) {
  color: #8b949e;
}

.terminal-tabs :deep(.el-tabs__item.is-active .el-icon) {
  color: #e6edf3;
}

/* 标签标题: 状态点 + 文案 */
.tab-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 220px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tab-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  flex-shrink: 0;
  background: #6e7681;
}

.tab-dot.is-connecting {
  background: #d29922;
  animation: dot-pulse 1.2s ease-in-out infinite;
}

.tab-dot.is-open {
  background: #3fb950;
}

.tab-dot.is-failed {
  background: #f85149;
}

@keyframes dot-pulse {
  0%,
  100% {
    opacity: 1;
  }
  50% {
    opacity: 0.35;
  }
}

.terminal-empty {
  display: flex;
  justify-content: center;
  min-height: 50vh;
}

/* 硬开关关闭时的全屏覆盖层 — 居中 + 占满主区, 让用户一眼明白"功能被关" */
.terminal-disabled {
  display: flex;
  justify-content: center;
  align-items: center;
  min-height: 60vh;
  padding: var(--sp-space-4, 16px);
}

/* dialog 顶部说明 — 跟表单之间留 12px, 不挤压布局 */
.dialog-hint {
  margin-bottom: var(--sp-space-3, 12px);
  font-size: 12px;
  line-height: 1.6;
}
</style>

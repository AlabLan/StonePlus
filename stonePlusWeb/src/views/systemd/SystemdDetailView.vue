<template>
  <div v-loading="loading">
    <PageHeader :title="detail?.unitName ?? 'systemd 服务详情'">
      <template #subtitle>
        <span class="subtitle-line">
          <StatusTag
            :value="detail?.serviceState"
            :meta-map="SYSTEMD_SERVICE_STATE_META"
          />
          <span
            v-if="detail?.lastChangeCode"
            class="subtitle-change"
          >
            {{ SYSTEMD_CHANGE_CODE_META[detail.lastChangeCode as SystemdChangeCode]?.label ?? detail.lastChangeCode }}
          </span>
        </span>
      </template>
      <template #actions>
        <template v-if="detail">
          <el-button
            :icon="Edit"
            @click="openEdit"
          >
            编辑
          </el-button>
          <!-- 探活始终可用: UNKNOWN/UNTRACKED 态下它是唯一操作, 是确认"服务装好没有 / unit 回来了没有"的手段 -->
          <el-button
            :icon="Refresh"
            :loading="probing"
            @click="doProbe"
          >
            探活
          </el-button>
          <el-button
            v-if="canStart"
            type="primary"
            :icon="VideoPlay"
            :loading="acting"
            @click="act('start')"
          >
            启动
          </el-button>
          <el-button
            v-if="detail.serviceState === 'RUNNING'"
            :icon="VideoPause"
            :loading="acting"
            @click="act('stop')"
          >
            停止
          </el-button>
          <el-button
            v-if="canRestart"
            :icon="RefreshRight"
            :loading="acting"
            @click="act('restart')"
          >
            重启
          </el-button>
          <el-button
            :icon="Delete"
            @click="doDelete"
          >
            删除
          </el-button>
        </template>
      </template>
    </PageHeader>

    <div class="page-body">
      <!-- 同步失败告警: lastSyncSuccess=false 与 serviceState 正交 — 业务态可能已过期, 别把过期状态当真相 -->
      <el-alert
        v-if="detail?.lastSyncSuccess === false"
        type="warning"
        :closable="false"
        show-icon
        class="sync-alert"
      >
        <template #title>
          状态可能已过期 — 上次同步失败：{{ detail.lastSyncError ?? '未知原因' }}
          （状态保持同步前的值，可点「探活」刷新）
        </template>
      </el-alert>

      <!-- 引导卡: 状态解释 + 唯一可用操作探活前置 (UNKNOWN / UNTRACKED / AUTO_RESTARTING) -->
      <div
        v-if="detail && (detail.serviceState === 'UNKNOWN'
          || detail.serviceState === 'UNTRACKED'
          || detail.serviceState === 'AUTO_RESTARTING')"
        class="state-guide"
        :class="detail.serviceState === 'UNTRACKED' ? 'state-guide--untracked'
          : detail.serviceState === 'AUTO_RESTARTING' ? 'state-guide--auto-restart' : ''"
      >
        <div class="state-guide__icon">
          <el-icon>
            <Warning />
          </el-icon>
        </div>
        <div class="state-guide__body">
          <!-- UNKNOWN: 服务未安装 / 从未同步成功 -->
          <template v-if="detail.serviceState === 'UNKNOWN'">
            <div class="state-guide__title">
              {{ detail.entryMode === 'TO_INSTALL' ? '服务尚未安装，等待探活确认' : '从未同步成功，状态未知' }}
            </div>
            <div class="state-guide__desc">
              <template v-if="detail.entryMode === 'TO_INSTALL'">
                该服务是「先录入后安装」——请先在主机上安装并启动 unit，然后点「探活」刷新真实状态。
                未探测状态下不可启停重启。
              </template>
              <template v-else>
                纳管记录已建立，但从未成功同步过远端状态（或首次同步失败）。请点「探活」确认服务是否已就绪。
              </template>
            </div>
          </template>
          <!-- UNTRACKED: 远端 unit 不存在 -->
          <template v-else-if="detail.serviceState === 'UNTRACKED'">
            <div class="state-guide__title">
              追踪丢失：远端 unit 不存在或已被屏蔽
            </div>
            <div class="state-guide__desc">
              systemctl 探测成功，但 unit 的 LoadState 为 not-found / masked — 服务可能已被删除或改名。
              该状态下启停必然失败，仅可探活确认「unit 回来了没有」；确认已删除请删除纳管记录。
            </div>
          </template>
          <!-- AUTO_RESTARTING: 崩溃自动重启循环 -->
          <template v-else>
            <div class="state-guide__title">
              服务反复崩溃，正在被 systemd 不断拉起
            </div>
            <div class="state-guide__desc">
              这是一个异常状态：服务进程一启动就崩溃（可能配置了 Restart=always 导致一直重试），systemd 正在不停地重启它，这个循环不会自己恢复。
              启停/重启都无法打断循环，请到主机上查看服务日志（journalctl -u {{ detail.unitName }}）定位崩溃原因；
              修复后点「探活」刷新。
            </div>
          </template>
        </div>
        <div class="state-guide__action">
          <el-button
            type="primary"
            :icon="Refresh"
            :loading="probing"
            @click="doProbe"
          >
            探活确认
          </el-button>
        </div>
      </div>

      <!-- 基本信息 -->
      <el-card
        v-if="detail"
        shadow="never"
        class="detail-card"
      >
        <template #header>
          <span class="card-title">基本信息</span>
        </template>
        <el-descriptions
          :column="2"
          border
        >
          <el-descriptions-item label="unit 名">
            <code>{{ detail.unitName }}</code>
          </el-descriptions-item>
          <el-descriptions-item label="当前状态">
            <StatusTag
              :value="detail.serviceState"
              :meta-map="SYSTEMD_SERVICE_STATE_META"
            />
          </el-descriptions-item>
          <el-descriptions-item label="部署主机">
            <!-- hostIp 由后端 VO 直带 (2026-11-13); miss = 归属主机已删, 不再裸渲染 hostId -->
            <span v-if="detail.hostIp">{{ detail.hostIp }}</span>
            <el-tooltip
              v-else
              :content="`主机记录 ${detail.hostId}`"
              placement="top"
            >
              <span class="muted">未知主机</span>
            </el-tooltip>
          </el-descriptions-item>
          <el-descriptions-item label="执行账号">
            <span v-if="detail.username">{{ detail.username }}</span>
            <el-tooltip
              v-else
              :content="`账号记录 ${detail.accountId}`"
              placement="top"
            >
              <span class="muted">未知账号</span>
            </el-tooltip>
          </el-descriptions-item>
          <el-descriptions-item label="入口模式">
            <StatusTag
              :value="detail.entryMode"
              :meta-map="SYSTEMD_ENTRY_MODE_META"
            />
          </el-descriptions-item>
          <el-descriptions-item label="MainPID">
            <span v-if="detail.mainPid">{{ detail.mainPid }}</span>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
          <el-descriptions-item
            label="描述"
            :span="2"
          >
            <TerminalText
              :text="detail.description"
              title="服务描述"
              wrap
            />
          </el-descriptions-item>
        </el-descriptions>
      </el-card>

      <!-- systemctl 快照 (权威状态原值) -->
      <el-card
        v-if="detail && hasSnapshot(detail)"
        shadow="never"
        class="detail-card"
      >
        <template #header>
          <span class="card-title">systemctl 快照</span>
          <span class="card-subtitle">最近一次查询拿到的原始状态（仅作展示，操作可用性以当前状态为准）</span>
        </template>
        <el-descriptions
          :column="2"
          border
        >
          <el-descriptions-item label="加载状态">
            <el-tag
              size="small"
              :type="loadStateTagType(detail.loadState)"
            >
              {{ loadStateLabel(detail.loadState) }}
            </el-tag>
            <span
              v-if="detail.loadState"
              class="snapshot-raw"
            >{{ detail.loadState }}</span>
            <span
              v-if="detail.loadState === 'not-found' || detail.loadState === 'masked'"
              class="loadstate-warn"
            >unit 不可管理 — 远端不存在或已屏蔽</span>
          </el-descriptions-item>
          <el-descriptions-item label="运行状态">
            <span v-if="detail.subState">
              {{ subStateLabel(detail.subState) }}
              <span class="snapshot-raw">{{ detail.subState }}</span>
            </span>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
          <el-descriptions-item label="开机自启">
            <template v-if="detail.unitFileState">
              <el-tooltip
                :content="unitFileStateHint(detail.unitFileState)"
                placement="top"
              >
                <el-tag
                  size="small"
                  :type="unitFileStateTagType(detail.unitFileState)"
                >
                  {{ unitFileStateLabel(detail.unitFileState) }}
                </el-tag>
              </el-tooltip>
              <span class="snapshot-raw">{{ detail.unitFileState }}</span>
            </template>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
          <el-descriptions-item label="最近同步">
            <template v-if="detail.lastSyncAt">
              <span :class="{ 'sync-failed-text': detail.lastSyncSuccess === false }">
                <TimeDisplay :iso="detail.lastSyncAt" />
              </span>
              <span
                v-if="detail.lastSyncSuccess === false"
                class="muted"
              >（失败）</span>
              <span
                v-else-if="detail.lastSyncSuccess === true"
                class="muted"
              >（成功）</span>
            </template>
            <span
              v-else
              class="muted"
            >从未同步</span>
          </el-descriptions-item>
        </el-descriptions>
      </el-card>

      <!-- 最近变更 -->
      <el-card
        v-if="detail?.lastChangeCode || detail?.lastChangeMessage"
        shadow="never"
        class="detail-card"
      >
        <template #header>
          <span class="card-title">最近变更</span>
        </template>
        <el-descriptions
          :column="1"
          border
        >
          <el-descriptions-item label="变更原因">
            <template v-if="detail.lastChangeCode">
              <StatusTag
                :value="detail.lastChangeCode"
                :meta-map="SYSTEMD_CHANGE_CODE_META"
              />
            </template>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
          <el-descriptions-item label="变更详情">
            {{ detail.lastChangeMessage ?? '-' }}
          </el-descriptions-item>
        </el-descriptions>
      </el-card>
    </div>

    <!-- 编辑对话框 (白名单: accountId / unitName + 标签 1:n 全量替换) -->
    <el-dialog
      v-model="editVisible"
      title="编辑纳管配置"
      width="640px"
      destroy-on-close
    >
      <el-form
        ref="editFormRef"
        :model="editForm"
        :rules="editRules"
        label-width="110px"
      >
        <el-form-item label="执行账号">
          <el-select
            v-model="editForm.accountId"
            filterable
            placeholder="选择 SSH 执行账号 (需同主机)"
            style="width: 100%"
          >
            <el-option
              v-for="a in hostAccounts"
              :key="a.id"
              :value="a.id as string"
              :label="`${a.username} (${a.accountType})`"
            >
              <span class="option-label">
                {{ a.username }}
                <el-tag
                  size="small"
                  :type="a.accountType === 'NORMAL' ? 'info' : 'primary'"
                >
                  {{ a.accountType }}
                </el-tag>
              </span>
            </el-option>
          </el-select>
          <div class="form-tip">
            启停重启需 ROOT / Sudo 账号；普通账号仅可探活
          </div>
        </el-form-item>
        <el-form-item
          label="unit 名"
          prop="unitName"
        >
          <el-input
            v-model="editForm.unitName"
            maxlength="255"
          />
          <div
            v-if="unitNameChanged"
            class="form-tip form-tip--warn"
          >
            已修改 unit 名 — 快照字段（状态）仍指向旧 unit，保存后请重新「探活」刷新
          </div>
        </el-form-item>
        <el-form-item label="服务标签">
          <el-select
            v-model="editForm.labelIds"
            multiple
            filterable
            clearable
            placeholder="选择服务标签 (可多选)"
            style="width: 100%"
          >
            <el-option
              v-for="l in labels"
              :key="l.id"
              :label="l.labelName"
              :value="l.id"
            >
              <span class="option-label">
                <span
                  class="option-dot"
                  :style="{ background: l.color }"
                />{{ l.labelName }}
              </span>
            </el-option>
          </el-select>
          <div class="form-tip">
            标签 1:n 绑定，保存时全量替换（与「通用服务」共用同一套服务标签）
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">
          取消
        </el-button>
        <el-button
          type="primary"
          :loading="savingEdit"
          @click="saveEdit"
        >
          保存
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  Delete,
  Edit,
  VideoPlay,
  VideoPause,
  RefreshRight,
  Refresh,
  Warning
} from '@element-plus/icons-vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import TerminalText from '@/components/business/TerminalText.vue'
import {
  getSystemd,
  updateSystemd,
  updateSystemdLabels,
  deleteSystemd,
  startSystemd,
  stopSystemd,
  restartSystemd,
  statusSyncSystemd,
  type SystemdServiceVO
} from '@/api/systemd'
import { useAccountOptions, useProcessLabelOptions } from '@/composables/useOptions'
import {
  SYSTEMD_SERVICE_STATE_META,
  SYSTEMD_ENTRY_MODE_META,
  SYSTEMD_CHANGE_CODE_META,
  UNIT_FILE_STATE_META,
  UNIT_FILE_STATE_UNKNOWN_LABEL,
  unitFileStateHint,
  type SystemdServiceState,
  type SystemdChangeCode
} from '@/constants/enums'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { isCancelError } from '@/utils/errors'
import { confirmDeleteWithKeyword } from '@/utils/deleteConfirm'
import { confirmSystemdAction, systemdProbeToast } from '@/utils/systemdActionConfirm'

const route = useRoute()
const router = useRouter()
const { handle } = useErrorHandler()

const id = route.params.id as string
const loading = ref(false)
const detail = ref<SystemdServiceVO | null>(null)
const acting = ref(false)
const probing = ref(false)

/**
 * 编辑弹窗账号候选 (仅同 host, editHostId 变化自动重查) — OPTIONS 通道投影:
 * username←label / ip←subLabel / accountType←attrs.accountType
 * hostId 收窄后候选集小, 不受全量字典 CAP 截断影响
 */
const editHostId = ref<string | undefined>(undefined)
const { items: hostAccountItems } = useAccountOptions(editHostId)
const hostAccounts = computed(() =>
  hostAccountItems.value.map((a) => ({
    id: a.id,
    username: a.label,
    ip: a.subLabel ?? '',
    accountType: a.attrs.accountType ?? ''
  }))
)
/** 服务标签候选 — OPTIONS 通道投影 (labelName←label / color←attrs.color) */
const { items: processLabelItems } = useProcessLabelOptions()
const labels = computed(() =>
  processLabelItems.value.map((l) => ({ id: l.id, labelName: l.label, color: l.attrs.color ?? undefined }))
)

/** unitFileState 中文 label (enabled=开机自启 / disabled=未自启 / masked=已屏蔽 / static=静态) */
function unitFileStateLabel(s: string): string {
  return UNIT_FILE_STATE_META[s]?.label ?? UNIT_FILE_STATE_UNKNOWN_LABEL
}

/** unitFileState → tag 颜色 (enabled=开机自启 / disabled=未自启 / masked=屏蔽 / static=静态) */
function unitFileStateTagType(s: string): 'success' | 'info' | 'danger' | 'warning' {
  return (UNIT_FILE_STATE_META[s]?.tagType ?? 'info') as 'success' | 'info' | 'danger' | 'warning'
}

/** LoadState → tag 颜色: not-found/masked=危险 (不可管理), error/bad-setting=警告, loaded=正常 */
function loadStateTagType(s: string | null): 'danger' | 'warning' | 'success' | 'info' {
  if (s === 'not-found' || s === 'masked') return 'danger'
  if (s === 'loaded') return 'success'
  if (s === 'error' || s === 'bad-setting') return 'warning'
  return 'info'
}

/** LoadState 中文 label */
function loadStateLabel(s: string | null): string {
  const map: Record<string, string> = {
    loaded: '已加载',
    'not-found': '不存在',
    masked: '已屏蔽',
    error: '错误',
    'bad-setting': '配置错误'
  }
  return s ? (map[s] ?? s) : '-'
}

/** SubState 中文 label (systemctl 运行子状态) */
function subStateLabel(s: string): string {
  const map: Record<string, string> = {
    running: '运行中',
    dead: '已停止',
    failed: '失败',
    activating: '启动中',
    deactivating: '停止中',
    reloading: '重载中',
    exited: '已退出',
    'auto-restart': '自动重启中'
  }
  return map[s] ?? s
}

function hasSnapshot(d: SystemdServiceVO): boolean {
  return !!(d.loadState || d.unitFileState || d.subState || d.mainPid || d.description)
}

/** actionable 语义 (后端 SystemdServiceState.actionable): UNKNOWN/UNTRACKED/AUTO_RESTARTING 仅可探活
 * (AUTO_RESTARTING 为自动重启循环, 启停/重启均无意义 — 重启无法打断 systemd 反复拉起) */
function isActionable(s?: SystemdServiceState): boolean {
  return s === 'RUNNING' || s === 'STOPPED' || s === 'FAILED' || s === 'TRANSIENT'
}

const canStart = computed(() => {
  const s = detail.value?.serviceState
  return s === 'STOPPED' || s === 'FAILED'
})
const canRestart = computed(() => {
  // TRANSIENT 后端放行 (重启正是收敛瞬态的手段); 不重复判断 unmanageable — 后端门禁会明确报错
  return isActionable(detail.value?.serviceState)
})

async function reload() {
  loading.value = true
  try {
    detail.value = await getSystemd(id)
  } catch (e) {
    handle(e)
  } finally {
    loading.value = false
  }
}

// ============== 变更操作 (异步 task) ==============

type SystemdAction = 'start' | 'stop' | 'restart'

async function act(action: SystemdAction) {
  if (!detail.value) return
  const d = detail.value
  acting.value = true
  try {
    if (action === 'start') {
      // 变更确认 — 与列表页共用同一确认层 (文案/弹窗类型一致, 2026-09-14 收敛)
      if (!await confirmSystemdAction('start', d)) return
      const r = await startSystemd(id)
      ElMessage.success(`已提交启动任务: ${r.id}`)
      router.push(`/task/${r.id}?from=systemd&fromId=${id}`)
    } else if (action === 'stop') {
      if (!await confirmSystemdAction('stop', d)) return
      const r = await stopSystemd(id)
      ElMessage.success(`已提交停止任务: ${r.id}`)
      router.push(`/task/${r.id}?from=systemd&fromId=${id}`)
    } else {
      if (!await confirmSystemdAction('restart', d)) return
      const r = await restartSystemd(id)
      ElMessage.success(`已提交重启任务: ${r.id}`)
      router.push(`/task/${r.id}?from=systemd&fromId=${id}`)
    }
  } catch (e) {
    if (!isCancelError(e)) handle(e)
  } finally {
    acting.value = false
  }
}

/** 同步探活 — 阻塞返回最新状态; 失败也返 200 (原因在 lastSyncError 里展示) */
async function doProbe() {
  if (!detail.value) return
  probing.value = true
  try {
    const r = await statusSyncSystemd(id)
    const stateLabel = SYSTEMD_SERVICE_STATE_META[r.serviceState]?.label ?? r.serviceState
    // toast 类型/文案由共享层判定 (与列表页同源) — 失败走 warning
    ElMessage(systemdProbeToast({
      stateLabel,
      lastSyncSuccess: r.lastSyncSuccess,
      lastSyncError: r.lastSyncError
    }))
    reload()
  } catch (e) {
    handle(e)
  } finally {
    probing.value = false
  }
}

async function doDelete() {
  if (!detail.value) return
  const running = detail.value.serviceState === 'RUNNING'
  // v4: 任何状态可删除 — GitHub 式输入「删除」确认; RUNNING 时说明 unit 不会被停止 (systemd 托管)
  const ok = await confirmDeleteWithKeyword({
    title: running ? '强制删除纳管' : '删除纳管',
    message: `删除纳管 ${detail.value.unitName} 后无法恢复，平台将不再管理该服务。`
      + (running ? 'unit 当前仍在运行（由 systemd 托管），删除纳管记录后 unit 不会被停止，仅平台不再管理。' : '')
  })
  if (!ok) return
  try {
    await deleteSystemd(id)
    ElMessage.success('已删除')
    router.push('/systemd/list')
  } catch (e) {
    if (!isCancelError(e)) handle(e)
  }
}

// ============== 编辑对话框 ==============

const editVisible = ref(false)
const editFormRef = ref<FormInstance>()
const savingEdit = ref(false)
const editForm = reactive<{ accountId: string; unitName: string; labelIds: string[] }>({
  accountId: '',
  unitName: '',
  labelIds: []
})

const UNIT_NAME_RE = /^[A-Za-z0-9@:_.-]+$/

const editRules: FormRules = {
  unitName: [
    { required: true, message: 'unit 名必填', trigger: 'blur' },
    {
      validator: (_rule, value: string, callback) => {
        if (!value) {
          callback()
          return
        }
        const v = value.trim()
        if (!UNIT_NAME_RE.test(v) || v.startsWith('-') || v.startsWith('.')) {
          callback(new Error('仅允许字母数字和 @ : _ . -，不以 - / . 开头'))
          return
        }
        callback()
      },
      trigger: 'blur'
    }
  ]
}

const unitNameChanged = computed(() => {
  const d = detail.value
  return !!d && editForm.unitName.trim() !== d.unitName
})

async function openEdit() {
  if (!detail.value) return
  const d = detail.value
  editForm.accountId = d.accountId ?? ''
  editForm.unitName = d.unitName
  editForm.labelIds = [...(d.labelIds ?? [])]
  editVisible.value = true
  // 账号下拉: 仅列同 host 的账号 (编辑不允许换主机) — OPTIONS 通道, editHostId 变化触发 composable 自动重查
  editHostId.value = d.hostId
}

async function saveEdit() {
  try {
    await editFormRef.value?.validate()
  } catch {
    return
  }
  savingEdit.value = true
  try {
    // 白名单: 仅 accountId / unitName; null 不改 — 只传与当前值不同的字段
    await updateSystemd(id, {
      accountId: editForm.accountId || undefined,
      unitName: editForm.unitName.trim()
    })
    // 服务标签 (1:n, 全量替换) — 独立于配置更新
    await updateSystemdLabels(id, editForm.labelIds)
    ElMessage.success(unitNameChanged.value ? '配置已更新，快照指向旧 unit，请重新探活' : '配置已更新')
    editVisible.value = false
    reload()
  } catch (e) {
    handle(e)
  } finally {
    savingEdit.value = false
  }
}

onMounted(async () => {
  // 主机/标签映射由 useOptions composable 自动拉取, 缺失时显示 id 兜底
  reload()
})
</script>

<style scoped>
.subtitle-line {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-space-2);
}

.subtitle-change {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}

.sync-alert {
  margin-bottom: var(--sp-space-4);
}

.detail-card {
  margin-bottom: var(--sp-space-4);
}

/* UNKNOWN / UNTRACKED 引导卡 — 状态解释 + 探活入口前置 */
.state-guide {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-bottom: var(--sp-space-4);
  padding: 14px 18px;
  border: 1px solid var(--sp-border);
  border-left: 4px solid var(--sp-brand-primary);
  border-radius: var(--sp-radius-md);
  background: var(--sp-surface-raised);
}

.state-guide--untracked {
  border-left-color: #E6A23C;
}

.state-guide--auto-restart {
  border-left-color: #F56C6C;
}

.state-guide__icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  width: 36px;
  height: 36px;
  border-radius: 50%;
  font-size: 18px;
  color: var(--sp-brand-primary);
  background: var(--sp-bg-brand-soft, #eef4ff);
}

.state-guide--untracked .state-guide__icon {
  color: #E6A23C;
  background: #fdf6ec;
}

.state-guide__body {
  flex: 1;
  min-width: 0;
}

.state-guide__title {
  font-weight: 600;
  font-size: 14px;
  color: var(--sp-text-primary);
}

.state-guide__desc {
  margin-top: 2px;
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-secondary);
  line-height: 1.6;
}

.state-guide__action {
  flex-shrink: 0;
}

.card-title {
  font-weight: 600;
}

.card-subtitle {
  margin-left: 10px;
  font-weight: 400;
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-muted);
}

.loadstate-warn {
  margin-left: 8px;
  color: var(--el-color-danger);
  font-size: var(--sp-font-size-sm);
}

/* 快照原值小字 — 中文 label 旁附英文原值, 运维对照 systemctl 输出方便 */
.snapshot-raw {
  margin-left: 6px;
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
  font-family: var(--sp-font-mono, ui-monospace, SFMono-Regular, Menlo, Consolas, monospace);
}

.sync-failed-text {
  color: #E6A23C;
}

.option-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.option-dot {
  display: inline-block;
  width: 10px;
  height: 10px;
  border-radius: 50%;
}

.form-tip {
  margin-top: 4px;
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}

.form-tip--warn {
  color: #E6A23C;
}

.muted {
  color: var(--sp-text-muted);
}

code {
  font-family: var(--sp-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 12px;
  background: var(--sp-bg-code, #f6f7f9);
  padding: 2px 6px;
  border-radius: 4px;
  word-break: break-all;
  white-space: pre-wrap;
}
</style>

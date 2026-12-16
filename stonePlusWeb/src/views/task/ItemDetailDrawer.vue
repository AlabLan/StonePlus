<template>
  <el-drawer
    :model-value="visible"
    title="子项详情"
    size="680px"
    :close-on-click-modal="false"
    @update:model-value="$emit('update:visible', $event)"
  >
    <div
      v-loading="loading"
      class="item-detail"
    >
      <template v-if="item">
        <!-- 通用信息 -->
        <el-descriptions
          :column="2"
          border
          size="small"
          title="执行信息"
        >
          <el-descriptions-item label="状态">
            <el-tag
              :type="statusTag.type"
              size="small"
            >
              {{ statusTag.text }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="失败分类">
            <el-tag
              v-if="item.category"
              :type="FAILURE_CATEGORY_META[item.category as FailureCategory]?.tagType ?? 'info'"
              effect="plain"
              size="small"
            >
              {{ FAILURE_CATEGORY_META[item.category as FailureCategory]?.label ?? item.category }}
            </el-tag>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
          <el-descriptions-item
            v-if="!isChangePasswordOp"
            label="开始时间"
          >
            {{ genericItem?.startedAt ? formatUtc(genericItem.startedAt, settings.timezone) : '-' }}
          </el-descriptions-item>
          <el-descriptions-item
            v-if="!isChangePasswordOp"
            label="结束时间"
          >
            {{ genericItem?.finishedAt ? formatUtc(genericItem.finishedAt, settings.timezone) : '-' }}
          </el-descriptions-item>
          <el-descriptions-item
            v-if="!isChangePasswordOp"
            label="耗时"
          >
            {{ genericItem?.elapsedMs != null ? `${genericItem.elapsedMs} ms` : '-' }}
          </el-descriptions-item>
          <el-descriptions-item
            label="目标 IP"
            :span="isChangePasswordOp ? 2 : 1"
          >
            {{ item.ip }}
          </el-descriptions-item>
          <el-descriptions-item
            v-if="detailError"
            label="错误信息"
            :span="2"
          >
            <el-text type="danger">
              {{ detailError }}
            </el-text>
          </el-descriptions-item>
        </el-descriptions>

        <!-- 账号检查类专属 -->
        <el-descriptions
          v-if="isAccountOp"
          :column="2"
          border
          size="small"
          title="账号信息"
          class="section-gap"
        >
          <el-descriptions-item label="账号 ID">
            <el-link
              v-if="(item as AccountCheckItem).accountId"
              type="primary"
              :underline="false"
              @click="goAccount((item as AccountCheckItem).accountId)"
            >
              {{ (item as AccountCheckItem).accountId }}
            </el-link>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
          <el-descriptions-item label="用户名">
            {{ (item as AccountCheckItem).username ?? '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="端口">
            {{ (item as AccountCheckItem).port ?? '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="主机 ID">
            <el-link
              v-if="(item as AccountCheckItem).hostId"
              type="primary"
              :underline="false"
              @click="goHost((item as AccountCheckItem).hostId!)"
            >
              {{ (item as AccountCheckItem).hostId }}
            </el-link>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
        </el-descriptions>

        <!-- 主机采集类专属 -->
        <el-descriptions
          v-if="!isAccountOp && !isChangePasswordOp"
          :column="2"
          border
          size="small"
          title="主机信息"
          class="section-gap"
        >
          <el-descriptions-item label="主机 ID">
            <el-link
              v-if="(item as HostCollectItem).hostId && (item as HostCollectItem).hostId !== 'unknown'"
              type="primary"
              :underline="false"
              @click="goHost((item as HostCollectItem).hostId)"
            >
              {{ (item as HostCollectItem).hostId }}
            </el-link>
            <span v-else>{{ (item as HostCollectItem).hostId ?? '-' }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="使用账号 ID">
            <el-link
              v-if="(item as HostCollectItem).usedAccountId"
              type="primary"
              :underline="false"
              @click="goAccount((item as HostCollectItem).usedAccountId!)"
            >
              {{ (item as HostCollectItem).usedAccountId }}
            </el-link>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
        </el-descriptions>

        <!-- 改密类专属: 账号信息 (与账号检查类的"账号信息"同构; 执行账号 = 实际登录主机执行 chpasswd 的特权账号) -->
        <el-descriptions
          v-if="isChangePasswordOp"
          :column="2"
          border
          size="small"
          title="账号信息"
          class="section-gap"
        >
          <el-descriptions-item label="账号 ID">
            <el-link
              v-if="(item as ChangePasswordLogVO).accountId"
              type="primary"
              :underline="false"
              @click="goAccount((item as ChangePasswordLogVO).accountId)"
            >
              {{ (item as ChangePasswordLogVO).accountId }}
            </el-link>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
          <el-descriptions-item label="用户名">
            {{ (item as ChangePasswordLogVO).username ?? '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="端口">
            {{ (item as ChangePasswordLogVO).port ?? '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="执行账号">
            <span
              v-if="(item as ChangePasswordLogVO).executorAccountId"
            ><span
              v-if="(item as ChangePasswordLogVO).executorType"
            >{{ (item as ChangePasswordLogVO).executorType }} · </span><el-link
              type="primary"
              :underline="false"
              @click="goAccount((item as ChangePasswordLogVO).executorAccountId!)"
            >{{ (item as ChangePasswordLogVO).executorAccountId }}</el-link></span>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
        </el-descriptions>

        <!-- 改密类专属: 改密信息 (来源/方式/密文同步/改密前后过期时间) -->
        <el-descriptions
          v-if="isChangePasswordOp"
          :column="2"
          border
          size="small"
          title="改密信息"
          class="section-gap"
        >
          <el-descriptions-item label="来源">
            {{ (item as ChangePasswordLogVO).source === 'HOST_SSH' ? '主机侧改密' : '库内存储密码编辑' }}
          </el-descriptions-item>
          <el-descriptions-item label="使用方式">
            {{ (item as ChangePasswordLogVO).strategy ?? '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="平台密文已同步">
            {{ (item as ChangePasswordLogVO).ciphertextSynced ? '是' : '否' }}
          </el-descriptions-item>
          <el-descriptions-item label="发起人">
            {{ (item as ChangePasswordLogVO).operator || '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="改密前过期时间">
            <span v-if="(item as ChangePasswordLogVO).beforeNeverExpire">永不过期</span>
            <span v-else-if="(item as ChangePasswordLogVO).beforeExpireTime">
              {{ formatUtc((item as ChangePasswordLogVO).beforeExpireTime!, settings.timezone) }}
            </span>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
          <el-descriptions-item label="改密后过期时间">
            <span v-if="(item as ChangePasswordLogVO).afterNeverExpire">永不过期</span>
            <span v-else-if="(item as ChangePasswordLogVO).afterExpireTime">
              {{ formatUtc((item as ChangePasswordLogVO).afterExpireTime!, settings.timezone) }}
            </span>
            <span
              v-else
              class="muted"
            >未确认</span>
          </el-descriptions-item>
        </el-descriptions>

        <!-- 改密类专属: 矛盾态警示 -->
        <el-alert
          v-if="isChangePasswordOp && (item as ChangePasswordLogVO).category === 'STATE_UNKNOWN'"
          type="warning"
          :closable="false"
          show-icon
          class="section-gap"
          title="结果未知，请人工核实"
          description="命令报告成功，但 /etc/shadow 指纹未变化。主机上可能已改（也可能没改），请人工确认该账号当前密码后再决定是否重试。"
        />

        <!-- 结果数据 (账号/主机类有 resultData; 改密类的专属信息在上方"改密信息"卡片) -->
        <div
          v-if="genericItem?.resultData"
          class="section-gap"
        >
          <div class="section-title">
            结果数据
          </div>
          <el-descriptions
            v-if="flattenedResult.length > 0"
            :column="1"
            border
            size="small"
          >
            <el-descriptions-item
              v-for="entry in flattenedResult"
              :key="entry.key"
              :label="entry.label"
            >
              {{ entry.value }}
            </el-descriptions-item>
          </el-descriptions>
          <pre
            v-else
            class="result-box"
          >{{ genericItem.resultData }}</pre>
        </div>

        <!-- 命令日志 -->
        <div class="section-gap">
          <div class="section-title">
            命令执行日志
          </div>
          <pre
            v-if="formattedLog"
            class="output-box"
          >{{ formattedLog }}</pre>
          <el-empty
            v-else
            description="无命令日志"
            :image-size="60"
          />
        </div>
      </template>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import type { AccountCheckItem, ChangePasswordLogVO, HostCollectItem } from '@/api/task'
import { getChangePasswordItem, getCheckItem, getCollectItem } from '@/api/task'
import { formatUtc } from '@/utils/datetime'
import { FAILURE_CATEGORY_META, type FailureCategory } from '@/constants/enums'
import { useSettingsStore } from '@/stores/settings'

const props = defineProps<{
  visible: boolean
  itemId: string | null
  isAccountOp: boolean
  /** 改密类 op — 读 change_password_log, 字段与账号/主机类不同但组织方式对齐 (2026-09-17) */
  isChangePasswordOp?: boolean
}>()

defineEmits<{ 'update:visible': [val: boolean] }>()

const router = useRouter()
const settings = useSettingsStore()
const loading = ref(false)
const item = ref<AccountCheckItem | HostCollectItem | ChangePasswordLogVO | null>(null)

function goHost(hostId: string) {
  router.push(`/host/detail/${hostId}`)
}

function goAccount(accountId: string) {
  router.push(`/account/detail/${accountId}`)
}

watch(() => [props.visible, props.itemId], async ([vis, id]) => {
  if (!vis || !id) {
    item.value = null
    return
  }
  loading.value = true
  try {
    item.value = props.isChangePasswordOp
      ? await getChangePasswordItem(id as string)
      : props.isAccountOp
        ? await getCheckItem(id as string)
        : await getCollectItem(id as string)
  } finally {
    loading.value = false
  }
})

/** 通用区"状态"tag: 账号/主机类看 success 布尔, 改密类看 result 字符串 */
const statusTag = computed<{ type: 'success' | 'danger'; text: string }>(() => {
  if (props.isChangePasswordOp) {
    const cp = item.value as ChangePasswordLogVO | null
    return { type: cp?.result === 'SUCCESS' ? 'success' : 'danger', text: cp?.result === 'SUCCESS' ? '成功' : '失败' }
  }
  const generic = item.value as AccountCheckItem | HostCollectItem | null
  return { type: generic?.success ? 'success' : 'danger', text: generic?.success ? '成功' : '失败' }
})

/** 通用区"错误信息": 账号/主机类是 errorMessage, 改密类是 message */
const detailError = computed<string | null>(() => {
  if (props.isChangePasswordOp) return (item.value as ChangePasswordLogVO | null)?.message ?? null
  return (item.value as AccountCheckItem | HostCollectItem | null)?.errorMessage ?? null
})

/** 账号/主机类通用字段 (改密类 VO 没有这些字段, 模板经此访问以便 TS 收口) */
const genericItem = computed(() =>
  props.isChangePasswordOp ? null : (item.value as AccountCheckItem | HostCollectItem | null)
)

const parsedResultData = computed(() => {
  const raw = genericItem.value?.resultData
  if (!raw) return null
  try {
    return JSON.parse(raw)
  } catch {
    return null
  }
})

// ============ 结果数据扁平化 + 中文标签 ============

const FIELD_LABELS: Record<string, string> = {
  // collectHostInfo - collectionInfo 字段
  hostname: '主机名',
  osDistribution: '操作系统',
  osVersion: '系统版本',
  kernelVersion: '内核版本',
  arch: '架构',
  cpuModel: 'CPU 型号',
  cpuPhysicalCores: '物理核心数',
  cpuLogicalCores: '逻辑核心数',
  memoryTotalMb: '内存 (MB)',
  diskTotalGb: '磁盘 (GB)',
  hypervisorType: '虚拟化类型',
  manufacturer: '厂商',
  productName: '产品名',
  serialNumber: '序列号',
  lastCollectedAt: '采集时间',
  lastCollectedByAccountId: '采集账号 ID',
  // collectHostInfo - 顶层
  collectionInfo: '采集信息',
  tier2Note: 'Tier2 提示',
  // getExpireTime
  neverExpire: '永不过期',
  expireTime: '密码过期时间',
  // checkSsh
  stdout: '标准输出'
}

interface FlatEntry {
  key: string
  label: string
  value: string
}

function formatValue(val: unknown): string {
  if (val === null || val === undefined) return '-'
  if (typeof val === 'boolean') return val ? '是' : '否'
  return String(val)
}

/** 将嵌套 JSON 扁平化为 key-value 列表, 跳过内部 ID 字段 */
function flatten(obj: Record<string, unknown>, prefix = ''): FlatEntry[] {
  const entries: FlatEntry[] = []
  for (const [k, v] of Object.entries(obj)) {
    const fullKey = prefix ? `${prefix}.${k}` : k
    if (v !== null && typeof v === 'object' && !Array.isArray(v)) {
      // 嵌套对象: 递归展开 (不加父级标题, 直接平铺子字段)
      entries.push(...flatten(v as Record<string, unknown>, fullKey))
    } else {
      entries.push({
        key: fullKey,
        label: FIELD_LABELS[k] ?? k,
        value: formatValue(v)
      })
    }
  }
  return entries
}

const flattenedResult = computed<FlatEntry[]>(() => {
  const data = parsedResultData.value
  if (!data || typeof data !== 'object' || Array.isArray(data)) return []
  return flatten(data as Record<string, unknown>)
})

/** 后端 CommandRecord 字段: seq, cmd, exit, stdout, stderr, ms, path */
interface CommandLogEntry {
  seq: number
  cmd: string
  exit: number
  stdout: string
  stderr: string
  ms: number
  path: string | null
}

const commandLogs = computed<CommandLogEntry[] | null>(() => {
  if (!item.value?.commandLog) return null
  try {
    return JSON.parse(item.value.commandLog) as CommandLogEntry[]
  } catch {
    return null
  }
})

const formattedLog = computed(() => {
  if (!item.value?.commandLog) return ''
  if (!commandLogs.value) return item.value.commandLog
  return commandLogs.value
    .map((l) => {
      let s = `[${l.seq}] $ ${l.cmd}`
      if (l.stdout) s += `\n${l.stdout.replace(/\n$/, '')}`
      if (l.stderr) s += `\n[stderr] ${l.stderr.replace(/\n$/, '')}`
      if (l.path) s += `\n[输出已截断, 完整日志: ${l.path}]`
      s += `\n[exit ${l.exit}]  ${l.ms}ms`
      return s
    })
    .join('\n\n---\n\n')
})
</script>

<style scoped>
.item-detail {
  min-height: 200px;
}

.section-gap {
  margin-top: var(--sp-space-6);
}

.section-title {
  font-weight: 600;
  font-size: var(--sp-font-size-md);
  margin-bottom: var(--sp-space-3);
  color: var(--sp-text-primary);
}

.muted {
  color: var(--sp-text-muted);
}

.result-box {
  padding: var(--sp-space-3);
  font-family: var(--sp-font-mono);
  font-size: var(--sp-font-size-xs);
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  background: var(--sp-surface-subtle);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-md);
  margin: 0;
}

.output-box {
  max-height: 400px;
  padding: var(--sp-space-4);
  overflow: auto;
  color: var(--sp-console-text);
  font-family: var(--sp-font-mono);
  font-size: var(--sp-font-size-xs);
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  background: var(--sp-console-bg);
  border: 1px solid var(--sp-console-border);
  border-radius: var(--sp-radius-md);
  margin: 0;
}
</style>

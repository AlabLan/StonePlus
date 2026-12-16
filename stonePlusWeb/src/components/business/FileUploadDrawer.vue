<template>
  <el-drawer
    :model-value="modelValue"
    title="上传文件"
    size="480px"
    :close-on-click-modal="false"
    @update:model-value="$emit('update:modelValue', $event)"
  >
    <div class="upload-body">
      <!-- 断点续传预期管理: 提前说清楚, 避免大文件传一半断了以为系统坏了 -->
      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="upload-notice"
        title="上传中断不支持续传，需要从头重传整个文件"
        description="失败后点「重试」不需要重新选择文件。上传前会先检查远端是否同名，单个文件最大 3GB。"
      />

      <el-upload
        drag
        multiple
        :auto-upload="false"
        :show-file-list="false"
        :on-change="onFileAdded"
        :accept="undefined"
      >
        <el-icon class="el-icon--upload">
          <UploadFilled />
        </el-icon>
        <div class="el-upload__text">
          拖拽文件到此处，或 <em>点击选择文件</em>
        </div>
        <template #tip>
          <div class="el-upload__tip">
            将上传到：{{ targetDir }}
          </div>
        </template>
      </el-upload>

      <div
        v-if="items.length"
        class="upload-summary"
      >
        共 {{ items.length }} 个文件，成功 {{ doneCount }} 个<template v-if="failCount">
          ，失败 {{ failCount }} 个
        </template><template v-if="skippedCount">
          ，跳过 {{ skippedCount }} 个
        </template>
        <el-button
          v-if="failCount > 0"
          link
          type="primary"
          @click="retryAllFailed"
        >
          重试全部失败项
        </el-button>
        <el-button
          link
          @click="clearFinished"
        >
          清除已完成
        </el-button>
      </div>

      <div
        v-for="item in items"
        :key="item.uid"
        class="upload-item"
      >
        <div class="upload-item__main">
          <div class="upload-item__name">
            {{ item.name }}
            <span class="upload-item__size">{{ formatFileSize(item.size) }}</span>
          </div>
          <div class="upload-item__status">
            <template v-if="item.status === 'checking'">
              <el-icon class="is-loading">
                <Loading />
              </el-icon>
              正在检查远端是否同名…
            </template>
            <template v-else-if="item.status === 'pending'">
              <el-icon class="is-loading">
                <Clock />
              </el-icon>
              {{ pendingLabel(item) }}
            </template>
            <template v-else-if="item.status === 'uploading'">
              上传中 {{ item.progress }}%
            </template>
            <template v-else-if="item.status === 'pushing'">
              <el-icon class="is-loading">
                <Loading />
              </el-icon>
              正在传输到远程主机…
            </template>
            <template v-else-if="item.status === 'success'">
              <el-icon class="upload-item__ok">
                <CircleCheck />
              </el-icon>
              完成
            </template>
            <template v-else-if="item.status === 'skipped'">
              <span class="upload-item__skip">{{ item.skipReason ?? '已跳过' }}</span>
            </template>
            <template v-else>
              <span class="upload-item__fail">{{ item.error ?? '上传失败' }}</span>
              <el-button
                link
                type="primary"
                size="small"
                @click="retry(item)"
              >
                重试
              </el-button>
              <el-button
                v-if="item.conflict"
                link
                type="warning"
                size="small"
                @click="retry(item, true)"
              >
                覆盖同名文件
              </el-button>
            </template>
          </div>
        </div>
        <el-progress
          v-if="item.status === 'uploading'"
          :percentage="item.progress"
          :stroke-width="4"
          :show-text="false"
          class="upload-item__progress"
        />
      </div>

      <EmptyState
        v-if="!items.length"
        description="还没有选择文件"
      />
    </div>

    <UploadConflictDialog
      v-model="conflictVisible"
      :conflicts="conflictRows"
      @confirm="applyConflictDecisions"
      @cancel="cancelBatch"
    />
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { CircleCheck, Clock, Loading, UploadFilled } from '@element-plus/icons-vue'
import type { UploadFile } from 'element-plus'
import {
  precheckUpload,
  uploadFile,
  type FileScopeParams,
  type UploadPrecheckResponse
} from '@/api/file'
import { formatFileSize } from '@/utils/fileFormat'
import { AppError } from '@/utils/errors'
import { formatErrorMessage } from '@/utils/errorMessage'
import EmptyState from '@/components/common/EmptyState.vue'
import UploadConflictDialog from '@/components/business/UploadConflictDialog.vue'

/**
 * 上传抽屉: 同名预检 → 冲突决策 → 多文件排队 (最多 3 并发) + 每文件独立状态与真实进度.
 *
 * 三段式 (V13.3):
 * 1. **预检**: 拖入的文件先聚合一次 `POST /files/upload-precheck` (只发文件名),
 *    毫秒级拿到"远端有没有同名" — 不让用户把 1GB 传完才被告知冲突
 * 2. **决策**: 有同名则弹 UploadConflictDialog, 用户逐项选覆盖 / 跳过, 或取消整批
 * 3. **传输**: 无同名 (或选了覆盖) 才真正开始传
 *
 * 用户保障 (SPEC §11.1.3 / §11.1.4):
 * - 每行都有状态: 检查中 / 排队中(第 N 位) / 上传中 xx% / 正在传输到远程主机 / 完成 / 已跳过 / 失败+重试
 * - 失败重试不需要重新选文件 (复用同一个 File 对象)
 * - 同名冲突 (30_115) 的失败行仍提供「覆盖同名文件」按钮 — 兜底路径 (预检说不存在、
 *   但传输期间远端冒出了同名文件), 默认不覆盖生产文件
 * - 一个文件失败不影响其他文件; 整批终态后必有一条汇总提示 (全成功/部分成功/全失败/全跳过)
 * - **预检拿不到结论时降级为直接上传** — 预检是优化不是门槛, 不能因为探测失败就不让传
 */
const props = defineProps<{
  modelValue: boolean
  base: FileScopeParams
  targetDir: string
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  /** 本批全部结束 (成功或失败) 且至少一个成功 — 父组件刷新当前目录 */
  (e: 'uploaded'): void
}>()

const MAX_CONCURRENCY = 3

/**
 * 预检聚合窗口. `el-upload` 的 multiple 是**一个文件一次 on-change**,
 * 一次拖 10 个就会触发 10 次 — 不合并就是 10 次 SSH 建连.
 */
const PRECHECK_DEBOUNCE_MS = 120

const SKIP_REASON_DUPLICATE = '同名已存在, 选择跳过'
const SKIP_REASON_CANCELLED = '已取消本次上传'

type UploadStatus = 'checking' | 'pending' | 'uploading' | 'pushing' | 'success' | 'failed' | 'skipped'

/**
 * 终态集合 — 整批 settled 判定只认这三个.
 * 漏掉 `skipped` 会让"用户在冲突弹窗里跳过文件"的批次**永远不 settled**:
 * 汇总提示不出、目录也不刷新.
 */
const TERMINAL_STATUSES: readonly UploadStatus[] = ['success', 'failed', 'skipped']

/** 预检命中的远端同名信息 */
interface RemoteHit {
  /** 同名项是目录 — SFTP 写不进去, 弹窗里禁用「覆盖」 */
  directory: boolean
  size: number | null
  /** UTC ISO */
  modifyTime: string | null
}

interface UploadItem {
  uid: number
  file: File
  name: string
  size: number
  status: UploadStatus
  progress: number
  error?: string
  /** status=skipped 时的原因文案 */
  skipReason?: string
  /** 失败原因是同名冲突 — 显示「覆盖上传」按钮 */
  conflict?: boolean
  /** 覆盖远端同名 — 由预检弹窗决定, 或兜底路径点「覆盖同名文件」 */
  overwrite: boolean
  /** 预检命中同名 (非空 = 等待用户决策, 也用于把它排除出后续预检批次) */
  remote?: RemoteHit
}

interface ConflictRow extends RemoteHit {
  uid: number
  name: string
}

const items = ref<UploadItem[]>([])
let uidSeq = 0
let running = 0
const uploadedEmitted = ref(false)

const conflictVisible = ref(false)
const conflictRows = ref<ConflictRow[]>([])
/** 本次预检批次覆盖的**全部** uid (含未冲突项) — 「取消本次上传」要连它们一起取消 */
let precheckBatchUids: Set<number> = new Set()
let precheckTimer: ReturnType<typeof setTimeout> | null = null

const doneCount = computed(() => items.value.filter((i) => i.status === 'success').length)
const failCount = computed(() => items.value.filter((i) => i.status === 'failed').length)
const skippedCount = computed(() => items.value.filter((i) => i.status === 'skipped').length)

function pendingLabel(item: UploadItem): string {
  const before = items.value
    .filter((i) => i.status === 'pending' && i.uid < item.uid)
    .length
  return before > 0 ? `排队中（第 ${before + 1} 位）` : '排队中'
}

function onFileAdded(uploadFileArg: UploadFile) {
  const raw = uploadFileArg.raw
  if (!raw) return
  items.value.push({
    uid: ++uidSeq,
    file: raw,
    name: raw.name,
    size: raw.size,
    status: 'checking',
    progress: 0,
    overwrite: false
  })
  // 新一批进来 → 允许再次汇总 (否则上一批已通知过, 这一批会静默结束, 用户不知道结果)
  uploadedEmitted.value = false
  schedulePrecheck()
}

function schedulePrecheck() {
  if (precheckTimer !== null) clearTimeout(precheckTimer)
  precheckTimer = setTimeout(() => {
    precheckTimer = null
    void runPrecheck()
  }, PRECHECK_DEBOUNCE_MS)
}

/**
 * 批量预检 — 一次请求问清这批文件名在远端有没有被占用.
 * <p>
 * 失败 (超时/网络/校验) 一律降级为直接上传: 后端 `upload` 里那层 exists 预判仍然兜底,
 * 不能因为预检链路故障就让用户彻底传不了.
 */
async function runPrecheck() {
  if (conflictVisible.value) {
    // 弹窗正开着: 新拖入的文件等这批决策完再问 — 否则两批 uid 会互相覆盖,
    // 上一批的文件将永远停在 checking
    schedulePrecheck()
    return
  }
  // remote 非空 = 已命中同名且在等决策, 不能被下一轮批次重复纳入
  const batch = items.value.filter((i) => i.status === 'checking' && !i.remote)
  if (!batch.length) return

  const batchUids = new Set(batch.map((i) => i.uid))
  let response: UploadPrecheckResponse | null = null
  try {
    response = await precheckUpload(
      { ...props.base, targetDir: props.targetDir },
      batch.map((i) => i.name)
    )
  } catch {
    response = null
  }

  const conflicts: ConflictRow[] = []
  for (const item of items.value) {
    if (!batchUids.has(item.uid) || item.status !== 'checking') continue
    const hit = response?.items.find((r) => r.name === item.name)
    if (!hit?.exists) continue
    item.remote = { directory: hit.directory, size: hit.size, modifyTime: hit.modifyTime }
    conflicts.push({ uid: item.uid, name: item.name, ...item.remote })
  }

  if (conflicts.length) {
    precheckBatchUids = batchUids
    conflictRows.value = conflicts
    conflictVisible.value = true
    return
  }
  releaseBatch(batchUids)
}

/** 放行一批 (checking → pending) 并驱动队列 */
function releaseBatch(uids: Set<number>) {
  for (const item of items.value) {
    if (uids.has(item.uid) && item.status === 'checking') item.status = 'pending'
  }
  pump()
}

/** 弹窗确认: 逐项落地覆盖 / 跳过, 非冲突项照常放行 */
function applyConflictDecisions(decisions: Record<number, 'overwrite' | 'skip'>) {
  const release = new Set<number>()
  for (const item of items.value) {
    if (!precheckBatchUids.has(item.uid) || item.status !== 'checking') continue
    if (item.remote) {
      if (decisions[item.uid] !== 'overwrite') {
        item.status = 'skipped'
        item.skipReason = SKIP_REASON_DUPLICATE
        continue
      }
      item.overwrite = true
    }
    release.add(item.uid)
  }
  precheckBatchUids = new Set()
  conflictVisible.value = false
  releaseBatch(release)
  // 全被跳过时也要给结论 (releaseBatch 无 pending 可跑, 不会自己触发汇总)
  notifyBatchSettled()
}

/** 取消本次上传: 本批一个都不传 (含非同名项), 不留半截队列 */
function cancelBatch() {
  for (const item of items.value) {
    if (!precheckBatchUids.has(item.uid) || item.status !== 'checking') continue
    item.status = 'skipped'
    item.skipReason = SKIP_REASON_CANCELLED
  }
  precheckBatchUids = new Set()
  conflictVisible.value = false
  notifyBatchSettled()
}

/** FIFO 出队, 维持最多 3 个并发 */
function pump() {
  while (running < MAX_CONCURRENCY) {
    const next = items.value.find((i) => i.status === 'pending')
    if (!next) break
    void runOne(next)
  }
}

async function runOne(item: UploadItem) {
  running++
  item.status = 'uploading'
  item.progress = 0
  item.error = undefined
  item.conflict = false
  try {
    await uploadFile(
      { ...props.base, targetDir: props.targetDir, overwrite: item.overwrite },
      item.file,
      (p) => {
        item.progress = p
        // 浏览器→后端 100% 后是后端→远端那一跳 (内网快), 文字提示过渡
        if (p >= 100) item.status = 'pushing'
      }
    )
    item.status = 'success'
    notifyBatchSettled()
  } catch (e) {
    item.status = 'failed'
    // 文案统一走 formatErrorMessage: 已知业务码 (如 30_119 上传超限) 出友好文案,
    // 网络层失败 (无 response) 由 request.ts 兜底成中文 — 不再透出原始英文
    item.conflict = e instanceof AppError && e.code === 30115
    item.error =
      e instanceof AppError
        ? formatErrorMessage({ code: e.code, message: e.message }, '上传失败')
        : '上传失败'
    notifyBatchSettled()
  } finally {
    running--
    pump()
  }
}

/**
 * 整批都到了终态 → 汇总通知一次.
 * 之前只在"至少一个成功"时才发提示, 整批全失败/全跳过时界面除行内红字外零反馈, 用户以为什么都没发生.
 * emit('uploaded') 仍仅在有成功时触发 (父组件刷新目录列表才有意义).
 */
function notifyBatchSettled() {
  if (uploadedEmitted.value) return
  if (!items.value.length) return
  if (!items.value.every((i) => TERMINAL_STATUSES.includes(i.status))) return
  uploadedEmitted.value = true

  const done = doneCount.value
  const fail = failCount.value
  const skipped = skippedCount.value

  if (done === 0) {
    if (fail > 0) {
      ElMessage.error(`上传失败：${fail} 个文件未成功, 请查看各行失败原因`)
    } else {
      ElMessage.info(`本次未上传任何文件：${skipped} 个已跳过`)
    }
    return
  }

  emit('uploaded')
  if (fail === 0 && skipped === 0) {
    ElMessage.success(`全部完成：${done} 个文件已上传`)
    return
  }
  const parts = [`${done} 成功`]
  if (fail > 0) parts.push(`${fail} 失败`)
  if (skipped > 0) parts.push(`${skipped} 跳过`)
  ElMessage.warning(`本批上传完成：${parts.join('，')}`)
}

function retry(item: UploadItem, overwrite = false) {
  if (item.status === 'uploading' || item.status === 'pushing') return
  item.status = 'pending'
  item.progress = 0
  item.error = undefined
  item.conflict = false
  // 覆盖标志由调用方决定: 兜底路径的同名冲突走「覆盖同名文件」按钮 (overwrite=true)
  item.overwrite = overwrite
  void runOne(item)
}

function retryAllFailed() {
  for (const item of items.value) {
    if (item.status === 'failed') {
      item.status = 'pending'
      item.progress = 0
      item.error = undefined
      item.conflict = false
      item.overwrite = false
    }
  }
  pump()
}

function clearFinished() {
  items.value = items.value.filter(
    (i) => i.status !== 'success' && i.status !== 'failed' && i.status !== 'skipped'
  )
}

// 关闭抽屉: 清掉终态记录、重置本批"已通知刷新"标记 — 进行中的传输不中断,
// 结果反映到目录刷新 (上传成功本身就会触发父组件 reload);
// 还在预检 / 等决策的一并作废, 否则弹窗会在没有宿主的情况下等一个不会来的决策
watch(
  () => props.modelValue,
  (open) => {
    if (open) return
    uploadedEmitted.value = false
    if (precheckTimer !== null) {
      clearTimeout(precheckTimer)
      precheckTimer = null
    }
    conflictVisible.value = false
    conflictRows.value = []
    precheckBatchUids = new Set()
    items.value = items.value.filter((i) => i.status === 'uploading' || i.status === 'pushing')
  }
)
</script>

<style scoped>
.upload-notice {
  margin-bottom: 12px;
}

.upload-summary {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 12px 0 4px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

.upload-item {
  padding: 10px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
}

.upload-item:last-child {
  border-bottom: none;
}

.upload-item__name {
  display: flex;
  align-items: baseline;
  gap: 8px;
  font-size: 13px;
  word-break: break-all;
}

.upload-item__size {
  color: var(--el-text-color-secondary);
  font-size: 12px;
  white-space: nowrap;
}

.upload-item__status {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 4px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.upload-item__ok {
  color: var(--el-color-success);
}

.upload-item__skip {
  color: var(--el-text-color-secondary);
}

.upload-item__fail {
  color: var(--el-color-danger);
  word-break: break-all;
}

.upload-item__progress {
  margin-top: 6px;
}
</style>

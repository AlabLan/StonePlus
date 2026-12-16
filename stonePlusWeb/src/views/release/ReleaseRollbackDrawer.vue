<template>
  <el-drawer
    v-model="visible"
    title="回滚本次发版"
    size="680px"
    :close-on-click-modal="false"
    @closed="onClosed"
  >
    <!-- ============ 阶段一: 确认 (RollbackSummary 预填 + 红线文案) ============ -->
    <template v-if="phase === 'confirm'">
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        class="phase-alert"
      >
        <template #title>
          {{ prefillText }}
        </template>
        <div class="alert-note">
          逐台明细在回滚单生成后回显; 无法回滚的行不会被点名拦截, 而是在回滚单里跳过。
        </div>
      </el-alert>

      <div class="confirm-body">
        <p
          v-for="line in confirmLines"
          :key="line"
        >
          {{ line }}
        </p>
      </div>
    </template>

    <!-- ============ 阶段二: 终表 (rollbackReleaseTask 返回的 candidates/excluded) ============ -->
    <template v-else-if="result">
      <el-alert
        type="success"
        :closable="false"
        show-icon
        class="phase-alert"
        title="回滚发布单已生成并提交执行"
      >
        <template #default>
          <div class="alert-note">
            下方为逐台回滚安排; 逐行执行进度请在回滚发布单详情页查看。
          </div>
        </template>
      </el-alert>

      <div class="summary-line">
        {{ resultSummaryText }}
      </div>

      <el-table
        :data="resultRows"
        size="small"
        max-height="52vh"
        :row-class-name="rowClass"
      >
        <el-table-column
          label="实例"
          min-width="150"
        >
          <template #default="{ row }">
            <div class="cell-main">
              {{ row.processName || row.processId || '-' }}
            </div>
            <div class="cell-sub">
              {{ row.ip || '-' }}
            </div>
          </template>
        </el-table-column>
        <el-table-column
          label="当前版本"
          width="120"
          show-overflow-tooltip
        >
          <template #default="{ row }">
            <span v-if="row.currentVersion">{{ row.currentVersion }}</span>
            <span
              v-else
              class="muted"
            >未登记</span>
          </template>
        </el-table-column>
        <el-table-column
          label="回退至"
          width="120"
          show-overflow-tooltip
        >
          <template #default="{ row }">
            <span
              v-if="row.targetVersion"
              class="target-version"
            >{{ row.targetVersion }}</span>
            <span
              v-else
              class="muted"
            >未登记</span>
          </template>
        </el-table-column>
        <el-table-column
          label="回滚方式"
          width="140"
        >
          <template #default="{ row }">
            <el-tooltip
              v-if="row.method === 'RESTORE_MANIFEST'"
              content="按发版账本逐文件机械回放: 被覆盖的旧文件恢复原样, 本次新放的文件将被删除"
              placement="top"
              effect="dark"
            >
              <el-tag
                type="success"
                size="small"
              >
                机械回放
              </el-tag>
            </el-tooltip>
            <span
              v-else
              class="muted"
            >不可回滚</span>
          </template>
        </el-table-column>
        <el-table-column
          label="说明"
          min-width="170"
          show-overflow-tooltip
        >
          <template #default="{ row }">
            <span
              v-if="row.reason"
              class="muted"
            >{{ row.reason }}</span>
            <span
              v-else
              class="muted"
            >-</span>
          </template>
        </el-table-column>
      </el-table>
    </template>

    <template #footer>
      <template v-if="phase === 'confirm'">
        <el-button @click="visible = false">
          取消
        </el-button>
        <el-button
          type="primary"
          :loading="submitting"
          @click="onStartRollback"
        >
          开始回滚
        </el-button>
      </template>
      <template v-else>
        <el-button @click="visible = false">
          留在本页
        </el-button>
        <el-button
          type="primary"
          @click="goRollbackDetail"
        >
          前往回滚单详情
        </el-button>
      </template>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
/**
 * 回滚确认抽屉 (机械回放语义, 2026-11-27) — 两段式交互:
 *
 * <p>阶段一 (确认): 用详情接口附带的 {@link RollbackSummary} 预填汇总
 * 「将回滚 X 台 · 无法回滚 Z 台」+ 红线文案
 * (停止进程窗口 / 机械回放说明)。不在这里渲染逐台明细 —
 * 行级 candidates 只有生成回滚单的端点才返回, 预判会与实况漂移。
 *
 * <p>阶段二 (终表): 点「开始回滚」→ `rollbackReleaseTask` (同事务建回滚单 +
 * 自动驱动) → 用返回的 candidates/excluded 渲染逐台终表
 * (回滚方式: 机械回放 / 不可回滚点名) → 「前往回滚单详情」跳转 rollbackTaskId。
 * 失败 (如 30_168 无可回滚行) 停留在确认阶段, 文案由 useErrorHandler 直出。
 *
 * <p>术语红线: 回滚 = 按发版账本机械回放, 不再有「制品回滚/尽力恢复」双档。
 */
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { rollbackReleaseTask, type ReleaseRollbackVO, type RollbackSummary } from '@/api/release'
import { useErrorHandler } from '@/composables/useErrorHandler'
import {
  buildRollbackConfirmMessage,
  formatRollbackCounts,
  summarizeRollbackPrefill,
  summarizeRollbackRows
} from '@/utils/releaseDetail'

const props = defineProps<{
  modelValue: boolean
  /** 源发布单 ID */
  sourceId: string
  /** 详情接口的回滚上下文 (预填汇总 + allowed/blockedReason 已由按钮态消费) */
  summary: RollbackSummary | null
}>()

const emit = defineEmits<{ 'update:modelValue': [value: boolean]; 'rolled-back': [] }>()

const router = useRouter()
const { handle } = useErrorHandler()

const visible = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v)
})

/** confirm = 确认阶段; result = 回滚单已生成的终表阶段 */
const phase = ref<'confirm' | 'result'>('confirm')
const submitting = ref(false)
const result = ref<ReleaseRollbackVO | null>(null)

// 打开时重置回确认阶段 (上次的结果不残留)
watch(visible, (open) => {
  if (open) {
    phase.value = 'confirm'
    result.value = null
  }
})

function onClosed() {
  submitting.value = false
}

// ============ 阶段一: 预填汇总与红线文案 ============

const prefillCounts = computed(() => summarizeRollbackPrefill(props.summary ?? {}))
const prefillText = computed(() => formatRollbackCounts(prefillCounts.value))

const confirmLines = computed<string[]>(() =>
  buildRollbackConfirmMessage({ counts: prefillCounts.value }).split('\n')
)

// ============ 开始回滚 → 阶段二终表 ============

/** 终表行: candidates (可回滚) 在前, excluded (不可回滚点名) 在后 */
const resultRows = computed(() => {
  if (!result.value) return []
  return [
    ...result.value.candidates.map((c) => ({ ...c, excluded: false })),
    ...result.value.excluded.map((c) => ({ ...c, excluded: true }))
  ]
})

const resultSummaryText = computed(() =>
  result.value
    ? formatRollbackCounts(summarizeRollbackRows(result.value.candidates, result.value.excluded))
    : ''
)

const rowClass = ({ row }: { row: { excluded?: boolean } }) => (row.excluded ? 'row-excluded' : '')

async function onStartRollback() {
  submitting.value = true
  try {
    result.value = await rollbackReleaseTask(props.sourceId)
    phase.value = 'result'
    // 源单终态已回填 rolled_back_by — 通知父页刷新
    emit('rolled-back')
  } catch (e) {
    handle(e)
  } finally {
    submitting.value = false
  }
}

function goRollbackDetail() {
  if (!result.value?.rollbackTaskId) return
  visible.value = false
  router.push(`/release/tasks/${result.value.rollbackTaskId}`)
}
</script>

<style scoped>
.phase-alert {
  margin-bottom: 12px;
}

.alert-note {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.6;
}

.confirm-body {
  padding: 4px 2px;
}

.confirm-body p {
  margin: 8px 0;
  line-height: 1.7;
}

.summary-line {
  margin: 4px 0 10px;
  font-weight: 600;
  font-size: 13px;
}

.cell-main {
  font-weight: 500;
}

.cell-sub {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.target-version {
  font-weight: 600;
}

.muted {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

:deep(.row-excluded) {
  color: var(--el-text-color-secondary);
}
</style>

<template>
  <el-dialog
    :model-value="visible"
    :title="`提交批量${meta?.actionLabel ?? '操作'}`"
    width="520px"
    :close-on-click-modal="false"
    @update:model-value="(v: boolean) => emit('update:visible', v)"
  >
    <div class="confirm-body">
      <!-- 摘要: 操作名 + 数量 + 涉及主机数 -->
      <p class="summary">
        将对 <b>{{ count }}</b> 个服务执行「{{ meta?.label }}」，
        涉及 <b>{{ hostCount }}</b> 台主机。
      </p>

      <!-- 危险操作警告 (stop/restart): 影响面 = N 台主机 M 个运行中服务 -->
      <el-alert
        v-if="op === 'stop' || op === 'restart'"
        type="error"
        :closable="false"
        show-icon
        :title="dangerText"
      />

      <!-- 参数区 (冻结决策 #3/#4: force 批量级统一布尔; reviveWatchSeconds 只有 0/20 两档) -->
      <div
        v-if="op === 'stop' || op === 'restart'"
        class="param-block"
      >
        <el-checkbox v-model="force">
          强制模式 (跳过优雅等待，直接 kill -9)
        </el-checkbox>
        <div class="param-hint">
          {{ force ? '强制停止不等待进程退出通知，可能丢失未保存的数据。' : '默认先通知进程自行退出，超时后自动升级 kill -9。' }}
        </div>
      </div>

      <div
        v-if="op === 'stop'"
        class="param-block"
      >
        <el-radio-group v-model="observeChoice">
          <el-radio :value="DEFAULT_OBSERVE">
            不观察，进程停止即算成功（默认）
          </el-radio>
          <el-radio :value="OBSERVE">
            停止后观察 20 秒
          </el-radio>
        </el-radio-group>
        <div class="param-hint">
          {{ OBSERVE_RADIO_HINT }}
        </div>
        <!-- 不观察警告条 — 与单条 stopConfirm.ts 共用同一份文案 (提取共享防漂移) -->
        <el-alert
          v-if="observeChoice === DEFAULT_OBSERVE"
          type="warning"
          :closable="false"
          show-icon
          :title="NO_OBSERVE_WARNING"
        />
      </div>

      <div
        v-if="op === 'start' || op === 'restart'"
        class="param-block"
      >
        <el-checkbox v-model="debug">
          调试启动 (stdout/stderr 重定向到部署目录 {{ DEBUG_LOG_NAME }}, 供排障)
        </el-checkbox>
      </div>
    </div>

    <template #footer>
      <el-button @click="emit('update:visible', false)">
        取消
      </el-button>
      <el-button
        :type="op === 'stop' || op === 'restart' ? 'danger' : 'primary'"
        :loading="submitting"
        @click="onConfirm"
      >
        确认提交批量{{ meta?.actionLabel }}
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { ProcessBatchOp } from '@/api/process'
import {
  PROCESS_BATCH_OP_META,
  PROCESS_BATCH_OBSERVE_SECONDS_DEFAULT as DEFAULT_OBSERVE,
  PROCESS_BATCH_OBSERVE_SECONDS_OBSERVE as OBSERVE
} from '@/constants/processBatch'
import { DEBUG_LOG_NAME } from '@/utils/processActionConfirm'
// 观察档文案与单条停止确认弹窗共用同一份常量 (从 stopConfirm.ts 提取, 防两处漂移)
import { NO_OBSERVE_WARNING, OBSERVE_RADIO_HINT } from '@/utils/stopConfirm'

/**
 * 批量操作确认弹窗 (2026-10-27) — 参数区按 op 分派 (冻结决策 #3/#4):
 * <ul>
 *     <li>stop/restart: force 开关 (批量级统一布尔, 一次请求一个值)</li>
 *     <li>stop: 观察窗 radio (0/20 两档, <b>默认不观察</b> — 2026-10-26 产品决策);
 *     警告文案复用单条 stopConfirm.ts 提取出的共享常量, 防两处漂移</li>
 *     <li>start/restart: debug 开关 (调试启动)</li>
 * </ul>
 * 提交后端会再做一次 as-of-now 状态门 (不合格进 skipped), 弹窗不做二次拉取复核 —
 * 后端 skip 明细随提交结果展示, 避免提交前再多打一轮查询.
 */
const props = defineProps<{
  visible: boolean
  op: ProcessBatchOp | ''
  count: number
  hostCount: number
  /** 运行中服务数 (stop/restart 危险面文案) */
  activeCount: number
  submitting?: boolean
}>()

const emit = defineEmits<{
  'update:visible': [value: boolean]
  /** 确认提交 — 参数由父组件按 op 组装请求体 */
  confirm: [params: { force: boolean; reviveWatchSeconds?: number; debug: boolean }]
}>()

const meta = computed(() => (props.op ? PROCESS_BATCH_OP_META[props.op] : null))

const force = ref(false)
const debug = ref(false)
const observeChoice = ref<number>(DEFAULT_OBSERVE)

/** 重开弹窗时重置为默认档 (默认不观察) */
watch(() => props.visible, (v) => {
  if (v) {
    force.value = false
    debug.value = false
    observeChoice.value = DEFAULT_OBSERVE
  }
})

const opIsDanger = computed(() => props.op === 'stop' || props.op === 'restart')

const dangerText = computed(() =>
  opIsDanger.value
    ? `影响面：${props.hostCount} 台主机`
      + (props.activeCount ? `、${props.activeCount} 个运行中服务` : '')
      + '。批量停止/重启会同时中断这些服务，请确认影响范围。'
    : ''
)

function onConfirm() {
  emit('confirm', {
    force: force.value,
    // reviveWatchSeconds 仅 stop 下发 (显式 0/20, 随 configJson 审计)
    ...(props.op === 'stop' ? { reviveWatchSeconds: observeChoice.value } : {}),
    debug: debug.value
  })
}
</script>

<style scoped>
.confirm-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.summary {
  margin: 0;
  line-height: 1.7;
}

.param-block {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.param-hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  line-height: 1.6;
  padding-left: 22px;
}
</style>

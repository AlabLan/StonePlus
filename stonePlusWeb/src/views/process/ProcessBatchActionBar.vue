<template>
  <div
    class="batch-op-bar"
    role="group"
    aria-label="批量操作选择"
  >
    <span class="bar-title">批量操作:</span>
    <button
      v-for="op in OPS"
      :key="op.key"
      type="button"
      class="chip"
      :class="[`chip--${op.meta.tagType}`, {
        'is-active': modelValue === op.key,
        'is-zero': opCount(op.key) === 0
      }]"
      :aria-label="`${op.meta.label}（候选 ${opCount(op.key)}）`"
      :title="op.meta.help"
      @click="onSelect(op.key)"
    >
      <span
        class="chip__dot"
        aria-hidden="true"
      />
      <span class="chip__label">{{ op.meta.label }}</span>
      <span class="chip__count">{{ opCount(op.key) }}</span>
    </button>

    <span
      v-if="!modelValue"
      class="bar-hint"
    >点选操作后，列表自动筛出可操作的服务并勾选目标</span>
    <span
      v-else
      class="bar-hint bar-hint--active"
    >{{ activeMeta.help }}</span>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { ProcessBatchOp } from '@/api/process'
import {
  PROCESS_BATCH_OP_META,
  PROCESS_BATCH_OP_ORDER,
  batchOpCount,
  type ProcessBatchOpMeta
} from '@/constants/processBatch'

/**
 * 批量操作选择条 (2026-10-27) — 批量模式下替换 StatusChipBar.
 *
 * <p>
 * 复用 StatusChipBar 的视觉语言 (chips with counts), 语义从"状态分布"换成
 * "操作 + 候选数": 4 个 chip = 自动绑定 / 批量启动 / 批量停止 / 批量重启,
 * 计数 = getProcessStateCounts() 按该操作候选状态求和 (全局口径, 不受筛选影响).
 * 点击 chip = 选中操作 (再点已选 = 取消); 键盘可聚焦 (原生 button), Enter/Space 触发.
 */
const props = defineProps<{
  /** 当前选中操作 ('' = 未选) — v-model */
  modelValue: ProcessBatchOp | ''
  /** 全局状态分布 (getProcessStateCounts); null = 加载中 */
  counts: Record<string, number> | null
}>()

const emit = defineEmits<{ 'update:modelValue': [value: ProcessBatchOp | ''] }>()

const OPS = computed(() =>
  PROCESS_BATCH_OP_ORDER.map((key) => ({ key, meta: PROCESS_BATCH_OP_META[key] }))
)

const activeMeta = computed<ProcessBatchOpMeta>(
  () => PROCESS_BATCH_OP_META[props.modelValue as ProcessBatchOp]
)

function opCount(op: ProcessBatchOp): number {
  return batchOpCount(op, props.counts)
}

function onSelect(key: ProcessBatchOp) {
  emit('update:modelValue', props.modelValue === key ? '' : key)
}
</script>

<style scoped>
.batch-op-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}

.bar-title {
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 12px;
  border: 1px solid var(--el-border-color);
  border-radius: 999px;
  background: var(--el-bg-color);
  cursor: pointer;
  font-size: 13px;
  line-height: 20px;
  color: var(--el-text-color-primary);
  transition: border-color 0.15s, background-color 0.15s;
}

.chip:hover {
  border-color: var(--el-border-color-darker);
}

.chip__dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--el-border-color);
  flex: none;
}

.chip--success .chip__dot { background: var(--el-color-success); }
.chip--warning .chip__dot { background: var(--el-color-warning); }
.chip--info .chip__dot { background: var(--el-color-info); }
.chip--primary .chip__dot { background: var(--el-color-primary); }

.chip__count {
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.chip--primary.is-active {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}

.chip--success.is-active {
  border-color: var(--el-color-success);
  background: var(--el-color-success-light-9);
}

.chip--warning.is-active {
  border-color: var(--el-color-warning);
  background: var(--el-color-warning-light-9);
}

.chip--info.is-active {
  border-color: var(--el-color-info);
  background: var(--el-color-info-light-9);
}

/* 数量为 0: 弱化但保留位置 (与 StatusChipBar 同约定) */
.chip.is-zero {
  color: var(--el-text-color-secondary);
}

.chip.is-zero .chip__dot {
  opacity: 0.35;
}

.chip.is-zero .chip__count {
  font-weight: 400;
  color: var(--el-text-color-secondary);
}

.bar-hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  margin-left: 4px;
}

.bar-hint--active {
  color: var(--el-text-color-regular);
}
</style>

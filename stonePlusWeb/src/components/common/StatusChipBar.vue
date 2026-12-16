<script setup lang="ts">
import { computed } from 'vue'

/**
 * 通用状态统计 chip 条 (2026-09-22) — 清单页头部「一眼看出各状态数量 + 一键过滤」.
 *
 * 设计约定:
 * - 数量是全局口径 (不受关键字/标签等其他筛选影响), 调用方自行决定刷新时机;
 * - 状态顺序由调用方传入的 meta 对象键序决定 (关注优先序: 需要人操作的在前);
 * - 数量为 0 的状态置灰弱化但保留位置 (避免 chip 位置跳动丢失扫描锚点);
 * - 再点已选 chip = 取消筛选回「全部」; 与外部状态下拉双向同步 (共用 v-model);
 * - 全库无数据 (总数 = 0) 时整条隐藏, 由列表空态承担引导.
 */
interface ChipMeta {
  label: string
  tagType: string
}

const props = defineProps<{
  /** 状态展示元数据 (label/tagType), 键序 = 渲染顺序 */
  meta: Record<string, ChipMeta>
  /** 各状态数量; null = 加载中 (数量位显示 '-') */
  counts: Record<string, number> | null
  /** 当前选中状态 ('' = 全部) — v-model, 与外部筛选条件同源 */
  modelValue: string
}>()

const emit = defineEmits<{ 'update:modelValue': [value: string] }>()

const totalCount = computed<number | null>(() => {
  if (!props.counts) return null
  return Object.values(props.counts).reduce<number>((sum, n) => sum + n, 0)
})

/** 总数 = 0 时整条隐藏 (列表空态已有引导, 统计条没有存在意义) */
const visible = computed(() => totalCount.value === null || totalCount.value > 0)

const items = computed(() =>
  Object.entries(props.meta).map(([key, meta]) => ({
    key,
    label: meta.label,
    tagType: meta.tagType,
    count: props.counts ? (props.counts[key] ?? 0) : null
  }))
)

function onSelect(key: string) {
  emit('update:modelValue', props.modelValue === key ? '' : key)
}
</script>

<template>
  <div
    v-if="visible"
    class="status-chip-bar"
    role="group"
    aria-label="按状态筛选"
  >
    <button
      type="button"
      class="chip chip--all"
      :class="{ 'is-active': modelValue === '' }"
      @click="emit('update:modelValue', '')"
    >
      <span class="chip__label">全部</span>
      <span class="chip__count">{{ totalCount ?? '-' }}</span>
    </button>
    <button
      v-for="item in items"
      :key="item.key"
      type="button"
      class="chip"
      :class="[`chip--${item.tagType}`, {
        'is-active': modelValue === item.key,
        'is-zero': item.count === 0
      }]"
      @click="onSelect(item.key)"
    >
      <span
        class="chip__dot"
        aria-hidden="true"
      />
      <span class="chip__label">{{ item.label }}</span>
      <span class="chip__count">{{ item.count ?? '-' }}</span>
    </button>
  </div>
</template>

<style scoped>
.status-chip-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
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
.chip--danger .chip__dot { background: var(--el-color-danger); }
.chip--info .chip__dot { background: var(--el-color-info); }
.chip--primary .chip__dot { background: var(--el-color-primary); }

.chip__count {
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

/* 选中态: 描边与浅底跟随状态语义色 (全部 chip 用主题色) */
.chip--all.is-active {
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

.chip--danger.is-active {
  border-color: var(--el-color-danger);
  background: var(--el-color-danger-light-9);
}

.chip--info.is-active {
  border-color: var(--el-color-info);
  background: var(--el-color-info-light-9);
}

.chip--primary.is-active {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}

/* 数量为 0: 弱化但保留位置 (位置跳动会让眼睛丢失扫描锚点); 仍可点击查看该状态空列表 */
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
</style>

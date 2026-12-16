<template>
  <div
    class="empty-state"
    :class="{ 'empty-state--compact': compact }"
  >
    <div
      class="empty-state__icon"
      aria-hidden="true"
    >
      <svg
        viewBox="0 0 64 64"
        width="64"
        height="64"
        fill="none"
      >
        <rect
          x="8"
          y="14"
          width="48"
          height="36"
          rx="4"
          stroke="currentColor"
          stroke-width="1.5"
        />
        <path
          d="M8 22 L32 36 L56 22"
          stroke="currentColor"
          stroke-width="1.5"
          stroke-linejoin="round"
        />
        <circle
          cx="48"
          cy="46"
          r="6"
          fill="var(--sp-surface-raised)"
          stroke="currentColor"
          stroke-width="1.5"
        />
        <path
          d="M45 46 L47 48 L51 44"
          stroke="currentColor"
          stroke-width="1.5"
          stroke-linecap="round"
          stroke-linejoin="round"
        />
      </svg>
    </div>
    <div
      v-if="title || description"
      class="empty-state__text"
    >
      <div
        v-if="title"
        class="empty-state__title"
      >
        {{ title }}
      </div>
      <div
        v-if="description"
        class="empty-state__description"
      >
        {{ description }}
      </div>
    </div>
    <div
      v-if="$slots.default"
      class="empty-state__action"
    >
      <slot />
    </div>
  </div>
</template>

<script setup lang="ts">
withDefaults(
  defineProps<{
    /** 标题 — 缺省时不渲染标题区 */
    title?: string
    /** 描述 — 灰字辅助文案, 缺省回退 "暂无数据" 保持向后兼容 */
    description?: string
    /** 紧凑态 — 缩小内边距, 适配卡片内嵌 */
    compact?: boolean
  }>(),
  { title: '', description: '暂无数据', compact: false }
)
</script>

<style scoped>
.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: var(--sp-space-10) var(--sp-space-6);
  text-align: center;
}

.empty-state--compact {
  padding: var(--sp-space-6) var(--sp-space-4);
}

.empty-state__icon {
  color: var(--sp-text-muted);
  opacity: 0.5;
  margin-bottom: var(--sp-space-4);
}

.empty-state--compact .empty-state__icon {
  margin-bottom: var(--sp-space-3);
}

.empty-state__text {
  max-width: 320px;
}

.empty-state__title {
  color: var(--sp-text-primary);
  font-size: var(--sp-font-size-md);
  font-weight: 600;
  margin-bottom: var(--sp-space-1);
}

.empty-state__description {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
  line-height: 1.6;
}

.empty-state__action {
  margin-top: var(--sp-space-4);
  display: flex;
  gap: var(--sp-space-2);
}
</style>

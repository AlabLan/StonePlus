<template>
  <div class="page-header">
    <div class="page-header__title-block">
      <h1 class="page-header__title">
        {{ title }}
      </h1>
      <p
        v-if="subtitle"
        class="page-header__subtitle"
      >
        {{ subtitle }}
      </p>
    </div>
    <div class="page-header__actions">
      <slot name="actions" />
    </div>
  </div>
</template>

<script setup lang="ts">
defineProps<{ title: string; subtitle?: string }>()
</script>

<style scoped>
.page-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--sp-space-6);
  padding: var(--sp-space-6) var(--sp-space-6) var(--sp-space-2);
}

.page-header__title-block {
  min-width: 0;
}

.page-header__title {
  margin: 0;
  color: var(--sp-text-primary);
  font-size: var(--sp-font-size-xl);
  font-weight: 650;
  line-height: 1.35;
  letter-spacing: -0.01em;
}

.page-header__subtitle {
  margin: var(--sp-space-1) 0 0;
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
  line-height: 1.5;
}

.page-header__actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  align-items: center;
  gap: var(--sp-space-2);
}

@media (max-width: 768px) {
  .page-header {
    flex-direction: column;
    padding: var(--sp-space-4) var(--sp-space-4) var(--sp-space-2);
  }

  .page-header__actions {
    justify-content: flex-start;
    width: 100%;
  }
}
</style>

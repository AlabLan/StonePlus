<template>
  <ul class="cond-text">
    <!-- SIMPLE: 属性二元比较 -->
    <li
      v-if="node.type === 'SIMPLE'"
      class="cond-text__item"
    >
      <code class="cond-text__mono">{{ node.attr }}</code>
      <span class="cond-text__op">{{ node.operator }}</span>
      <code class="cond-text__mono">{{ formatValue(node.value) }}</code>
    </li>
    <!-- FUNCTION: 函数调用 -->
    <li
      v-else-if="node.type === 'FUNCTION'"
      class="cond-text__item"
    >
      <code class="cond-text__mono">
        {{ node.function }}({{ node.attr }}, {{ node.a }}<template v-if="node.b">, {{ node.b }}</template>)
      </code>
    </li>
    <!-- COMPOSITE: AND/OR 递归 -->
    <li
      v-else
      class="cond-text__item cond-text__item--composite"
    >
      <span class="cond-text__logic">
        满足{{ node.logic === 'AND' ? '全部' : '任一' }} ({{ node.logic }})
      </span>
      <ConditionNodeText
        v-for="(child, index) in node.children"
        :key="index"
        :node="child"
        class="cond-text__nested"
      />
    </li>
  </ul>
</template>

<script setup lang="ts">
import type { ConditionValue } from '@/api/permission'
import type { ConditionNode } from '@/api/permission'

defineOptions({ name: 'ConditionNodeText' })

/**
 * ConditionNode 只读递归文本渲染器 (SPEC_POLICY_INSPECTOR §4.2).
 * <p>仅供 policy-view 的 rule 列 popover 使用 — 只读观察层 (PV1),
 * 不引用 components/business/condition/ 编辑器族, 无 emit / 无写入态.
 */
defineProps<{ node: ConditionNode }>()

function formatValue(value: ConditionValue): string {
  return Array.isArray(value) ? `[${value.join(', ')}]` : String(value)
}
</script>

<style scoped>
.cond-text {
  margin: 0;
  padding-left: var(--sp-space-3);
  list-style: none;
}

.cond-text__item {
  padding: var(--sp-space-1) 0;
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-secondary);
}

.cond-text__mono {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-primary);
}

.cond-text__op {
  margin: 0 var(--sp-space-1);
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-xs);
}

.cond-text__logic {
  display: inline-block;
  margin-bottom: var(--sp-space-1);
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-xs);
}

.cond-text__nested {
  border-left: 2px solid var(--sp-border);
}
</style>

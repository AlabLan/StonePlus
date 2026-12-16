<template>
  <el-collapse class="model-legend">
    <el-collapse-item name="model">
      <template #title>
        <span class="model-legend__title">
          <span class="model-legend__badge">model.conf</span>
          模型定义（原文）与函数图例
        </span>
      </template>
      <div class="model-legend__body">
        <!-- 整块渲染 model.conf 原文: conf 本身就是 casbin 用户最熟悉的标准件 -->
        <div
          v-if="rawLines.length"
          class="model-legend__raw"
        >
          <div
            v-for="(line, i) in rawLines"
            :key="i"
            class="model-legend__line"
            :class="lineClass(line)"
          >
            {{ line.text }}
          </div>
        </div>
        <!-- raw 缺失时的兜底: 旧的 r/e/m 结构化行 -->
        <template v-else>
          <div class="model-legend__row">
            <span class="model-legend__tag">r</span>
            <code>{{ model.requestDefinition }}</code>
          </div>
          <div class="model-legend__row">
            <span class="model-legend__tag">e</span>
            <code>{{ model.policyEffect }}</code>
          </div>
          <div class="model-legend__row">
            <span class="model-legend__tag">m</span>
            <code>{{ model.matchers }}</code>
          </div>
        </template>
        <!-- 函数图例: conf 装不下的自定义函数语义, 降级为一行小字 -->
        <div
          v-if="(model.functions ?? []).length"
          class="model-legend__functions"
        >
          <div
            v-for="fn in model.functions"
            :key="fn.name"
            class="model-legend__fn"
          >
            <code class="model-legend__fn-name">{{ fn.name }}{{ fn.argHint }}</code>
            <span class="model-legend__fn-desc">{{ fn.description }}</span>
          </div>
        </div>
      </div>
    </el-collapse-item>
  </el-collapse>
</template>

<script setup lang="ts">
import { computed } from 'vue'

import type { ModelInfoVO } from '@/api/permission'

/**
 * 模型图例 (SPEC_POLICY_INSPECTOR §4.1): model.conf 原文整块渲染 + functions 图例.
 * <p>原文即标准件 (PV3: model.raw 一直在合同里), 轻量着色仅区分 注释 / [section] / 正文;
 * 全部经 Vue 文本插值渲染, 无 v-html (零 XSS 面). raw 为空时回退 r/e/m 结构化行.
 */
const props = defineProps<{ model: ModelInfoVO }>()

type RawLine = { text: string }

/** 原文按行拆分 (保留空行占位, 维持 conf 视觉结构). */
const rawLines = computed<RawLine[]>(() => {
  const raw = props.model.raw
  if (!raw) {
    return []
  }
  return raw.replace(/\r\n/g, '\n').split('\n').map((text) => ({ text }))
})

function lineClass(line: RawLine): string {
  const t = line.text.trim()
  if (t.startsWith('#')) {
    return 'model-legend__line--comment'
  }
  if (t.startsWith('[') && t.endsWith(']')) {
    return 'model-legend__line--section'
  }
  return ''
}
</script>

<style scoped>
.model-legend {
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-md);
  --el-collapse-header-height: 40px;
}

.model-legend :deep(.el-collapse-item__header) {
  padding: 0 var(--sp-space-3);
}

.model-legend :deep(.el-collapse-item__wrap) {
  padding: 0 var(--sp-space-3);
}

.model-legend__title {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-space-2);
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-secondary);
}

.model-legend__badge {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-sm);
  padding: 0 var(--sp-space-1);
}

.model-legend__body {
  padding-bottom: var(--sp-space-3);
  display: flex;
  flex-direction: column;
  gap: var(--sp-space-2);
}

/* ---- 原文块 ---- */

.model-legend__raw {
  padding: var(--sp-space-2) var(--sp-space-3);
  background: var(--sp-bg-soft, var(--sp-bg-page));
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-sm);
  overflow-x: auto;
}

.model-legend__line {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-xs);
  line-height: 1.7;
  min-height: 1.7em;
  color: var(--sp-text-primary);
  white-space: pre;
}

.model-legend__line--comment {
  color: var(--sp-text-muted);
}

.model-legend__line--section {
  color: var(--sp-color-primary, #4d6bfe);
  font-weight: 600;
}

/* ---- raw 缺失兜底 (旧结构化行) ---- */

.model-legend__row {
  display: flex;
  align-items: baseline;
  gap: var(--sp-space-2);
}

.model-legend__row code {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-primary);
  word-break: break-all;
}

.model-legend__tag {
  flex-shrink: 0;
  width: 18px;
  text-align: center;
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-sm);
}

/* ---- 函数图例 (小字脚注) ---- */

.model-legend__functions {
  display: flex;
  flex-direction: column;
  gap: var(--sp-space-1);
  padding-top: var(--sp-space-2);
  border-top: 1px dashed var(--sp-divider);
}

.model-legend__fn {
  display: flex;
  align-items: baseline;
  gap: var(--sp-space-3);
}

.model-legend__fn-name {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-secondary);
  white-space: nowrap;
}

.model-legend__fn-desc {
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
}
</style>

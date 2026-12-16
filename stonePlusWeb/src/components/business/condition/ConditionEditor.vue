<template>
  <div class="condition-editor">
    <template v-if="node">
      <ConditionNodeEditor
        :node="node"
        :metadata="metadata"
        root
        @update="emitRoot"
        @remove="onClear"
      />
      <div class="condition-editor__footer">
        <el-button
          size="small"
          type="danger"
          link
          @click="onClear"
        >
          清空条件 (恢复为无条件 no_rule)
        </el-button>
      </div>
    </template>
    <template v-else>
      <div class="condition-editor__empty">
        <span class="muted">无条件 (no_rule) — 此授权恒生效</span>
        <el-button
          size="small"
          :icon="Plus"
          @click="onAdd"
        >
          添加条件
        </el-button>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { Plus } from '@element-plus/icons-vue'
import ConditionNodeEditor from './ConditionNodeEditor.vue'
import type { AttributeMetadataVO, ConditionNode } from '@/api/permission'
import { makeSimple, normalizeTree } from '@/utils/conditionTree'

/**
 * ABAC 结构化条件编辑器 (SPEC_PERMISSION_SYSTEM Phase 3).
 * <p>产出 {@code ConditionNode} 语法树 (condition_json), 禁自由文本;
 * 提交前由 {@link normalizeTree} 清洗 (空行丢弃 / 空壳拍平), 全空 = null (no_rule).
 */
const props = defineProps<{
  modelValue: ConditionNode | null
  metadata: AttributeMetadataVO | null
}>()

const emit = defineEmits<{
  'update:modelValue': [value: ConditionNode | null]
}>()

const node = computed(() => props.modelValue)

function emitRoot(next: ConditionNode) {
  emit('update:modelValue', next)
}

function onAdd() {
  emit('update:modelValue', makeSimple())
}

function onClear() {
  emit('update:modelValue', null)
}
</script>

<style scoped>
.condition-editor {
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-md);
  padding: var(--sp-space-3);
}

.condition-editor__empty {
  display: flex;
  align-items: center;
  gap: var(--sp-space-3);
}

.condition-editor__footer {
  margin-top: var(--sp-space-2);
}

.muted {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}
</style>

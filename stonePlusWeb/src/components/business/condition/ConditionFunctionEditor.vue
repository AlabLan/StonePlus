<template>
  <div class="cond-function">
    <!-- 函数选择 (白名单 = /attributes/metadata functions) -->
    <el-select
      :model-value="node.function"
      placeholder="函数"
      class="cond-function__fn"
      @update:model-value="(v: string) => onFunctionChange(v as ConditionFunctionKind)"
    >
      <el-option
        v-for="fn in functions"
        :key="fn.name"
        :label="`${fn.description} — ${fn.signature}`"
        :value="metaNameToKind(fn.name)"
      />
    </el-select>

    <!-- 属性 -->
    <el-select
      :model-value="node.attr"
      filterable
      placeholder="属性 (如 env.ip)"
      class="cond-function__attr"
      @update:model-value="(v: string) => emitNode({ attr: v })"
    >
      <el-option
        v-for="attr in metadata?.attributes ?? []"
        :key="attr.key"
        :label="`${attr.name} (${attr.key})`"
        :value="attr.key ?? ''"
      />
    </el-select>

    <!-- 参数 a -->
    <el-input
      :model-value="node.a"
      :placeholder="functionArgHint(currentFunction, 0)"
      class="cond-function__arg"
      @update:model-value="(v: string) => emitNode({ a: v })"
    />

    <!-- 参数 b (valueArgCount=2 的函数才有) -->
    <el-input
      v-if="(currentFunction?.valueArgCount ?? 2) === 2"
      :model-value="node.b ?? ''"
      :placeholder="functionArgHint(currentFunction, 1)"
      class="cond-function__arg"
      @update:model-value="(v: string) => emitNode({ b: v })"
    />

    <el-button
      text
      type="danger"
      aria-label="删除此函数"
      @click="emit('remove')"
    >
      <el-icon><Delete /></el-icon>
    </el-button>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { Delete } from '@element-plus/icons-vue'
import type {
  AttributeMetadataVO,
  ConditionFunctionCall,
  ConditionFunctionKind,
  FunctionMeta
} from '@/api/permission'
import { fnKindToMetaName, functionArgHint } from '@/utils/conditionTree'

const props = defineProps<{
  node: ConditionFunctionCall
  metadata: AttributeMetadataVO | null
}>()

const emit = defineEmits<{
  update: [node: ConditionFunctionCall]
  remove: []
}>()

const functions = computed(() => props.metadata?.functions ?? [])

const currentFunction = computed<FunctionMeta | undefined>(() =>
  functions.value.find((f) => f.name === fnKindToMetaName(props.node.function))
)

/** meta.name (aviator 名) → 前端枚举 (契约: 白名单三函数). */
function metaNameToKind(name: string | undefined): ConditionFunctionKind {
  switch (name) {
    case 'timeBetween':
      return 'TIME_BETWEEN'
    case 'dateBetween':
      return 'DATE_BETWEEN'
    default:
      return 'IP_MATCH'
  }
}

function emitNode(patch: Partial<ConditionFunctionCall>) {
  emit('update', { ...props.node, ...patch })
}

function onFunctionChange(kind: ConditionFunctionKind) {
  // 换函数 → 参数语义不同, 清空重填
  emit('update', { ...props.node, function: kind, a: '', b: undefined })
}
</script>

<style scoped>
.cond-function {
  display: flex;
  align-items: center;
  gap: var(--sp-space-2);
}

.cond-function__fn {
  width: 320px;
}

.cond-function__attr {
  width: 200px;
}

.cond-function__arg {
  width: 180px;
}
</style>

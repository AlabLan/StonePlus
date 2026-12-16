<template>
  <div
    class="cond-node"
    :class="{ 'cond-node--composite': node.type === 'COMPOSITE' }"
  >
    <!-- ============ Simple: 属性二元比较 ============ -->
    <ConditionSimpleEditor
      v-if="node.type === 'SIMPLE'"
      :node="node"
      :metadata="metadata"
      @update="(n) => emit('update', n)"
      @remove="emit('remove')"
    />

    <!-- ============ Function: 函数调用 ============ -->
    <ConditionFunctionEditor
      v-else-if="node.type === 'FUNCTION'"
      :node="node"
      :metadata="metadata"
      @update="(n) => emit('update', n)"
      @remove="emit('remove')"
    />

    <!-- ============ Composite: AND/OR 嵌套容器 ============ -->
    <template v-else>
      <div class="cond-composite__header">
        <el-radio-group
          :model-value="node.logic"
          size="small"
          @update:model-value="(v: string | number | boolean | undefined) => updateComposite({ logic: v as 'AND' | 'OR' })"
        >
          <el-radio-button value="AND">
            且 (AND)
          </el-radio-button>
          <el-radio-button value="OR">
            或 (OR)
          </el-radio-button>
        </el-radio-group>
        <span class="muted">满足{{ node.logic === 'AND' ? '全部' : '任一' }}条件</span>
        <span class="cond-composite__tools">
          <el-button
            size="small"
            text
            type="primary"
            @click="addChild('simple')"
          >+ 比较</el-button>
          <el-button
            size="small"
            text
            type="primary"
            @click="addChild('composite')"
          >+ 组合</el-button>
          <el-button
            size="small"
            text
            type="primary"
            @click="addChild('function')"
          >+ 函数</el-button>
          <el-button
            v-if="!root"
            size="small"
            text
            type="danger"
            @click="emit('remove')"
          >删除组合</el-button>
        </span>
      </div>
      <div class="cond-composite__children">
        <div
          v-for="(child, index) in node.children"
          :key="index"
          class="cond-composite__child"
        >
          <ConditionNodeEditor
            :node="child"
            :metadata="metadata"
            @update="(n) => replaceChild(index, n)"
            @remove="removeChild(index)"
          />
        </div>
        <EmptyState
          v-if="node.children.length === 0"
          compact
          description="空组合 — 用右上角按钮添加比较 / 组合 / 函数"
        />
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import EmptyState from '@/components/common/EmptyState.vue'
import ConditionSimpleEditor from './ConditionSimpleEditor.vue'
import ConditionFunctionEditor from './ConditionFunctionEditor.vue'
import type { AttributeMetadataVO, ConditionComposite, ConditionNode } from '@/api/permission'
import { makeComposite, makeFunctionCall, makeSimple } from '@/utils/conditionTree'

/**
 * 条件节点递归编辑器 — 三种节点 (SIMPLE / COMPOSITE / FUNCTION) 分发.
 * <p>不可变更新: 子编辑一律 emit 全新节点, 由父级替换 (勿就地改 prop).
 */
const props = defineProps<{
  node: ConditionNode
  metadata: AttributeMetadataVO | null
  /** true = 根节点 (不渲染"删除组合"按钮, 根的清空走外层) */
  root?: boolean
}>()

const emit = defineEmits<{
  update: [node: ConditionNode]
  remove: []
}>()

function updateComposite(patch: Partial<ConditionComposite>) {
  if (props.node.type !== 'COMPOSITE') return
  emit('update', { ...props.node, ...patch })
}

function addChild(kind: 'simple' | 'composite' | 'function') {
  if (props.node.type !== 'COMPOSITE') return
  const child: ConditionNode =
    kind === 'simple'
      ? makeSimple()
      : kind === 'composite'
        ? makeComposite(props.node.logic === 'AND' ? 'OR' : 'AND')
        : makeFunctionCall()
  emit('update', { ...props.node, children: [...props.node.children, child] })
}

function replaceChild(index: number, next: ConditionNode) {
  if (props.node.type !== 'COMPOSITE') return
  const children = props.node.children.slice()
  children[index] = next
  emit('update', { ...props.node, children })
}

function removeChild(index: number) {
  if (props.node.type !== 'COMPOSITE') return
  const children = props.node.children.slice()
  children.splice(index, 1)
  emit('update', { ...props.node, children })
}
</script>

<style scoped>
.cond-node--composite {
  border: 1px dashed var(--sp-border);
  border-radius: var(--sp-radius-md);
  padding: var(--sp-space-2) var(--sp-space-3);
  background: var(--sp-surface-canvas);
}

.cond-composite__header {
  display: flex;
  align-items: center;
  gap: var(--sp-space-2);
  margin-bottom: var(--sp-space-2);
}

.cond-composite__tools {
  margin-left: auto;
}

.cond-composite__children {
  display: flex;
  flex-direction: column;
  gap: var(--sp-space-2);
}

.cond-composite__child {
  border-left: 2px solid var(--sp-primary-soft-2, var(--sp-border));
  padding-left: var(--sp-space-2);
}

.muted {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}
</style>

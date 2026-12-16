<template>
  <div class="cond-simple">
    <!-- 属性 (按维度分组) -->
    <el-select
      :model-value="node.attr"
      filterable
      placeholder="属性"
      class="cond-simple__attr"
      @update:model-value="(v: string) => onAttrChange(v)"
    >
      <el-option-group
        v-for="dim in dimensionGroups"
        :key="dim.key"
        :label="dim.label"
      >
        <el-option
          v-for="attr in dim.attrs"
          :key="attr.key"
          :label="`${attr.name} (${attr.key})`"
          :value="attr.key ?? ''"
        />
      </el-option-group>
    </el-select>

    <!-- 算子 (按属性类型过滤) -->
    <el-select
      :model-value="node.operator"
      placeholder="算子"
      class="cond-simple__operator"
      @update:model-value="(v: string) => onOperatorChange(v as ConditionOperator)"
    >
      <el-option
        v-for="op in operators"
        :key="op"
        :label="OPERATOR_LABELS[op] ?? op"
        :value="op"
      />
    </el-select>

    <!-- 值 (按 uiComponent / 算子渲染) -->
    <template v-if="isList">
      <el-input
        :model-value="listRaw"
        placeholder="逗号分隔, 如 ADMIN, POWER_USER"
        class="cond-simple__value"
        @update:model-value="(v: string) => onListInput(v)"
      />
    </template>
    <template v-else-if="currentAttr?.uiComponent === 'SWITCH'">
      <el-switch
        :model-value="Boolean(node.value)"
        @update:model-value="(v: string | number | boolean) => emitNode({ value: Boolean(v) })"
      />
    </template>
    <template v-else-if="currentAttr?.uiComponent === 'NUMBER_INPUT'">
      <el-input-number
        :model-value="typeof node.value === 'number' ? node.value : undefined"
        :controls="false"
        class="cond-simple__value"
        @update:model-value="(v: number | undefined) => emitNode({ value: v ?? '' })"
      />
    </template>
    <template v-else-if="currentAttr?.uiComponent === 'TIME_RANGE'">
      <el-time-picker
        :model-value="timeValue"
        format="HH:mm:ss"
        value-format="HH:mm:ss"
        placeholder="时间"
        class="cond-simple__value"
        @update:model-value="(v: string | null) => emitNode({ value: v ?? '' })"
      />
    </template>
    <template v-else-if="currentAttr?.uiComponent === 'DATE_RANGE'">
      <el-date-picker
        :model-value="dateValue"
        type="datetime"
        value-format="YYYY-MM-DDTHH:mm:ss"
        placeholder="日期时间"
        class="cond-simple__value"
        @update:model-value="(v: string | null) => emitNode({ value: v ?? '' })"
      />
    </template>
    <template v-else-if="currentAttr?.uiComponent === 'SELECT'">
      <el-select
        :model-value="String(node.value ?? '')"
        filterable
        allow-create
        default-first-option
        placeholder="选择或输入"
        class="cond-simple__value"
        @update:model-value="(v: string) => emitNode({ value: v ?? '' })"
      >
        <el-option
          v-for="opt in selectOptions"
          :key="opt"
          :label="opt"
          :value="opt"
        />
      </el-select>
    </template>
    <template v-else>
      <el-input
        :model-value="String(node.value ?? '')"
        :placeholder="currentAttr?.uiComponent === 'IP_INPUT' ? 'IP / 网段' : '值'"
        class="cond-simple__value"
        @update:model-value="(v: string) => emitNode({ value: v })"
      />
    </template>

    <el-button
      text
      type="danger"
      aria-label="删除此行"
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
  AttributeMeta,
  AttributeMetadataVO,
  ConditionOperator,
  ConditionSimple,
  ConditionValue
} from '@/api/permission'
import {
  availableOperators,
  isListOperator,
  parseListValue,
  reconcileOperator,
  reconcileValue
} from '@/utils/conditionTree'

const OPERATOR_LABELS: Readonly<Partial<Record<ConditionOperator, string>>> = {
  EQ: '等于',
  NE: '不等于',
  GT: '大于',
  GE: '大于等于',
  LT: '小于',
  LE: '小于等于',
  IN: '属于',
  CONTAINS: '包含',
  STARTS_WITH: '前缀',
  ENDS_WITH: '后缀'
}

/** SELECT 属性的候选值 — 元数据不携带枚举集, 由维度知识提供 (可自由输入补充).
 *  v3: ABAC 属性白名单已去掉 user.role (SPEC §0.2 V4: user.role 列已删).
 */
const KNOWN_SELECT_OPTIONS: Readonly<Record<string, readonly string[]>> = {
  'user.status': ['PENDING_APPROVAL', 'ACTIVE', 'LOCKED']
}

const props = defineProps<{
  node: ConditionSimple
  metadata: AttributeMetadataVO | null
}>()

const emit = defineEmits<{
  update: [node: ConditionSimple]
  remove: []
}>()

const DIMENSION_LABELS: Readonly<Record<string, string>> = {
  USER: '用户静态',
  ENV_RAW: '环境原始',
  ENV_COMPUTED: '环境派生'
}

const dimensionGroups = computed(() => {
  const attrs = props.metadata?.attributes ?? []
  const groups = new Map<string, AttributeMeta[]>()
  for (const a of attrs) {
    const dim = a.dimension ?? 'USER'
    if (!groups.has(dim)) groups.set(dim, [])
    groups.get(dim)!.push(a)
  }
  return [...groups.entries()].map(([key, list]) => ({
    key,
    label: DIMENSION_LABELS[key] ?? key,
    attrs: list
  }))
})

const currentAttr = computed(
  () => props.metadata?.attributes?.find((a) => a.key === props.node.attr)
)
const operators = computed(() => availableOperators(currentAttr.value, props.metadata?.operatorsByType))
const isList = computed(() => isListOperator(props.node.operator))
const selectOptions = computed(() => KNOWN_SELECT_OPTIONS[props.node.attr] ?? [])

// IN 值: 数组显示为逗号串, 输入解析回数组
const listRaw = computed(() =>
  Array.isArray(props.node.value) ? props.node.value.map(String).join(', ') : String(props.node.value ?? '')
)

const timeValue = computed(() => (typeof props.node.value === 'string' ? props.node.value : null))
const dateValue = computed(() => (typeof props.node.value === 'string' ? props.node.value : null))

function emitNode(patch: Partial<ConditionSimple>) {
  emit('update', { ...props.node, ...patch })
}

function onAttrChange(attr: string) {
  const meta = props.metadata?.attributes?.find((a) => a.key === attr)
  const operator = reconcileOperator(meta, props.node.operator, props.metadata?.operatorsByType)
  // 换属性 → 值域清空重填 (类型语义不同, 残留值无意义)
  const value: ConditionValue = meta?.dataType === 'NUMBER' ? '' : meta?.dataType === 'BOOLEAN' ? false : ''
  emit('update', { ...props.node, attr, operator, value: reconcileValue(operator, value) })
}

function onOperatorChange(operator: ConditionOperator) {
  emit('update', { ...props.node, operator, value: reconcileValue(operator, props.node.value) })
}

function onListInput(raw: string) {
  emitNode({ value: parseListValue(raw, currentAttr.value?.dataType) })
}
</script>

<style scoped>
.cond-simple {
  display: flex;
  align-items: center;
  gap: var(--sp-space-2);
}

.cond-simple__attr {
  width: 240px;
}

.cond-simple__operator {
  width: 120px;
}

.cond-simple__value {
  width: 220px;
}
</style>

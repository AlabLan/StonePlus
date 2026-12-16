<template>
  <section class="policy-section">
    <div class="policy-section__title">
      <span class="policy-section__badge">p</span>
      <code class="policy-section__def">{{ model.policyDefinition }}</code>
      <span class="policy-section__count">{{ lines.length }} 条</span>
    </div>

    <EmptyState
      v-if="!groups.length"
      compact
      :description="emptyText"
    />

    <el-collapse
      v-else
      v-model="expanded"
      class="policy-section__groups"
    >
      <el-collapse-item
        v-for="group in groups"
        :key="group.key"
        :name="group.key"
      >
        <template #title>
          <div class="policy-group__head">
            <code class="policy-group__key">{{ group.key }}</code>
            <span
              v-if="group.name"
              class="policy-group__name"
            >· {{ group.name }}</span>
            <span class="policy-group__count">{{ group.lines.length }} 条</span>
            <el-tag
              v-if="group.hasGlobalWildcard"
              type="danger"
              size="small"
              effect="plain"
            >
              ⚠ 全局通配
            </el-tag>
          </div>
        </template>
        <el-table
          :data="group.lines"
          size="small"
          :row-class-name="rowClassName"
          class="policy-group__table"
        >
          <el-table-column
            v-for="col in columns"
            :key="col.token"
            :min-width="col.token === groupToken ? 200 : 170"
          >
            <template #header>
              <div class="policy-col__head">
                <code class="policy-col__token">{{ col.token }}</code>
                <span class="policy-col__label">{{ col.labelZh }}</span>
              </div>
            </template>
            <template #default="scope">
              <!-- 防御: el-table 首趟布局探测会用空对象走一次插槽, 非契约行直接跳过 -->
              <template v-if="isRenderableRow(scope?.row)">
                <PolicyCell
                  v-if="rendererFor(col.token)"
                  :render="rendererFor(col.token)!"
                  :line="scope.row as PolicyLineView"
                />
                <span
                  v-else
                  class="policy-cell__mono"
                >{{ tokenValueOf(scope.row as PolicyLineView, col.token) || '—' }}</span>
              </template>
            </template>
          </el-table-column>
        </el-table>
      </el-collapse-item>
    </el-collapse>
  </section>
</template>

<script setup lang="ts">
import { computed, defineComponent, h, ref, watch, type PropType } from 'vue'
import EmptyState from '@/components/common/EmptyState.vue'
import type { ModelInfoVO, PolicyLineView } from '@/api/permission'
import {
  buildPolicyColumns,
  diffKeyOf,
  diffRowClass,
  groupColumnOf,
  tokenValueOf,
  type DiffRowKind
} from './policyColumns'
import { rendererFor, tokenRowClass, type PolicyCellRenderer } from './policyRenderers'

/**
 * [p] 分区 — 模型驱动表格 (SPEC_POLICY_INSPECTOR §4.2).
 *
 * <p>PV3 硬约束: 列完全由 policyColumns 派生 (列序 = token 序),
 * 单元格经 policyRenderers 注册表分发, 未知 token mono 兜底 —
 * 本组件内不出现 sub/obj/rule/eft 字面量.
 */

/** 渲染函数 → 模板的薄壳 (注册表分发, 无业务逻辑). */
const PolicyCell = defineComponent({
  name: 'PolicyCell',
  props: {
    render: { type: Function as PropType<PolicyCellRenderer>, required: true },
    line: { type: Object as PropType<PolicyLineView>, required: true }
  },
  setup(props) {
    return () => h('span', { class: 'policy-cell' }, [props.render(props.line)])
  }
})

const props = withDefaults(
  defineProps<{
    model: ModelInfoVO
    lines: PolicyLineView[]
    /** diff 键 → 三态 (PV6 只染色不重算); null = 非差异态无染色. */
    diffKindOf?: ((key: string) => DiffRowKind | null) | null
    emptyText?: string
  }>(),
  { diffKindOf: null, emptyText: '本口径下无策略行' }
)

/** el-table 布局探测 pass 会给空对象行 — 契约行必有 _display (SPEC §1.1), 据此过滤. */
function isRenderableRow(row: unknown): row is PolicyLineView {
  return !!row && typeof row === 'object' && '_display' in (row as object)
}

const columns = computed(() => buildPolicyColumns(props.model.policyTokens ?? []))
const groupToken = computed(() => groupColumnOf(columns.value)?.token ?? null)

interface PolicyGroup {
  key: string
  name: string | null
  lines: PolicyLineView[]
  hasGlobalWildcard: boolean
}

const groups = computed<PolicyGroup[]>(() => {
  const gToken = groupToken.value
  const map = new Map<string, PolicyLineView[]>()
  for (const line of props.lines) {
    const key = gToken ? tokenValueOf(line, gToken) : '(全部)'
    const bucket = map.get(key) ?? []
    bucket.push(line)
    map.set(key, bucket)
  }
  return [...map.entries()].map(([key, lines]) => ({
    key,
    name: lines[0]?._display?.subName ?? null,
    lines,
    hasGlobalWildcard: lines.some((l) => l._display?.objWildcard === 'GLOBAL')
  }))
})

const expanded = ref<string[]>([])
watch(
  groups,
  (gs) => {
    expanded.value = gs.map((g) => g.key)
  },
  { immediate: true }
)

function rowClassName({ row }: { row: PolicyLineView }): string {
  const classes: string[] = []
  const diffKind = props.diffKindOf?.(diffKeyOf(row, props.model.policyTokens ?? []))
  const diffCls = diffRowClass(diffKind ?? null)
  if (diffCls) classes.push(diffCls)
  for (const col of columns.value) {
    const cls = tokenRowClass(col.token, row)
    if (cls) classes.push(cls)
  }
  return classes.join(' ')
}
</script>

<style scoped>
.policy-section__title {
  display: flex;
  align-items: center;
  gap: var(--sp-space-2);
  margin-bottom: var(--sp-space-2);
}

.policy-section__badge {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-sm);
  padding: 0 var(--sp-space-1);
}

.policy-section__def {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
}

.policy-section__count {
  margin-left: auto;
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
}

.policy-section__groups {
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-md);
  --el-collapse-header-height: 40px;
}

.policy-section__groups :deep(.el-collapse-item__header) {
  padding: 0 var(--sp-space-3);
}

.policy-section__groups :deep(.el-collapse-item__wrap) {
  padding: 0 var(--sp-space-3);
}

.policy-group__head {
  display: flex;
  align-items: center;
  gap: var(--sp-space-2);
  font-size: var(--sp-font-size-sm);
}

.policy-group__key {
  font-family: var(--sp-font-mono, monospace);
  color: var(--sp-text-primary);
}

.policy-group__name {
  color: var(--sp-text-secondary);
}

.policy-group__count {
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
}

.policy-group__table {
  margin-bottom: var(--sp-space-3);
}

.policy-col__head {
  display: flex;
  flex-direction: column;
  line-height: 1.3;
}

.policy-col__token {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-primary);
}

.policy-col__label {
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
}

.policy-cell__mono {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-secondary);
  word-break: break-all;
}
</style>

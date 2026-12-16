<template>
  <section class="g-section">
    <div class="g-section__title">
      <span class="g-section__badge">g</span>
      <code class="g-section__def">{{ model.roleDefinition }}</code>
      <span class="g-section__count">{{ effectiveG.length }} 条</span>
    </div>

    <!-- PV5: g === null (快照口径) → 空态 + 「叠加当前 g 行参考」语义开关 -->
    <template v-if="g === null">
      <div class="g-section__empty">
        <el-alert
          type="info"
          :closable="false"
          title="快照不含 g 行 — D10: 继承/绑定直改直生效, 不进草稿也不进快照"
        />
        <label class="g-section__overlay-toggle">
          <el-switch v-model="overlayOn" />
          叠加当前 g 行 (PUBLISHED) 作为参考
        </label>
      </div>
      <template v-if="overlayOn">
        <el-alert
          v-if="!overlayRows.length"
          type="warning"
          :closable="false"
          class="g-section__overlay-note"
          title="当前生效集无 g 行可叠加"
        />
        <template v-else>
          <div class="g-section__overlay-note muted">
            以下为「当前 PUBLISHED」参考行 (非快照内容):
          </div>
          <GTabs
            :rows="overlayRows"
            reference
          />
        </template>
      </template>
    </template>

    <template v-else>
      <EmptyState
        v-if="!g.length"
        compact
        description="当前口径无继承/绑定行"
      />
      <GTabs
        v-else
        :rows="g"
      />
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, defineComponent, h, ref } from 'vue'
import { ElTabPane, ElTabs, ElTable, ElTableColumn, ElTag } from 'element-plus'
import EmptyState from '@/components/common/EmptyState.vue'
import type { GLineView, ModelInfoVO } from '@/api/permission'

/**
 * [g] 分区 (SPEC_POLICY_INSPECTOR §4.1): tabs 角色继承 | 用户绑定.
 * <p>g === null = 快照口径 (PV5): 空态如实标注 + 「叠加当前 g 行参考」语义
 * 接口 (overlayG prop) — 可读性补充, 不破"g 永不进时光机"的 D10 语义.
 */
const props = withDefaults(
  defineProps<{
    model: ModelInfoVO
    g: GLineView[] | null
    /** 叠加参考数据源 (调用方另取当前 PUBLISHED g; 快照预览时由页面注入). */
    overlayG?: GLineView[] | null
  }>(),
  { overlayG: null }
)

const overlayOn = ref(false)
const overlayRows = computed(() => props.overlayG ?? [])
const effectiveG = computed(() => (props.g ?? (overlayOn.value ? overlayRows.value : [])))

function subjectLabel(line: GLineView): string {
  // 用户绑定优先 userName, 角色继承取 subjectName; 已删主体 null → "已删除"
  const name =
    line.kind === 'USER_BINDING' ? line._display.userName : line._display.subjectName
  return name ?? '已删除'
}

/** g 行 tables (继承 / 绑定两个 tab; reference = 参考叠加态染色提示). */
const GTabs = defineComponent({
  name: 'GTabs',
  props: {
    rows: { type: Array as () => GLineView[], required: true },
    reference: { type: Boolean, default: false }
  },
  setup(p) {
    const inheritRows = computed(() =>
      p.rows.filter((r) => r.kind === 'ROLE_INHERIT')
    )
    const bindingRows = computed(() =>
      p.rows.filter((r) => r.kind === 'USER_BINDING')
    )
    const renderTable = (rows: GLineView[]) =>
      h(ElTable, { data: rows, size: 'small' }, () => [
        h(
          ElTableColumn,
          { label: '主体', minWidth: 220 },
          {
            default: ({ row }: { row: GLineView }) =>
              h('span', { class: 'g-cell__line' }, [
                h('span', { class: 'g-cell__name' }, subjectLabel(row)),
                h('code', { class: 'g-cell__mono' }, row.subject)
              ])
          }
        ),
        h(
          ElTableColumn,
          { label: '继承自 / 绑定角色', minWidth: 220 },
          {
            default: ({ row }: { row: GLineView }) =>
              h('span', { class: 'g-cell__line' }, [
                h('span', { class: 'g-cell__name' }, row._display.roleName ?? '—'),
                h('code', { class: 'g-cell__mono' }, row.role),
                p.reference
                  ? h(ElTag, { size: 'small', type: 'info', effect: 'plain' }, () => '参考')
                  : null
              ])
          }
        )
      ])
    return () =>
      h(ElTabs, { class: 'g-section__tabs' }, () => [
        h(
          ElTabPane,
          { label: `角色继承 (${inheritRows.value.length})`, name: 'inherit' },
          () => renderTable(inheritRows.value)
        ),
        h(
          ElTabPane,
          { label: `用户绑定 (${bindingRows.value.length})`, name: 'binding' },
          () => renderTable(bindingRows.value)
        )
      ])
  }
})
</script>

<style scoped>
.g-section__title {
  display: flex;
  align-items: center;
  gap: var(--sp-space-2);
  margin-bottom: var(--sp-space-2);
}

.g-section__badge {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-sm);
  padding: 0 var(--sp-space-1);
}

.g-section__def {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
}

.g-section__count {
  margin-left: auto;
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
}

.g-section__empty {
  display: flex;
  align-items: center;
  gap: var(--sp-space-3);
  margin-bottom: var(--sp-space-3);
  flex-wrap: wrap;
}

.g-section__empty .el-alert {
  flex: 1;
  min-width: 280px;
}

.g-section__overlay-toggle {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-space-2);
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-secondary);
  white-space: nowrap;
}

.g-section__overlay-note {
  margin-bottom: var(--sp-space-2);
}

.g-cell__line {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-space-2);
}

.g-cell__mono {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-secondary);
}

.muted {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}
</style>

<template>
  <div class="policy-view">
    <!-- ============ 工具条: 口径 + 视图 + 搜索 + 复制/导出 ============ -->
    <div class="policy-view__toolbar">
      <el-radio-group
        :model-value="scope"
        size="small"
        @update:model-value="(v: string | number | boolean | undefined) => scope = v as PolicyScopeKey"
      >
        <el-radio-button value="published">
          {{ scopeName('published') }}
        </el-radio-button>
        <el-radio-button
          value="draft"
          :disabled="!p.draft"
        >
          {{ scopeName('draft') }}
        </el-radio-button>
        <el-radio-button
          value="diff"
          :disabled="!diffKeys"
        >
          {{ scopeName('diff') }}
        </el-radio-button>
      </el-radio-group>

      <el-radio-group
        v-model="viewMode"
        size="small"
      >
        <el-radio-button value="structure">
          结构
        </el-radio-button>
        <el-radio-button value="text">
          文本
        </el-radio-button>
      </el-radio-group>

      <el-input
        v-model="search"
        size="small"
        clearable
        placeholder="搜索 (任意字段)"
        class="policy-view__search"
      />

      <label
        v-if="scope === 'diff'"
        class="policy-view__only-changed"
      >
        <el-switch
          v-model="onlyChanged"
          size="small"
        />
        仅看差异
      </label>

      <span class="policy-view__actions">
        <el-button
          size="small"
          @click="onCopy"
        >
          复制
        </el-button>
        <el-button
          size="small"
          @click="onExportTxt"
        >
          导出 .txt
        </el-button>
        <el-button
          size="small"
          @click="onExportJson"
        >
          导出 .json
        </el-button>
      </span>
    </div>

    <!-- ============ [model] 图例 (折叠卡) ============ -->
    <ModelLegend :model="model" />

    <!-- ============ 差异色例 / 草稿空态提示 ============ -->
    <div
      v-if="scope === 'diff'"
      class="policy-view__diff-legend"
    >
      <span class="policy-view__diff-chip policy-view__diff-chip--add">新增 +{{ diffKeys?.added.length ?? 0 }}</span>
      <span class="policy-view__diff-chip policy-view__diff-chip--remove">移除 −{{ diffKeys?.removed.length ?? 0 }}</span>
      <span class="policy-view__diff-chip policy-view__diff-chip--modify">变更 ~{{ diffKeys?.modified.length ?? 0 }}</span>
      <span class="muted">{{ meta?.diffLabel ?? '' }}</span>
    </div>

    <!-- ============ 结构视图 ============ -->
    <template v-if="viewMode === 'structure'">
      <PolicySection
        :model="model"
        :lines="visibleLines"
        :diff-kind-of="scope === 'diff' ? diffKindOf : null"
        :empty-text="pEmptyText"
      />
      <GSection
        :model="model"
        :g="g"
        :overlay-g="overlayG"
      />
    </template>

    <!-- ============ 文本视图 (PV7 单向出口) ============ -->
    <template v-else>
      <pre class="policy-view__text">{{ textView }}</pre>
    </template>

    <!-- ============ [meta] 口径来源 · 行数 · 时间 · checksum/备注 ============ -->
    <div
      v-if="meta"
      class="policy-view__meta"
    >
      <span v-if="meta.source">{{ meta.source }}</span>
      <span>行数 {{ visibleLines.length }}</span>
      <span v-if="meta.time">
        <TimeDisplay :iso="meta.time" />
      </span>
      <span
        v-if="meta.checksum"
        class="policy-view__meta-checksum"
      >checksum: {{ meta.checksum }}</span>
      <span v-if="meta.remark">备注: {{ meta.remark }}</span>
      <span v-if="meta.extra">{{ meta.extra }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import ModelLegend from './ModelLegend.vue'
import PolicySection from './PolicySection.vue'
import GSection from './GSection.vue'
import { diffKeyOf, diffKindOfKey, type DiffRowKind } from './policyColumns'
import { buildPolicyText } from './policyText'
import type { PolicyDualSource, PolicyScopeKey, PolicyViewMeta } from './types'
import type { GLineView, ModelInfoVO, PolicyDiff, PolicyLineView } from '@/api/permission'
import { copyToClipboard } from '@/composables/useClipboard'
import { downloadBlob } from '@/utils/download'

/**
 * CasbinPolicyView — 策略视图渲染内核 (SPEC_POLICY_INSPECTOR §4.1-4.3).
 *
 * <p>PV1 纯只读观察层: <b>无 emit / 无写入态</b> — 编辑动作一律走既有
 * 草稿/发布通道, 由页面接线层 (RolePermissionView) 发起.
 * <p>PV2 三口径同源: 组件不感知数据是活的 (policy-view) 还是冻的 (快照),
 * 差异仅在 g 与 diffKeys 的缺席方式.
 */

const props = withDefaults(
  defineProps<{
    model: ModelInfoVO
    p: PolicyDualSource
    /** null = 快照口径 (PV5, GSection 空态 + 叠加参考). */
    g: GLineView[] | null
    /** 「叠加当前 g 行参考」数据源 (页面另取当前 PUBLISHED g 注入). */
    overlayG?: GLineView[] | null
    /** PV6 后端预计算 diff 键集 (无差异口径 = null, 差异 segmented 禁用). */
    diffKeys?: PolicyDiff | null
    meta?: PolicyViewMeta | null
    /** 预置口径 (「高级预览」/ 快照预览默认差异态走这里). */
    initialScope?: PolicyScopeKey
    /** 快照语境覆盖口径名 (如 { published: '快照内容' }). */
    scopeNames?: Partial<Record<PolicyScopeKey, string>>
  }>(),
  {
    overlayG: null,
    diffKeys: null,
    meta: null,
    initialScope: 'published',
    scopeNames: () => ({})
  }
)

const SCOPE_NAME_DEFAULTS: Record<PolicyScopeKey, string> = {
  published: '生效',
  draft: '草稿',
  diff: '差异'
}

function scopeName(key: PolicyScopeKey): string {
  return props.scopeNames?.[key] ?? SCOPE_NAME_DEFAULTS[key]
}

const scope = ref<PolicyScopeKey>(props.initialScope)
const viewMode = ref<'structure' | 'text'>('structure')
const search = ref('')
const onlyChanged = ref(false)

// ---- 口径 → 行集 (PV4: hasDraft=false 时草稿空态, 不回退 PUBLISHED) ----

const draftUnavailable = computed(() => !props.p.draft)
const draftEmpty = computed(() => !!props.p.draft && !props.p.draft.hasDraft)

const scopeLines = computed<PolicyLineView[]>(() => {
  if (scope.value === 'draft') {
    if (draftUnavailable.value || draftEmpty.value) return []
    return props.p.draft?.p ?? []
  }
  if (scope.value === 'diff') {
    // 全量行 = 主口径 (草稿优先, PV5 草稿 = 草稿 p + PUBLISHED g; 无草稿 = 生效集)
    // + REMOVED 键对应的行 (内容从生效集补). 快照口径 secondary 不可得 → 仅计数.
    const primary =
      props.p.draft && props.p.draft.hasDraft ? (props.p.draft.p ?? []) : props.p.published
    const removedKeys = new Set(props.diffKeys?.removed ?? [])
    const primaryKeys = new Set(
      primary.map((l) => diffKeyOf(l, props.model.policyTokens ?? []))
    )
    const removedRows = props.p.published.filter(
      (l) =>
        removedKeys.has(diffKeyOf(l, props.model.policyTokens ?? [])) &&
        !primaryKeys.has(diffKeyOf(l, props.model.policyTokens ?? []))
    )
    return [...primary, ...removedRows]
  }
  return props.p.published
})

const diffKindOf = (key: string): DiffRowKind | null => diffKindOfKey(key, props.diffKeys)

const pEmptyText = computed(() => {
  if (scope.value === 'draft') {
    if (draftUnavailable.value) return '本数据来源不含草稿口径 (快照场景)'
    if (draftEmpty.value) return '草稿区为空, 无未发布变更'
  }
  if (scope.value === 'diff' && !onlyChanged.value) return '本口径下无策略行'
  if (scope.value === 'diff') return '无差异行'
  return search.value.trim() ? '无匹配行' : '本口径下无策略行'
})

// ---- 搜索 (任意字段 contains; 分组内生效) ----

function lineMatches(line: PolicyLineView, q: string): boolean {
  const lower = q.toLowerCase()
  const d = line._display ?? ({} as PolicyLineView['_display'])
  return props.model.policyTokens.some((t) => {
    const raw = (line as unknown as Record<string, unknown>)[t]
    return typeof raw === 'string' && raw.toLowerCase().includes(lower)
  }) ||
    (d.subName ?? '').toLowerCase().includes(lower) ||
    (d.objName ?? '').toLowerCase().includes(lower)
}

const filteredLines = computed<PolicyLineView[]>(() => {
  const q = search.value.trim()
  let lines = scopeLines.value
  if (q) lines = lines.filter((l) => lineMatches(l, q))
  if (scope.value === 'diff' && onlyChanged.value) {
    lines = lines.filter(
      (l) => diffKindOf(diffKeyOf(l, props.model.policyTokens ?? [])) !== null
    )
  }
  return lines
})

const visibleLines = computed(() => filteredLines.value)

// ---- 文本视图 / 复制 / 导出 ----

const textView = computed(() =>
  buildPolicyText({
    scopeLabel: scopeName(scope.value),
    policyTokens: props.model.policyTokens ?? [],
    lines: filteredLines.value,
    g: props.g,
    note: props.meta?.source ?? null
  })
)

function onCopy() {
  copyToClipboard(textView.value)
}

function onExportTxt() {
  downloadBlob(new Blob([textView.value], { type: 'text/plain;charset=utf-8' }), 'policy-view.txt')
}

function onExportJson() {
  const payload = {
    scope: scope.value,
    meta: props.meta,
    diff: props.diffKeys,
    lines: filteredLines.value,
    g: props.g
  }
  downloadBlob(
    new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json;charset=utf-8' }),
    'policy-view.json'
  )
}
</script>

<style scoped>
.policy-view {
  display: flex;
  flex-direction: column;
  gap: var(--sp-space-3);
}

.policy-view__toolbar {
  display: flex;
  align-items: center;
  gap: var(--sp-space-3);
  flex-wrap: wrap;
}

.policy-view__search {
  max-width: 240px;
}

.policy-view__only-changed {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-space-1);
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-secondary);
  white-space: nowrap;
}

.policy-view__actions {
  margin-left: auto;
  display: inline-flex;
  gap: var(--sp-space-1);
}

.policy-view__diff-legend {
  display: flex;
  align-items: center;
  gap: var(--sp-space-2);
  font-size: var(--sp-font-size-xs);
}

.policy-view__diff-chip {
  display: inline-flex;
  align-items: center;
  padding: 1px var(--sp-space-2);
  border-radius: var(--sp-radius-sm);
  border: 1px solid transparent;
}

.policy-view__diff-chip--add {
  color: var(--sp-success-strong);
  background: var(--sp-success-soft);
  border-color: var(--sp-success);
}

.policy-view__diff-chip--remove {
  color: var(--sp-danger-strong);
  background: var(--sp-danger-soft);
  border-color: var(--sp-danger);
}

.policy-view__diff-chip--modify {
  color: var(--sp-warning-strong);
  background: var(--sp-warning-soft);
  border-color: var(--sp-warning);
}

.policy-view__text {
  margin: 0;
  padding: var(--sp-space-3);
  background: var(--sp-surface-raised);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-md);
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-secondary);
  white-space: pre-wrap;
  word-break: break-all;
  max-height: 60vh;
  overflow: auto;
}

.policy-view__meta {
  display: flex;
  align-items: center;
  gap: var(--sp-space-3);
  flex-wrap: wrap;
  padding-top: var(--sp-space-2);
  border-top: 1px dashed var(--sp-divider);
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
}

.policy-view__meta-checksum {
  font-family: var(--sp-font-mono, monospace);
}

.muted {
  color: var(--sp-text-muted);
}
</style>

<!-- 跨子组件共享样式 (h() 渲染函数 / el-table 行类无法命中 scoped, 统一以 policy- 前缀防碰撞) -->
<style>
.policy-cell {
  display: inline-flex;
}

.policy-cell__line {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-space-2);
  flex-wrap: wrap;
}

.policy-cell__mono {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-primary);
  word-break: break-all;
}

.policy-cell__dim {
  color: var(--sp-text-muted);
}

.policy-cell__sub-name,
.policy-cell__obj-name {
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-primary);
}

.policy-cell__sub-name--deleted {
  color: var(--sp-danger);
}

.policy-cell__no-rule {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}

.policy-cell__cond-chip {
  display: inline-flex;
  align-items: center;
  padding: 0 var(--sp-space-1);
  border-radius: var(--sp-radius-sm);
  border: 1px solid var(--sp-warning);
  color: var(--sp-warning-strong);
  background: var(--sp-warning-soft);
  font-size: var(--sp-font-size-xs);
  cursor: default;
}

.g-cell__name {
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-primary);
}

/* diff 行染色 (PV6 只染色不重算) + deny 行强调 */
.policy-row--add > td {
  background: var(--sp-success-soft) !important;
}

.policy-row--remove > td {
  background: var(--sp-danger-soft) !important;
}

.policy-row--modify > td {
  background: var(--sp-warning-soft) !important;
}

.policy-row--deny > td {
  background: color-mix(in srgb, var(--sp-danger-soft) 40%, transparent);
}
</style>

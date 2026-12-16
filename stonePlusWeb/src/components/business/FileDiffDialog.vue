<template>
  <el-dialog
    :model-value="modelValue"
    :title="title"
    width="min(1500px, 96vw)"
    top="3vh"
    append-to-body
    :close-on-click-modal="false"
    @update:model-value="onVisibleChange"
    @opened="onOpened"
    @closed="onClosed"
  >
    <div class="diff-toolbar">
      <div class="diff-toolbar__stats">
        <span class="diff-toolbar__count">{{ countLabel }}</span>
        <span
          v-if="deltaText"
          class="diff-toolbar__delta"
        >{{ deltaText }}</span>
        <span
          v-if="imprecise"
          class="diff-toolbar__warn"
        >文件较大，差异为快速比对结果</span>
      </div>
      <div class="diff-toolbar__nav">
        <el-button
          size="small"
          :disabled="chunks.length === 0"
          @click="goPrev"
        >
          上一处
        </el-button>
        <el-button
          size="small"
          :disabled="chunks.length === 0"
          @click="goNext"
        >
          下一处
        </el-button>
      </div>
    </div>

    <div class="diff-heads">
      <div class="diff-heads__cell">
        {{ leftLabel }}
      </div>
      <div class="diff-heads__cell">
        {{ rightLabel }}
      </div>
    </div>

    <div
      ref="hostEl"
      class="diff-body"
    />

    <template #footer>
      <div class="diff-foot">
        <span class="diff-foot__hint">
          点差异块中间的箭头 = 采用左侧版本，撤销这一处改动；关掉本窗口后回到编辑器，点「保存」才会写入远端。
        </span>
        <el-button
          type="primary"
          @click="close"
        >
          关闭
        </el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import type { Extension } from '@codemirror/state'
import { EditorView, lineNumbers } from '@codemirror/view'
import { defaultHighlightStyle, syntaxHighlighting } from '@codemirror/language'
import { MergeView, getChunks, goToNextChunk, goToPreviousChunk } from '@codemirror/merge'
import {
  chunkIndexAt,
  chunkLabel,
  countLineDelta,
  deltaLabel,
  hasImpreciseChunk,
  type DiffChunkSpan,
  type DiffLineDelta
} from '@/utils/diffChunks'

/**
 * 差异对比窗口 (V13.4 PR-2) — 与「保存」同级的独立动作。
 *
 * 左 = 参照版本 (打开时的原始文件 / 冲突时的远端最新, 只读), 右 = 我的修改。
 * 用户流程: 改一点 → 对比 → 点箭头撤销某几处 → 关窗口回编辑器继续改 → 最后才保存。
 *
 * 三条实现要点:
 * <ol>
 *   <li>{@code revertControls: 'a-to-b'} = 点箭头时把**左侧**内容写入右侧
 *       (merge 内部: {@code revertToA = revertControls === 'b-to-a'}, 取反即从左取内容), 正是「采用原始」</li>
 *   <li>两侧都是 {@code editable: false} —— 但撤销箭头仍然可用: 它走的是程序化 dispatch,
 *       editable 只挡用户输入。刻意不加 {@code EditorState.readOnly} (那是状态层只读, 可能连程序化写入一起挡掉)</li>
 *   <li>MergeView 必须等对话框可见后再建 (@opened) —— 隐藏容器测不到行高,
 *       间距会全错; 容器需要显式高度 + overflow, 包本身不带</li>
 * </ol>
 *
 * 关闭时若右侧(我的修改)相对打开时变了, 通过 {@code apply} 交回编辑器 —— 由父组件
 * 决定怎么写回 (单一写入口), 这里不直接碰编辑器实例。
 */
const props = defineProps<{
  modelValue: boolean
  title: string
  /** 左侧参照版本说明 (如「打开时的原始文件」/「远端最新版本」) */
  leftLabel: string
  /** 右侧对照版本说明 (如「我的修改」) */
  rightLabel: string
  leftText: string
  rightText: string
  /** 语法高亮扩展 (与编辑器同一份) — 不传则纯文本 */
  language?: Extension | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  /** 关闭时右侧最终内容 ≠ 打开时 → 交回编辑器应用 (仍未保存) */
  (e: 'apply', text: string): void
}>()

const hostEl = ref<HTMLElement | null>(null)
const chunks = ref<DiffChunkSpan[]>([])
const currentIndex = ref(-1)
const delta = ref<DiffLineDelta>({ added: 0, removed: 0 })

let mergeView: MergeView | null = null
let refreshTimer: ReturnType<typeof setTimeout> | null = null
let finalized = false
/** 打开后是否已自动跳到第一处差异 (差异块是异步算出来的, 见 refreshFromView) */
let autoNavigated = false

const countLabel = computed(() => chunkLabel(currentIndex.value, chunks.value.length))
const deltaText = computed(() => deltaLabel(delta.value))
const imprecise = computed(() => hasImpreciseChunk(chunks.value))

/** 只读展示 + 同一份语法高亮 (与编辑器视觉一致); 只有 B 侧需要监听变化 (撤销后刷新计数) */
function paneExtensions(withListener = false): Extension[] {
  const ext: Extension[] = [
    lineNumbers(),
    EditorView.editable.of(false),
    syntaxHighlighting(defaultHighlightStyle, { fallback: true })
  ]
  if (props.language) ext.push(props.language)
  if (withListener) {
    ext.push(
      EditorView.updateListener.of((u) => {
        if (u.docChanged || u.selectionSet) refreshSoon()
      })
    )
  }
  return ext
}

/** 自定义撤销控件: 包负责打 data-chunk 与定位, 这里只管长相 (默认是 ⇜/⇝ 字符) */
function renderRevertControl(): HTMLElement {
  const el = document.createElement('button')
  el.type = 'button'
  el.className = 'sp-diff-revert'
  el.title = '采用左侧版本（撤销这一处改动）'
  el.setAttribute('aria-label', el.title)
  el.innerHTML
    = '<svg viewBox="0 0 12 12" width="10" height="10" aria-hidden="true">'
    + '<path d="M9 6H3.4M5.6 3.4L3 6l2.6 2.6" fill="none" stroke="currentColor"'
    + ' stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round"/></svg>'
  return el
}

function onVisibleChange(v: boolean) {
  emit('update:modelValue', v)
}

function close() {
  emit('update:modelValue', false)
}

async function onOpened() {
  finalized = false
  autoNavigated = false
  await nextTick()
  if (!hostEl.value) return
  mergeView = new MergeView({
    a: { doc: props.leftText, extensions: paneExtensions() },
    b: { doc: props.rightText, extensions: paneExtensions(true) },
    parent: hostEl.value,
    orientation: 'a-b',
    revertControls: 'a-to-b',
    collapseUnchanged: { margin: 3, minSize: 6 },
    renderRevertControl
  })
  refreshFromView()
  // 差异块由 measure() 通过 setChunks effect 写进 state (rAF 异步), 构造完立刻读是空的 ——
  // 也不会有 updateListener 回调 (那次 update 既非 docChanged 也非 selectionSet), 必须自己再读一次
  refreshSoon()
}

function onClosed() {
  const applied = mergeView?.b.state.doc.toString()
  teardown()
  if (!finalized) {
    finalized = true
    if (applied != null && applied !== props.rightText) {
      emit('apply', applied)
    }
  }
}

function teardown() {
  if (refreshTimer) {
    clearTimeout(refreshTimer)
    refreshTimer = null
  }
  mergeView?.destroy()
  mergeView = null
  chunks.value = []
  currentIndex.value = -1
  delta.value = { added: 0, removed: 0 }
}

onBeforeUnmount(teardown)

/** 位置 → 行号 (越界钳制: chunk.toX 允许指向文档末尾之外) */
function lineResolver(doc: { length: number; lineAt: (pos: number) => { number: number } }) {
  return (pos: number) => doc.lineAt(Math.max(0, Math.min(pos, doc.length))).number
}

/** 从 MergeView 读回差异块 / 光标所在块 / 增删行数 */
function refreshFromView() {
  if (!mergeView) return
  const docA = mergeView.a.state.doc
  const docB = mergeView.b.state.doc
  const raw = getChunks(mergeView.b.state)?.chunks ?? []
  chunks.value = raw.map((c) => ({
    fromA: c.fromA,
    toA: c.toA,
    fromB: c.fromB,
    toB: c.toB,
    precise: c.precise
  }))
  delta.value = countLineDelta(chunks.value, lineResolver(docA), lineResolver(docB))
  const idx = chunkIndexAt(chunks.value, mergeView.b.state.selection.main.head)
  if (idx >= 0) currentIndex.value = idx
  // 第一次真读到差异时自动跳到第一处 — 差异常在文件中段, 停在顶部等于让用户自己找
  if (!autoNavigated && chunks.value.length > 0) {
    autoNavigated = true
    goNext()
  }
}

/** 差异块由 merge 在 measure 阶段重算 (撤销后不是同步就绪) — 落后一点再读 */
function refreshSoon() {
  if (refreshTimer) clearTimeout(refreshTimer)
  refreshTimer = setTimeout(() => {
    refreshTimer = null
    refreshFromView()
  }, 60)
}

function goNext() {
  if (!mergeView) return
  goToNextChunk(mergeView.b)
  refreshFromView()
}

function goPrev() {
  if (!mergeView) return
  goToPreviousChunk(mergeView.b)
  refreshFromView()
}
</script>

<style scoped>
.diff-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 8px;
}

.diff-toolbar__stats {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.diff-toolbar__count {
  color: var(--el-text-color-primary);
  font-weight: 500;
}

.diff-toolbar__delta {
  font-family: monospace;
}

.diff-toolbar__warn {
  color: var(--el-color-warning);
}

.diff-heads {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 26px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.diff-heads__cell {
  padding: 4px 10px;
  border: 1px solid var(--el-border-color-lighter);
  border-bottom: none;
  border-radius: 4px 4px 0 0;
  background: var(--el-fill-color-light);
}

.diff-body :deep(.cm-mergeView) {
  height: 58vh;
  overflow: auto;
  border: 1px solid var(--el-border-color);
  border-radius: 0 0 4px 4px;
  font-size: 13px;
}

.diff-body :deep(.cm-scroller) {
  font-family: 'SF Mono', Menlo, Consolas, 'Courier New', monospace;
  line-height: 1.55;
}

.diff-body :deep(.cm-merge-revert button) {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  padding: 0;
  border: 1px solid var(--el-border-color);
  border-radius: 50%;
  background: var(--el-bg-color);
  color: var(--el-text-color-secondary);
  cursor: pointer;
}

.diff-body :deep(.cm-merge-revert button:hover) {
  border-color: var(--el-color-primary);
  color: var(--el-color-primary);
}

.diff-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.diff-foot__hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  text-align: left;
}
</style>

<template>
  <el-dialog
    :model-value="modelValue"
    :title="dialogTitle"
    width="min(1200px, 90vw)"
    top="4vh"
    :fullscreen="fullscreen"
    :close-on-click-modal="false"
    @update:model-value="onVisibleChange"
    @closed="onClosed"
  >
    <template #header>
      <div class="tail-head">
        <span class="tail-head__title">{{ dialogTitle }}</span>
        <el-button
          size="small"
          text
          :icon="fullscreen ? ScaleToOriginal : FullScreen"
          @click="toggleFullscreen"
        >
          {{ fullscreen ? '还原' : '最大化' }}
        </el-button>
      </div>
    </template>

    <div
      v-loading="loading"
      class="tail-body"
      :class="{ 'tail-body--fullscreen': fullscreen }"
    >
      <!-- 加载失败 (二进制 / 类型未知) — 给用户下一步出路而不是干巴巴报错 -->
      <el-result
        v-if="loadError"
        icon="warning"
        :title="loadError"
      >
        <template #extra>
          <el-button
            v-if="!elevated"
            type="primary"
            @click="$emit('request-download', path ?? '')"
          >
            下载到本地处理
          </el-button>
          <span
            v-else
            class="tail-hint-inline"
          >高权限通道不支持下载，如需取走该文件请用远程终端</span>
          <el-button @click="onVisibleChange(false)">
            关闭
          </el-button>
        </template>
      </el-result>

      <template v-else-if="meta">
        <!--
          sudo 高权限提示 — 一进来就要看得见 (与 FileEditorDialog 同理):
          "我现在是以 root 身份在看这个文件" 不能等用户去翻标题.
          type 用 warning 而非 error: ❌ 会被当成出错了.
        -->
        <el-alert
          v-if="elevated"
          type="warning"
          :closable="false"
          show-icon
          class="tail-alert"
          title="正在以 root 身份查看该文件末尾（相当于 sudo tail）"
          description="查看是只读的，不会对文件做任何改动。"
        />

        <!-- 末尾快照的语义边界: 只展示了尾部窗口 -->
        <el-alert
          v-if="meta.truncated"
          type="info"
          :closable="false"
          show-icon
          class="tail-alert"
          title="文件较大，仅显示末尾部分内容（只读）"
        />

        <div
          ref="editorEl"
          class="tail-cm"
        />

        <div class="tail-meta">
          <span>编码 {{ meta.encoding ?? '未识别（按 UTF-8 打开）' }}</span>
          <span>大小 {{ formatFileSize(meta.size) }}</span>
          <span
            v-if="meta.truncated"
            class="tail-meta__muted"
          >显示末尾约 {{ formatFileSize(meta.size - meta.offset) }}</span>
          <span
            v-if="meta.partialLine"
            class="tail-meta__hint"
          >最后一行还没写完，点「刷新」看完整的一行</span>
          <span class="tail-meta__lang">
            语法
            <el-select
              v-model="langChoice"
              size="small"
              style="width: 170px"
              @change="onLanguageChange"
            >
              <el-option
                v-for="opt in LANGUAGE_OPTIONS"
                :key="opt.id"
                :value="opt.id"
                :label="opt.label"
              />
            </el-select>
          </span>
          <span class="tail-meta__muted">只读快照 · 手动刷新</span>
        </div>
      </template>
    </div>

    <template #footer>
      <el-button @click="onVisibleChange(false)">
        关闭
      </el-button>
      <el-button
        v-if="meta"
        type="primary"
        :loading="loading"
        @click="load"
      >
        刷新
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { FullScreen, ScaleToOriginal } from '@element-plus/icons-vue'
import { EditorView, basicSetup } from 'codemirror'
import { Compartment, EditorState, type Extension } from '@codemirror/state'
import { tailFile, type FileScopeParams, type FileTailResponse } from '@/api/file'
import { formatFileSize } from '@/utils/fileFormat'
import { LANGUAGE_OPTIONS, type LanguageId } from '@/utils/codeLanguage'
import { loadLanguageExtension } from '@/utils/codeLanguageLoader'
import { FILE_CODE } from '@/constants/fileErrorCodes'
import { AppError } from '@/utils/errors'
import { formatErrorMessage } from '@/utils/errorMessage'
import { useErrorHandler } from '@/composables/useErrorHandler'

/**
 * 大日志末尾快照对话框 (PROPOSAL_FILE_TAIL §9, 融合版一期).
 *
 * 与 FileEditorDialog 的分工: 那边是"编辑语义" (CAS / 草稿 / 冲突三出路),
 * 这边是"流语义" — 纯只读快照 + 手动刷新. 刻意不共用组件: 编辑器那 1301 行的
 * 保存/冲突逻辑对一个只读视图是纯负债.
 *
 * 一期边界 (刻意不做, 见提案 §9.8): 无轮询跟随 / 无暂停跟随 / 无文档裁剪
 * (单窗口加载不会无限增长) / 无查找条 (窗口才 256KB 肉眼可滚, 二期候选).
 * 加载后自动滚到底部 — "看到最新部分"的体验本体.
 */
const props = defineProps<{
  modelValue: boolean
  base: FileScopeParams
  /** 目标文件路径; null = 未选中 */
  path: string | null
  /** 是否走 sudo 高权限通道 (V13.5) — 以 root 身份读取该文件末尾 */
  elevated?: boolean
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  /** 错误态里用户想直接下载 — 父组件走票据下载 */
  (e: 'request-download', path: string): void
}>()

const { handle } = useErrorHandler()

const loading = ref(false)
const loadError = ref('')
const meta = ref<FileTailResponse | null>(null)

// ---------- CodeMirror ----------
const editorEl = ref<HTMLElement | null>(null)
let view: EditorView | null = null
/**
 * 当前生效的语言扩展 — Extension 是递归很深的联合类型, 必须用 shallowRef
 * (ref 的 UnwrapRef 会在编译期爆栈, FileEditorDialog 实测过的坑).
 */
const loadedLang = shallowRef<Extension | null>(null)
const langCompartment = new Compartment()
/** 一期强制从「日志」高亮开始 — 跟随场景不看扩展名 (提案 §2.4.1); 会话内可手动切换 */
const langChoice = ref<LanguageId>('log')

const elevated = computed(() => props.elevated === true)

const dialogTitle = computed(() => {
  const name = props.path?.split('/').pop() ?? ''
  return elevated.value ? `末尾查看（高权限）— ${name}` : `末尾查看 — ${name}`
})

// ---------- 尺寸 (记忆最大化偏好, 与 FileEditorDialog 同套路) ----------

const FULLSCREEN_PREF_KEY = 'file-tail-fullscreen'
const fullscreen = ref(readFullscreenPref())

function readFullscreenPref(): boolean {
  try {
    return localStorage.getItem(FULLSCREEN_PREF_KEY) === '1'
  } catch {
    return false
  }
}

function toggleFullscreen() {
  fullscreen.value = !fullscreen.value
  try {
    localStorage.setItem(FULLSCREEN_PREF_KEY, fullscreen.value ? '1' : '0')
  } catch {
    // localStorage 满 / 隐私模式 — 记忆是锦上添花, 静默
  }
}

let remeasureTimer: ReturnType<typeof setTimeout> | null = null

/** 切尺寸后补一次测量 (el-dialog 过渡动画期间 CM 会量到中间态, 见 FileEditorDialog) */
watch(fullscreen, () => {
  if (remeasureTimer) clearTimeout(remeasureTimer)
  remeasureTimer = setTimeout(() => {
    remeasureTimer = null
    view?.requestMeasure()
  }, 350)
})

onBeforeUnmount(() => {
  if (remeasureTimer) clearTimeout(remeasureTimer)
  destroyEditor()
})

// ---------- 语言 ----------

async function onLanguageChange() {
  const lang = await loadLanguageExtension(langChoice.value)
  view?.dispatch({ effects: langCompartment.reconfigure(lang ?? []) })
  loadedLang.value = lang
}

// ---------- 加载 / 刷新 ----------

async function load() {
  if (!props.path) return
  loading.value = true
  loadError.value = ''
  meta.value = null
  destroyEditor()
  try {
    const r = await tailFile({
      ...props.base,
      path: props.path,
      elevated: elevated.value
    })
    meta.value = r
    await nextTick()
    await createEditor(r.content)
  } catch (e) {
    // 二进制 / 类型未知 — 对话框内给出路 (下载), 不做 toast 轰炸
    // (number[] 显式标注: as const 常量会把数组推断成字面量联合, includes(number) 过不了编译)
    const knownCodes: number[] = [FILE_CODE.NOT_TEXT, FILE_CODE.TYPE_UNDETECTED]
    if (e instanceof AppError && e.code != null && knownCodes.includes(e.code)) {
      loadError.value = formatErrorMessage(e).replace(/\n/g, '：')
    } else {
      handle(e)
      emit('update:modelValue', false)
    }
  } finally {
    loading.value = false
  }
}

/**
 * 建编辑器 — 只读, 滚到底部 ("看到最新部分"的体验本体).
 * 每次刷新整体重建 (一期不做增量拼接, 快照语义下重建最简单也最不容易错).
 */
async function createEditor(content: string) {
  destroyEditor()
  if (!editorEl.value) return
  const lang = await loadLanguageExtension(langChoice.value)
  loadedLang.value = lang
  view = new EditorView({
    parent: editorEl.value,
    state: EditorState.create({
      doc: content,
      extensions: [
        basicSetup,
        EditorView.lineWrapping,
        langCompartment.of(lang ?? []),
        EditorView.editable.of(false)
      ]
    })
  })
  // 自动滚底: 选区放到文档末尾再 scrollIntoView, 视口停在最新内容上
  const end = view.state.doc.length
  view.dispatch({
    selection: { anchor: end, head: end },
    effects: EditorView.scrollIntoView(end, { y: 'end' })
  })
}

function destroyEditor() {
  view?.destroy()
  view = null
}

function onVisibleChange(v: boolean) {
  emit('update:modelValue', v)
}

function onClosed() {
  destroyEditor()
}

// 打开 (visible 翻 true) 与换目标 (path/elevated) 合并成一个 watcher —
// 拆成两个时, openTail 同帧改 path+visible, 两个回调各触发一次 load,
// 每次打开都连发两条相同的 GET /files/tail (每条都是真实远端往返:
// canonical + stat + 探测 + 读窗口). 关闭态下改 path 由 visible 守卫拦住.
watch(
  () => [props.modelValue, props.path, props.elevated] as const,
  ([visible, path]) => {
    if (visible && path) load()
  }
)
</script>

<style scoped>
.tail-head {
  display: flex;
  align-items: center;
  gap: 12px;
  padding-right: 32px;
}

.tail-head__title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  font-size: 16px;
  font-weight: 500;
  color: var(--el-text-color-primary);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tail-body {
  min-height: 320px;
}

/* 弹性填充: 最大化时编辑器精确占满 header 与 footer 之间 (与 FileEditorDialog 同思路) */
:deep(.el-dialog.is-fullscreen) {
  display: flex;
  flex-direction: column;
}

:deep(.el-dialog.is-fullscreen .el-dialog__body) {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
  overflow: auto;
}

.tail-body--fullscreen {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.tail-body--fullscreen .tail-cm {
  flex: 1;
  height: auto;
  min-height: 360px;
}

.tail-alert {
  margin-bottom: 10px;
}

.tail-hint-inline {
  display: inline-block;
  margin-right: 12px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

.tail-cm {
  height: clamp(360px, 60vh, 880px);
  overflow: hidden;
  border: 1px solid var(--el-border-color);
  border-radius: 6px;
  background: var(--el-fill-color-extra-light);
}

.tail-cm :deep(.cm-editor) {
  height: 100%;
  font-size: 13px;
  background: var(--el-fill-color-lighter);
}

.tail-cm :deep(.cm-scroller) {
  font-family: 'SF Mono', Menlo, Consolas, 'Courier New', monospace;
  line-height: 1.55;
  overflow: auto;
}

.tail-cm :deep(.cm-gutters) {
  background: transparent;
  border-right: 1px solid var(--el-border-color-lighter);
}

.tail-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 16px;
  margin-top: 8px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.tail-meta__muted {
  color: var(--el-text-color-secondary);
}

.tail-meta__hint {
  color: var(--el-color-warning);
}

.tail-meta__lang {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
</style>

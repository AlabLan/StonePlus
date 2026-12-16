<template>
  <el-dialog
    :model-value="modelValue"
    :title="dialogTitle"
    width="min(1200px, 90vw)"
    top="4vh"
    :fullscreen="fullscreen"
    :close-on-click-modal="false"
    :close-on-press-escape="!findVisible"
    :before-close="onBeforeClose"
    @keydown.capture="onDialogKeydown"
    @update:model-value="onVisibleChange"
    @closed="onClosed"
  >
    <template #header>
      <div class="editor-head">
        <span class="editor-head__title">{{ dialogTitle }}</span>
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
      class="editor-body"
      :class="{ 'editor-body--fullscreen': fullscreen }"
    >
      <!-- 加载失败 (二进制 / 类型未知 / 过大) — 给用户下一步出路而不是干巴巴报错 -->
      <el-result
        v-if="loadError"
        icon="warning"
        :title="loadError"
      >
        <template #extra>
          <!-- 高权限打开时下载不走提权 (SFTP 固定登录账号身份), 点了也会失败 —— 索性不给这个死路 -->
          <el-button
            v-if="!elevated"
            type="primary"
            @click="$emit('request-download', path ?? '')"
          >
            下载到本地处理
          </el-button>
          <span
            v-else
            class="editor-hint-inline"
          >高权限通道不支持下载，如需取走该文件请用远程终端</span>
          <el-button @click="onVisibleChange(false)">
            关闭
          </el-button>
        </template>
      </el-result>

      <template v-else-if="meta">
        <!--
          sudo 高权限提示 (V13.5) — 一进来/一保存都要看得见, 所以放最上面且不可关闭:
          "我现在是以 root 身份在看/改这个文件" 这件事不能等用户去翻标题.
          type 用 warning 而非 error (与面板高权限横幅同理): ❌ 会被当成出错了.
          文案讲用户视角的"得到什么 / 边界在哪", 不用"二进制校验/编码保真/md5"这类实现词汇 —
          那些安全约束本来就强制生效, 不需要用户理解它们.
        -->
        <el-alert
          v-if="elevated"
          type="warning"
          :closable="false"
          show-icon
          class="editor-alert"
          :title="elevatedHintTitle"
          :description="elevatedHintBody"
        />

        <!-- 预览截断: 只读, 明确告诉用户看到的不是全部 -->
        <el-alert
          v-if="meta.truncated"
          type="warning"
          :closable="false"
          show-icon
          class="editor-alert"
          title="文件较大，仅显示前面部分内容（只读）"
        >
          <div class="truncated-actions">
            <span>如需查看或编辑完整文件，请下载后使用本地编辑器处理；只想看最新日志可用尾随查看。</span>
            <el-button
              size="small"
              type="primary"
              @click="requestTail"
            >
              改用尾随查看
            </el-button>
          </div>
        </el-alert>

        <!-- 编辑冲突面板 (30_118): 三个出路, 绝不静默覆盖任何人 -->
        <el-alert
          v-if="conflictVisible"
          type="error"
          :closable="false"
          show-icon
          class="editor-alert"
          title="保存被中止：文件自打开后已被其他人修改"
        >
          <div class="conflict-actions">
            <div class="conflict-actions__hint">
              你的改动不会被自动丢弃。建议先对比看清差异，再决定怎么处理：
            </div>
            <el-button
              size="small"
              type="primary"
              @click="openDiffWithRemote"
            >
              和远端最新版本对比
            </el-button>
            <el-button
              size="small"
              @click="discardAndReload"
            >
              放弃我的改动，查看最新版本
            </el-button>
            <el-button
              size="small"
              @click="keepAsDraft"
            >
              保留我的改动为本地草稿
            </el-button>
            <el-button
              size="small"
              type="danger"
              @click="forceOverwrite"
            >
              强制覆盖（会丢掉对方的修改）
            </el-button>
          </div>
        </el-alert>

        <!-- 查找条 (V13.4 PR-3): 自绘, 只作用于当前打开的这个文件 -->
        <div
          v-if="findVisible"
          class="find-bar"
        >
          <div class="find-bar__row">
            <el-input
              ref="findInputEl"
              v-model="findText"
              size="small"
              placeholder="查找内容"
              clearable
              class="find-bar__input"
              @keydown.enter.exact.prevent="goNextMatch"
              @keydown.shift.enter.prevent="goPrevMatch"
              @keydown.esc.prevent="closeFindBar"
            />
            <el-checkbox
              v-model="findCaseSensitive"
              size="small"
            >
              区分大小写
            </el-checkbox>
            <el-checkbox
              v-model="findRegexp"
              size="small"
            >
              正则
            </el-checkbox>
            <span class="find-bar__count">{{ findCountLabel }}</span>
            <el-button-group>
              <el-button
                size="small"
                :disabled="!matchNavigable"
                @click="goPrevMatch"
              >
                上一个
              </el-button>
              <el-button
                size="small"
                :disabled="!matchNavigable"
                @click="goNextMatch"
              >
                下一个
              </el-button>
            </el-button-group>
            <el-button
              size="small"
              text
              @click="closeFindBar"
            >
              关闭
            </el-button>
          </div>

          <!-- 替换只在可写的时候出现: 只读预览就应该"只查不改" -->
          <div
            v-if="!readonly"
            class="find-bar__row"
          >
            <el-input
              v-model="replaceText"
              size="small"
              placeholder="替换为"
              class="find-bar__input"
              @keydown.enter.exact.prevent="replaceCurrent"
            />
            <el-button
              size="small"
              :disabled="!matchNavigable"
              @click="replaceCurrent"
            >
              替换
            </el-button>
            <el-button
              size="small"
              :disabled="!matchNavigable"
              @click="replaceAllMatches"
            >
              全部替换
            </el-button>
            <span class="find-bar__hint">替换只改编辑器内容，点「保存」才写入远端</span>
          </div>
        </div>

        <div
          ref="editorEl"
          class="editor-cm"
          :class="{ 'editor-cm--readonly': readonly }"
        />

        <div class="editor-meta">
          <span
            v-if="readonly && !meta.truncated"
            class="editor-meta__muted"
          >
            只读预览（点击「编辑」可修改，需该账号对文件有写权限）
          </span>
          <span class="editor-meta__lang">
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
            <span
              v-if="langChoice === 'auto'"
              class="editor-meta__muted"
            >
              （当前：{{ resolvedLanguageLabel }}）
            </span>
          </span>
          <span>编码 {{ meta.encoding ?? '未识别（按 UTF-8 打开）' }}</span>
          <span>换行 {{ meta.lineEnding ?? '—' }}</span>
          <span>大小 {{ formatFileSize(meta.size) }}</span>
          <span>校验 {{ shortMd5 }}</span>
          <el-button
            size="small"
            text
            type="primary"
            @click="openFindBar"
          >
            查找（Ctrl+F）
          </el-button>
        </div>
      </template>
    </div>

    <template #footer>
      <el-button @click="requestClose">
        关闭
      </el-button>
      <el-button
        v-if="!loadError && editable"
        :disabled="readonly"
        @click="openDiff"
      >
        对比
      </el-button>
      <el-button
        v-if="!loadError && editable"
        type="primary"
        :loading="saving"
        :disabled="readonly"
        @click="save"
      >
        保存
      </el-button>
    </template>
  </el-dialog>

  <!-- 差异对比窗口 (V13.4 PR-2): 与「保存」同级, 关闭时才把结果交回编辑器 -->
  <FileDiffDialog
    v-model="diffVisible"
    :title="diffTitle"
    :left-label="diffLeftLabel"
    right-label="我的修改"
    :left-text="diffLeftText"
    :right-text="diffRightText"
    :language="loadedLang"
    @apply="applyDiffResult"
  />
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { ElMessage, ElMessageBox, type InputInstance } from 'element-plus'
import { FullScreen, ScaleToOriginal } from '@element-plus/icons-vue'
import { EditorView, basicSetup } from 'codemirror'
import { Compartment, EditorState, type Extension } from '@codemirror/state'
import { getSearchQuery, replaceAll, replaceNext, search, setSearchQuery } from '@codemirror/search'
import {
  previewFile,
  saveFileContent,
  type FilePreviewResponse,
  type FileScopeParams
} from '@/api/file'
import { formatFileSize } from '@/utils/fileFormat'
import {
  clearEditorDraft,
  pruneEditorDrafts,
  writeEditorDraft,
  type EditorDraftRef
} from '@/utils/editorDraft'
import {
  LANGUAGE_OPTIONS,
  detectLanguageId,
  loadLanguageOverride,
  saveLanguageOverride,
  type LanguageId
} from '@/utils/codeLanguage'
import { loadLanguageExtension } from '@/utils/codeLanguageLoader'
import {
  buildSearchQuery,
  collectMatches,
  currentMatchIndex,
  searchCountLabel,
  type SearchMatch
} from '@/utils/editorSearch'
import { AppError } from '@/utils/errors'
import { formatErrorMessage } from '@/utils/errorMessage'
import { FILE_CODE } from '@/constants/fileErrorCodes'
import { useErrorHandler } from '@/composables/useErrorHandler'
import FileDiffDialog from './FileDiffDialog.vue'

/**
 * 文件在线预览 / 编辑对话框 — CodeMirror 6 语法高亮 (SPEC §7.3 v2 升级落地).
 *
 * 用户保障 (SPEC §11.1.1, V13.4 重构):
 * - 编辑过程<b>零提示</b>: 内容静默存一份本地工作副本 (utils/editorDraft.ts) 仅作崩溃兜底;
 *   不再弹「检测到上次未保存的本地草稿」, 也不再提供「恢复草稿」—— 「恢复」会静默把
 *   最多晚 800ms 的旧副本回塞编辑器, 正是 V13 那套体验翻车的根因
 * - 关窗只在真有未保存改动时确认一次 (继续编辑 / 关闭并丢弃改动)
 * - 保存冲突 (文件被他人先改) 绝不静默覆盖: 三个出路 — 放弃改动看最新 / 保留本地副本 / 输入「覆盖」强制覆盖
 * - 保存按打开时探测的编码与换行风格回写, 防止 GBK 文件被 UTF-8 重写
 *
 * 语法高亮: 默认按扩展名自动识别, 用户可下拉手动指定 (nginx / ini / Dockerfile 等
 * 无扩展名语言靠手动选), 手动选择按扩展名记忆在 localStorage; 语言包动态加载不进首屏.
 *
 * 查找 (V13.4 PR-3): 自绘查找条, 编辑模式带替换、只读预览只查不改, Ctrl+F 打开;
 * 只作用于当前打开的这个文件 (截断预览只能搜到已加载的那部分).
 * 不用 CodeMirror 原生面板的原因: 样式与 Element Plus 不统一、无中文文案; 但底下仍复用
 * `@codemirror/search` 的 SearchQuery (正则 / 大小写 / 命中高亮), 只把**导航与计数**自绘 ——
 * 因为库的 findNext / replaceAll 在"查询无效"时会转去 openSearchPanel (见 matchNavigable 注释).
 */
const props = defineProps<{
  modelValue: boolean
  base: FileScopeParams
  /** 目标文件路径; null = 未选中 */
  path: string | null
  mode: 'view' | 'edit'
  /**
   * 是否走 sudo 高权限通道 (V13.5) — 以 root 身份读取 / 写入该文件。
   * <p>
   * 只改"身份", 不改规则: 二进制判定 / 截断 / 编码保真 / md5 基线 CAS 一条都不放松,
   * 所以高权限编辑照样会撞 30_118 冲突、照样不能存二进制。
   * 由父组件在**打开这一刻**定好 (不随后续开关变化), 否则用户会分不清正在改的是谁的文件。
   */
  elevated?: boolean
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  (e: 'saved'): void
  /** 错误态里用户想直接下载 — 父组件走票据下载 */
  (e: 'request-download', path: string): void
  /** 截断预览里想改看末尾 — 父组件打开 FileTailDialog (elevated 沿用本次打开的身份) */
  (e: 'request-tail', path: string): void
}>()

/**
 * 截断告警的「改用尾随查看」— 告警只在 meta 存在 (path 非空) 时渲染,
 * 理论上恒有值; 守卫只为把"发空串"从行为上排除 (面板侧 openTail('') 会开出空对话框).
 */
function requestTail() {
  if (props.path) emit('request-tail', props.path)
}

const { handle } = useErrorHandler()

const loading = ref(false)
const saving = ref(false)
const loadError = ref('')
const meta = ref<FilePreviewResponse | null>(null)
const content = ref('')
/** 打开时的原始内容 (远端快照) — "是否有未保存改动"的唯一基线 */
const originalContent = ref('')
const conflictVisible = ref(false)

// ---------- CodeMirror ----------
const editorEl = ref<HTMLElement | null>(null)
let view: EditorView | null = null
/**
 * 当前生效的语言扩展 — 对比窗口复用同一份, 两边视觉一致。
 * <p>必须用 shallowRef: Extension 是递归很深的联合类型, ref 的 UnwrapRef 会在
 * 编译期爆栈 (TS2589 Type instantiation is excessively deep) —— 2026-09-16 实测。
 */
const loadedLang = shallowRef<Extension | null>(null)
/** 语言 / 只读 两个可重配维度走 Compartment, 换语言不重建编辑器 */
const langCompartment = new Compartment()
const readonlyCompartment = new Compartment()
/** 用户手动选的语言 ('auto' = 按扩展名) */
const langChoice = ref<LanguageId>('auto')
const currentLanguageName = ref('纯文本')

const readonly = computed(() => props.mode === 'view' || !!meta.value?.truncated)
const editable = computed(() => props.mode === 'edit')
/** 高权限 (sudo/root) 打开 — 本次打开的身份快照, 与父组件后续的开关状态无关 */
const elevated = computed(() => props.elevated === true)

const dialogTitle = computed(() => {
  const name = props.path?.split('/').pop() ?? ''
  const action = props.mode === 'edit' ? '编辑文件' : '预览文件'
  return elevated.value ? `高权限${action} — ${name}` : `${action} — ${name}`
})

/**
 * 高权限提示条标题 — 用终端等价命令做类比 (V13.5.2): 运维用户对 sudo less / sudo vi
 * 有肌肉记忆, 一句类比胜过一段解释. 预览用 less 而非 cat: less 是只读交互式查看器,
 * 与"可滚动查看、绝不改动文件"的预览语义完全对应.
 */
const elevatedHintTitle = computed(() => props.mode === 'edit'
  ? '正在以 root 身份编辑该文件（相当于 sudo vi）'
  : '正在以 root 身份查看该文件（相当于 sudo less）')

/** 高权限提示条正文 — 用户视角: 预览讲"得到什么", 编辑讲"能做什么 + 边界在哪" */
const elevatedHintBody = computed(() => props.mode === 'edit'
  ? '即使当前账号没有写权限也能保存成功；文件的属主和权限不会因此改变。'
  : '可以看到普通账号没有读取权限的内容；查看是只读的，不会对文件做任何改动。')

const shortMd5 = computed(() => (meta.value?.md5 ?? '').slice(0, 8) || '—')

/** auto 模式下按扩展名解析出的语言展示名 */
const resolvedLanguageLabel = computed(() => {
  const id = detectLanguageId(props.path ?? '')
  return LANGUAGE_OPTIONS.find((o) => o.id === id)?.label ?? '纯文本'
})

/** 生效语言: 手动选择优先, auto 按扩展名 */
function effectiveLanguageId(): Exclude<LanguageId, 'auto'> {
  return langChoice.value === 'auto' ? detectLanguageId(props.path ?? '') : langChoice.value
}

/**
 * 建编辑器 — 内容一律以 {@link content} 为准 (不接收参数)。
 *
 * 历史坑 (V13): 原签名是 createEditor(initialContent), 而唯一的外部写入口
 * setEditorContent 在 view 尚未建好时只改 content.value、不动编辑器 —— 两边分叉后
 * save() 又从编辑器读回, 于是出现「提示已保存、落盘却是旧内容」。现在语言包动态
 * import 是唯一异步点, 期间没有任何入口能写 content, 这类分叉结构上不可能再发生。
 */
async function createEditor() {
  destroyEditor()
  if (!editorEl.value) return
  const lang = await loadLanguageExtension(effectiveLanguageId())
  loadedLang.value = lang
  view = new EditorView({
    parent: editorEl.value,
    state: EditorState.create({
      doc: content.value,
      extensions: [
        basicSetup,
        search(),
        EditorView.lineWrapping,
        langCompartment.of(lang ?? []),
        readonlyCompartment.of(EditorView.editable.of(!readonly.value)),
        EditorView.updateListener.of((u) => {
          if (u.docChanged) {
            content.value = u.state.doc.toString()
          }
          // 命中计数跟着内容 / 选区走; 查找条没开就不算, 免得每次打字白扫一遍全文
          if (findVisible.value && (u.docChanged || u.selectionSet)) {
            refreshFindState(u.state)
          }
        })
      ]
    })
  })
  if (lang) {
    const opt = LANGUAGE_OPTIONS.find((o) => o.id === effectiveLanguageId())
    currentLanguageName.value = opt?.label ?? '纯文本'
  } else {
    currentLanguageName.value = '纯文本'
  }
  // 编辑器重建后 state 是全新的一份 — 查找条若还开着, 把查询与高亮重新灌进去
  if (findVisible.value) applySearchQuery()
}

function destroyEditor() {
  view?.destroy()
  view = null
}

/** 换语言: 重配语言 compartment; 手动选择按扩展名记忆 */
async function onLanguageChange() {
  if (!props.path) return
  saveLanguageOverride(props.path, langChoice.value)
  const lang = await loadLanguageExtension(effectiveLanguageId())
  view?.dispatch({
    effects: langCompartment.reconfigure(lang ?? [])
  })
  loadedLang.value = lang
  const opt = LANGUAGE_OPTIONS.find((o) => o.id === effectiveLanguageId())
  currentLanguageName.value = lang ? (opt?.label ?? '纯文本') : '纯文本'
}

// ---------- 尺寸 (V13.4 PR-5: 默认放大 + 可最大化) ----------

/** 最大化偏好的记忆 key — 与编辑器工作副本 (utils/editorDraft) 那套分开存 */
const FULLSCREEN_PREF_KEY = 'file-editor-fullscreen'

/**
 * 是否最大化 — 记住上次选择, 下次打开沿用。
 * <p>不做"每次打开都从默认小尺寸开始": 用户对"要看大一点"的偏好是稳定的, 每次重新点
 * 一次最大化纯属浪费; 反而记错了成本很低 (一次点击就改回来)。
 */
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

/**
 * 切换尺寸后补一次测量。
 *
 * <p>el-dialog 切尺寸带着过渡动画 (EP 的 dialog 过渡约 0.3s), 而 CM6 的 ResizeObserver
 * 会在动画过程中反复量到<b>中间态</b>高度。CM 自己通常能收敛到最终值, 但"通常"不够 ——
 * 光标定位与滚动条停在错位状态是这类过渡的经典症状, 所以过渡结束后再补一次
 * {@code requestMeasure()}。代价是一次同步测量, 换来的是消除偶发错位。
 */
watch(fullscreen, () => {
  if (remeasureTimer) clearTimeout(remeasureTimer)
  remeasureTimer = setTimeout(() => {
    remeasureTimer = null
    view?.requestMeasure()
  }, 350)
})

/** 卸载: 停掉待落的副本定时器 + 待补测的定时器 + 销毁编辑器 */
onBeforeUnmount(() => {
  clearDraftTimer()
  if (remeasureTimer) clearTimeout(remeasureTimer)
  destroyEditor()
})

// ---------- 本地工作副本 (纯兜底: 静默落盘, 不驱动任何 UI 提示) ----------

/** 有未保存改动 — 关闭确认的唯一判据 */
const dirty = computed(() => props.mode === 'edit' && content.value !== originalContent.value)

let draftTimer: ReturnType<typeof setTimeout> | null = null

function currentDraftRef(): EditorDraftRef | null {
  if (!props.path) return null
  return { hostId: props.base.hostId, accountId: props.base.accountId, path: props.path }
}

/** 落工作副本; 内容已被用户改回原始值则顺手清掉, 不留无意义的副本 */
function persistDraft() {
  const target = currentDraftRef()
  if (!target || !meta.value) return
  if (content.value === originalContent.value) {
    clearEditorDraft(target)
    return
  }
  writeEditorDraft(target, content.value, meta.value.md5)
}

function dropDraft() {
  const target = currentDraftRef()
  if (target) clearEditorDraft(target)
}

function clearDraftTimer() {
  if (draftTimer) {
    clearTimeout(draftTimer)
    draftTimer = null
  }
}

/** 编辑中每 800ms 空闲静默落一次 (CM updateListener 改 content 触发) — 全程无感知 */
function schedulePersist() {
  if (readonly.value || !props.modelValue) return
  clearDraftTimer()
  draftTimer = setTimeout(() => {
    draftTimer = null
    persistDraft()
  }, 800)
}

watch(content, schedulePersist)

// ---------- 加载 / 保存 ----------

async function load() {
  if (!props.path) return
  loading.value = true
  loadError.value = ''
  conflictVisible.value = false
  meta.value = null
  clearDraftTimer()
  // 换了文件: 上一个文件的查找词/命中没有意义, 关掉免得误导
  resetFind()
  destroyEditor()
  try {
    const r = await previewFile({
      ...props.base,
      path: props.path,
      intent: props.mode === 'edit' ? 'edit' : 'preview',
      elevated: elevated.value
    })
    meta.value = r
    content.value = r.content
    originalContent.value = r.content
    // 顺手回收过期工作副本: 从不再打开的文件不会走到 read, 只能在这里清
    pruneEditorDrafts()
    // 语言选择: 手动覆盖优先, 否则自动; 在编辑器挂载前定好
    langChoice.value = loadLanguageOverride(props.path) ?? 'auto'
    await nextTick()
    await createEditor()
  } catch (e) {
    // 二进制 / 类型未知 / 过大 — 对话框内给出路 (下载), 不做 toast 轰炸
    // (number[] 显式标注: as const 常量会把数组推断成字面量联合, includes(number) 过不了编译)
    const knownCodes: number[] = [FILE_CODE.NOT_TEXT, FILE_CODE.TYPE_UNDETECTED, FILE_CODE.TOO_LARGE]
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

async function save() {
  if (!props.path || !meta.value) return
  // 结构上不可达: save 只在编辑模式可达, 编辑打开 (intent=edit) 恒有 md5
  // (大文件只读预览 md5 为 null, 但那条路 readonly 连保存按钮都没有) — 守卫只为类型收窄
  if (!meta.value.md5) {
    ElMessage.error('缺少基线校验和，无法保存')
    return
  }
  if (view) {
    // CM updateListener 已同步, 这里兜底再读一次 (防极端时序)
    content.value = view.state.doc.toString()
  }
  saving.value = true
  conflictVisible.value = false
  try {
    const r = await saveFileContent({
      hostId: props.base.hostId,
      accountId: props.base.accountId,
      scope: props.base.scope,
      scopeId: props.base.scopeId ?? null,
      path: props.path,
      content: content.value,
      encoding: meta.value.encoding,
      lineEnding: meta.value.lineEnding,
      baselineMd5: meta.value.md5,
      elevated: elevated.value
    })
    // 刷新基线: 保存后可以继续编辑, 不用关了重开
    meta.value = { ...meta.value, md5: r.md5, size: r.size }
    // 远端已是新基线: 更新快照 + 清本地副本
    // (副本 key 与 md5 无关, 所以"删得对"是结构性保证 — 见 utils/editorDraft.ts 文件头)
    originalContent.value = content.value
    clearDraftTimer()
    dropDraft()
    ElMessage.success('已保存')
    emit('saved')
  } catch (e) {
    if (e instanceof AppError && e.code === FILE_CODE.CONTENT_CONFLICT) {
      conflictVisible.value = true
    } else {
      handle(e)
    }
  } finally {
    saving.value = false
  }
}

// ---------- 冲突三出路 ----------

/** 出路一: 放弃我的改动 → 重新拉最新版本 */
function discardAndReload() {
  conflictVisible.value = false
  load()
}

/** 出路二: 保留为本地副本 → 关对话框 (用户显式选择, 所以无条件落盘, 不做"是否等于原始值"判断) */
function keepAsDraft() {
  const target = currentDraftRef()
  if (target && meta.value) {
    writeEditorDraft(target, content.value, meta.value.md5)
  }
  conflictVisible.value = false
  emit('update:modelValue', false)
  ElMessage.success('改动已保留在本地，未写入远端文件')
}

/** 出路三: 强制覆盖 — 输入「覆盖」二次确认, 再以远端最新 md5 为基线写入 */
async function forceOverwrite() {
  try {
    await ElMessageBox.prompt(
      '将放弃对方已保存的全部修改，以你当前编辑的内容覆盖远端文件。请输入「覆盖」确认。',
      '强制覆盖确认',
      {
        type: 'warning',
        inputPlaceholder: '请输入「覆盖」',
        inputValidator: (v: string) => v === '覆盖' || '请输入「覆盖」两个字',
        confirmButtonText: '确认覆盖',
        cancelButtonText: '取消',
        confirmButtonClass: 'el-button--danger'
      }
    )
  } catch {
    return
  }
  if (!props.path) return
  saving.value = true
  try {
    // 拿远端最新 md5 作为新基线 (CAS 的本意是防误覆盖; 用户明确选择覆盖时绕开旧基线)
    const fresh = await previewFile({ ...props.base, path: props.path, intent: 'edit', elevated: elevated.value })
    // 编辑打开恒有 md5 (同 save() 的守卫理由) — 只为类型收窄
    if (!fresh.md5) {
      ElMessage.error('缺少基线校验和，无法覆盖保存')
      return
    }
    const r = await saveFileContent({
      hostId: props.base.hostId,
      accountId: props.base.accountId,
      scope: props.base.scope,
      scopeId: props.base.scopeId ?? null,
      path: props.path,
      content: content.value,
      encoding: fresh.encoding,
      lineEnding: fresh.lineEnding,
      baselineMd5: fresh.md5,
      elevated: elevated.value
    })
    meta.value = { ...fresh, content: content.value, md5: r.md5, size: r.size, truncated: false }
    conflictVisible.value = false
    originalContent.value = content.value
    clearDraftTimer()
    dropDraft()
    ElMessage.success('已覆盖保存')
    emit('saved')
  } catch (e) {
    if (e instanceof AppError && e.code === FILE_CODE.CONTENT_CONFLICT) {
      // 拉取与写入之间又被改了 — 极端情况, 回到冲突面板让用户重新选
      conflictVisible.value = true
      ElMessage.warning('文件又被修改了，请重新选择处理方式')
    } else {
      handle(e)
    }
  } finally {
    saving.value = false
  }
}

// ---------- 对比 (与「保存」同级的独立动作) ----------

const diffVisible = ref(false)
const diffTitle = ref('')
const diffLeftLabel = ref('')
const diffLeftText = ref('')
/** 打开对比那一刻的"我的内容"快照 — 只用于判断关闭时是否需要回写 */
const diffRightText = ref('')

function fileName(): string {
  return props.path?.split('/').pop() ?? ''
}

/** 「对比」: 左 = 打开时的原始文件, 右 = 当前编辑内容 */
function openDiff() {
  if (!props.path) return
  if (content.value === originalContent.value) {
    ElMessage.info('当前内容与打开时一致，没有可对比的改动')
    return
  }
  diffTitle.value = `对比改动 — ${fileName()}`
  diffLeftLabel.value = '打开时的原始文件'
  diffLeftText.value = originalContent.value
  diffRightText.value = content.value
  diffVisible.value = true
}

/** 冲突面板入口: 左 = 远端最新版本, 右 = 我的修改 (先看清楚再决定怎么处理) */
async function openDiffWithRemote() {
  if (!props.path) return
  try {
    const fresh = await previewFile({ ...props.base, path: props.path, intent: 'edit', elevated: elevated.value })
    diffTitle.value = `与远端最新版本对比 — ${fileName()}`
    diffLeftLabel.value = '远端最新版本'
    diffLeftText.value = fresh.content
    diffRightText.value = content.value
    diffVisible.value = true
  } catch (e) {
    handle(e)
  }
}

/** 对比窗口关闭后把右侧最终内容写回编辑器 (仍未保存, 由用户决定何时点「保存」) */
function applyDiffResult(text: string) {
  applyContentToEditor(text)
  ElMessage.success('已把对比结果应用到编辑器（尚未保存）')
}

/**
 * 用文本整体替换编辑器内容 — **唯一的程序化写入口**。
 *
 * <p>两条路都让 content 与编辑器保持一致: 有 view → dispatch (整体替换算一步撤销),
 * 无 view → 只写 content.value (下一次 createEditor 就以它为准)。PR-1 删掉的
 * setEditorContent 之所以危险, 是它在"无 view"分支写完后仍有人从 view 读回 → 分叉;
 * 这里只有对比结果一个调用方, 且对比窗口只在编辑模式、编辑器已就绪时才打开。
 */
function applyContentToEditor(text: string) {
  if (view) {
    const current = view.state.doc.toString()
    if (current !== text) {
      view.dispatch({ changes: { from: 0, to: current.length, insert: text } })
    }
    return
  }
  content.value = text
}

// ---------- 查找 (自绘查找条; 只作用于当前打开的这个文件) ----------

const findVisible = ref(false)
const findText = ref('')
const findCaseSensitive = ref(false)
const findRegexp = ref(false)
const replaceText = ref('')
const findInputEl = ref<InputInstance | null>(null)

/** 命中列表 / 是否被上限截断 / 1-based 当前序号 (0 = 当前未定位到任何一处) */
const findMatches = ref<SearchMatch[]>([])
const findTruncated = ref(false)
const findCurrent = ref(0)
const findQueryValid = ref(true)

const findCountLabel = computed(() =>
  searchCountLabel({
    search: findText.value,
    valid: findQueryValid.value,
    total: findMatches.value.length,
    current: findCurrent.value,
    truncated: findTruncated.value
  })
)

/**
 * 导航 / 替换是否可用。
 *
 * <p>这不只是体验问题 —— `@codemirror/search` 的 searchCommand 包装器在**查询无效**时会把动作
 * 转成 `openSearchPanel(view)`, 也就是弹出它自带的英文搜索面板 (源码:
 * `state && state.query.spec.valid ? f(view, state) : openSearchPanel(view)`)。
 * 所以"输入框还空着 / 正则只敲了一半"时绝不能调到库的 findNext / replaceAll, 否则用户会看到
 * 一个和项目风格完全不搭的面板。这里把这条路径在 UI 层堵死 (按钮 disabled + 键盘处理提前返回)。
 */
const matchNavigable = computed(() => findQueryValid.value && findMatches.value.length > 0)

/** 把输入框状态灌进编辑器 state — 高亮与计数都由这一个 dispatch 驱动 */
function applySearchQuery() {
  if (!view) return
  const q = buildSearchQuery({
    search: findText.value,
    caseSensitive: findCaseSensitive.value,
    regexp: findRegexp.value,
    replace: replaceText.value
  })
  view.dispatch({ effects: setSearchQuery.of(q) })
  refreshFindState(view.state)
}

/**
 * 从 state 重算命中列表与"第几处"。
 *
 * <p>只读、不 dispatch —— 所以可以安全地在 updateListener 里调 (那里再 dispatch 会重入)。
 * 入参用 {@link EditorState} 而不是读 {@code view.state}: updateListener 触发时 view 上的
 * state 引用不一定已经翻到最新那一份。
 */
function refreshFindState(state: EditorState) {
  const q = getSearchQuery(state)
  const scan = collectMatches(q, state)
  findMatches.value = scan.matches
  findTruncated.value = scan.truncated
  findQueryValid.value = q.valid
  const sel = state.selection.main
  const idx = currentMatchIndex(scan.matches, sel.from, sel.to)
  findCurrent.value = idx >= 0 ? idx + 1 : 0
}

/**
 * Ctrl/Cmd+F。
 *
 * <p>必须在**捕获阶段**拦下: `basicSetup` 里的 searchKeymap 把 Mod-f 绑给了 CodeMirror 原生的
 * openSearchPanel, 而 CM 的键盘处理器挂在编辑器内部的 contentDOM 上 —— 在这里 stopPropagation,
 * 事件根本传不到 CM, 原生面板也就没有机会打开。
 * (顺带解决另一个坑: 焦点在查找框里时按 Ctrl+F, 默认会弹出**浏览器**的查找框。)
 */
function onDialogKeydown(e: KeyboardEvent) {
  if (e.key !== 'f' && e.key !== 'F') return
  if (!e.ctrlKey && !e.metaKey) return
  e.preventDefault()
  e.stopPropagation()
  openFindBar()
}

/** Ctrl+F / 「查找」按钮: 展开查找条并把焦点交给输入框 */
function openFindBar() {
  if (!findVisible.value) {
    // 有选中文本就作为初始查找词 (IDE 习惯); 跨行或过长的不要, 免得用户看到一坨
    const sel = view?.state.selection.main
    if (view && sel && !sel.empty) {
      const text = view.state.sliceDoc(sel.from, sel.to)
      if (text && !text.includes('\n') && text.length <= 100) findText.value = text
    }
    findVisible.value = true
  }
  // v-if 展开后输入框才存在; 焦点不给它的话, 用户接着打字会打进编辑器
  void nextTick(() => {
    findInputEl.value?.focus()
    findInputEl.value?.select()
    applySearchQuery()
  })
}

/** 清空查找状态 (不碰编辑器) */
function resetFind() {
  findVisible.value = false
  findText.value = ''
  replaceText.value = ''
  findMatches.value = []
  findTruncated.value = false
  findCurrent.value = 0
  findQueryValid.value = true
}

/** 关闭查找条: 去掉高亮 + 把焦点还给编辑器 */
function closeFindBar() {
  resetFind()
  // 空查询的 valid 为 false, 库据此移除全部高亮装饰
  view?.dispatch({ effects: setSearchQuery.of(buildSearchQuery({ search: '' })) })
  view?.focus()
}

/** 跳转到第 index 条命中 (0-based) — 自绘导航, 不经过库的 findNext */
function goToMatch(index: number) {
  if (!view) return
  const matches = findMatches.value
  if (index < 0 || index >= matches.length) return
  const m = matches[index]
  view.dispatch({
    selection: { anchor: m.from, head: m.to },
    effects: EditorView.scrollIntoView(m.from, { y: 'center' }),
    userEvent: 'select.search'
  })
  findCurrent.value = index + 1
}

/** 下一处 (已定位 → 往后滚动循环; 未定位 → 从光标之后第一处开始) */
function goNextMatch() {
  if (!matchNavigable.value) return
  const matches = findMatches.value
  if (findCurrent.value > 0) {
    goToMatch(findCurrent.value % matches.length)
    return
  }
  const pos = view?.state.selection.main.to ?? 0
  const i = matches.findIndex((m) => m.from >= pos)
  goToMatch(i >= 0 ? i : 0)
}

/** 上一处 (已定位 → 往前滚动循环; 未定位 → 从光标之前最后一处开始) */
function goPrevMatch() {
  if (!matchNavigable.value) return
  const matches = findMatches.value
  if (findCurrent.value > 0) {
    goToMatch((findCurrent.value - 2 + matches.length) % matches.length)
    return
  }
  const pos = view?.state.selection.main.from ?? 0
  let i = -1
  for (let k = matches.length - 1; k >= 0; k--) {
    if (matches[k].to <= pos) {
      i = k
      break
    }
  }
  goToMatch(i >= 0 ? i : matches.length - 1)
}

/** 「替换」: 选区正落在某处命中上才立刻替换, 否则库会先跳到下一处 (与主流编辑器一致) */
function replaceCurrent() {
  if (!matchNavigable.value || !view) return
  replaceNext(view)
}

/** 「全部替换」— 只改编辑器内容, 仍然是点「保存」才写远端 */
function replaceAllMatches() {
  if (!matchNavigable.value || !view) return
  const count = findMatches.value.length
  const more = findTruncated.value
  if (!replaceAll(view)) return
  ElMessage.success(more ? '已替换全部匹配内容（可 Ctrl+Z 撤销）' : `已替换 ${count} 处（可 Ctrl+Z 撤销）`)
}

// 三个开关与替换文本任一变化都要重新查询 — 替换文本也在 query 里, 漏了就替换成空串
watch([findText, findCaseSensitive, findRegexp, replaceText], () => {
  if (findVisible.value) applySearchQuery()
})

// ---------- 显隐 ----------

/**
 * 有未保存改动时确认一次 —— footer「关闭」与 el-dialog 的 before-close 共用这一份判断,
 * 避免两处提示文案/行为漂移. 返回 true = 可以关.
 *
 * 不做「草稿怎么处理」的多选: 那是 V13 那套体验的痛点 (每次输入都弹提示,
 * 还要在"恢复 / 丢弃"之间做无谓选择).
 */
async function confirmDiscardIfDirty(): Promise<boolean> {
  if (!dirty.value) return true
  try {
    await ElMessageBox.confirm(
      '这些改动不会写入远端文件。想保留，请点「继续编辑」，再点「保存」。',
      '有未保存的改动',
      {
        type: 'warning',
        confirmButtonText: '关闭并丢弃改动',
        cancelButtonText: '继续编辑',
        confirmButtonClass: 'el-button--danger'
      }
    )
  } catch {
    return false
  }
  // 用户明确丢弃 → 本地副本也没有保留意义
  clearDraftTimer()
  dropDraft()
  return true
}

/**
 * el-dialog 的关闭钩子 (标题 ✕ / ESC) — 不调 {@code done()} 即取消关闭.
 *
 * 必须走这个钩子而不是拦 {@code update:modelValue}: el-dialog 的可见性由**内部** visible
 * 驱动 (element-plus/es/components/dialog/src/use-dialog.mjs 的 handleClose → hide),
 * 没有 before-close 时它已经把对话框关掉了, 事后拒绝只会让"props 说开着 / 界面已关",
 * 再点「在线编辑」也打不开 (modelValue 没变化, watcher 不触发).
 */
function onBeforeClose(done: () => void) {
  void confirmDiscardIfDirty().then((ok) => {
    if (ok) done()
  })
}

/** footer「关闭」按钮: 同一套确认逻辑, 只是由这里自己驱动关闭 */
async function requestClose() {
  if (!(await confirmDiscardIfDirty())) return
  emit('update:modelValue', false)
}

function onVisibleChange(v: boolean) {
  emit('update:modelValue', v)
}

function onClosed() {
  clearDraftTimer()
  // 只清"编辑模式下无净改动"的副本; 预览模式一律不碰 ——
  // 那份副本可能是上次编辑崩溃留下的, 删掉等于毁掉唯一的恢复材料.
  // (keepAsDraft 路径 content 必然与原始值不同, 因此不会被这里清掉.)
  if (props.mode === 'edit' && content.value === originalContent.value) {
    dropDraft()
  }
  conflictVisible.value = false
  destroyEditor()
}

watch(
  () => props.modelValue,
  (v) => {
    if (v && props.path) load()
  }
)

watch(
  () => [props.path, props.mode] as const,
  () => {
    if (props.modelValue && props.path) load()
  }
)

/** 只读态变化 (预览截断 / 模式切换) 同步到编辑器 */
watch(readonly, (r) => {
  view?.dispatch({
    effects: readonlyCompartment.reconfigure(EditorView.editable.of(!r))
  })
})

defineExpose({ save })
</script>

<style scoped>
.editor-body {
  min-height: 320px;
}

/*
 * ===== 最大化高度 (V13.5.2 重构) =====
 * 旧实现: .editor-cm 用 calc(100vh - 340px) —— 340px 是"header/脚/警告条/查找条"的
 * 魔法数预算, 而这些元素的实际占高是动态的 (警告条显隐 / 查找条开关 / 缩放比例),
 * 估错的部分就变成编辑器上下的空白 (或把 footer 顶出屏幕).
 * 新实现: 弹性填充 —— fullscreen 对话框改为 flex 纵向布局, editor-body 与 editor-cm
 * 逐级 flex:1, 编辑器**精确**占满 header 与 footer 之间的全部空间, 无任何魔法数.
 * 非 fullscreen 不受影响 (高度是内容撑开的, 本来就没空白).
 */
:deep(.el-dialog.is-fullscreen) {
  display: flex;
  flex-direction: column;
}

:deep(.el-dialog.is-fullscreen .el-dialog__body) {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
  /* 正常情况内容恰好填满不滚动; 极矮屏触发 min-height 下限时兜底滚 */
  overflow: auto;
}

.editor-body--fullscreen {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.editor-body--fullscreen .editor-cm {
  flex: 1;
  height: auto;
  min-height: 360px;
}

.editor-head {
  display: flex;
  align-items: center;
  gap: 12px;
  /* 右上角的关闭按钮由 EP 渲染在 header 之外, 只能靠 padding 避开重叠 */
  padding-right: 32px;
}

.editor-head__title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  font-size: 16px;
  font-weight: 500;
  color: var(--el-text-color-primary);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.editor-alert {
  margin-bottom: 10px;
}

/* 截断告警的出路行: 文案 + 「改用尾随查看」按钮 (PROPOSAL_FILE_TAIL §9.8) */
.truncated-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 6px;
}

/* 高权限打开时替代「下载到本地处理」按钮的那行说明 (避免给一条点了必然失败的死路) */
.editor-hint-inline {
  display: inline-block;
  margin-right: 12px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

.conflict-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 6px;
}

.conflict-actions__hint {
  width: 100%;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.editor-cm {
  /* 不写纯 vh: 矮屏会塌成一条. clamp 的下界保证最小可用高度, 上界避免超大屏无谓铺满 */
  height: clamp(360px, 60vh, 880px);
  overflow: hidden;
  border: 1px solid var(--el-border-color);
  border-radius: 6px;
  background: var(--el-fill-color-extra-light);
}

.editor-cm :deep(.cm-editor) {
  height: 100%;
  font-size: 13px;
}

.editor-cm :deep(.cm-scroller) {
  font-family: 'SF Mono', Menlo, Consolas, 'Courier New', monospace;
  line-height: 1.55;
  overflow: auto;
}

.editor-cm--readonly :deep(.cm-editor) {
  background: var(--el-fill-color-lighter);
}

/* ---------- 查找条 (V13.4 PR-3) ---------- */

.find-bar {
  margin-bottom: 8px;
  padding: 8px 10px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  background: var(--el-fill-color-lighter);
}

.find-bar__row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

.find-bar__row + .find-bar__row {
  margin-top: 8px;
}

.find-bar__input {
  width: 240px;
}

.find-bar__count {
  min-width: 108px;
  color: var(--el-text-color-regular);
  font-size: 12px;
}

.find-bar__hint {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

/*
 * 命中高亮: 覆盖 @codemirror/search 自带的配色。
 * 它的规则是 `.cm-<baseThemeID> .cm-searchMatch` (两个 class), 而 scoped 的 :deep 展开成
 * `.editor-cm[data-v-x] .cm-searchMatch` (三档), 特异性更高, 不需要 !important。
 */
.editor-cm :deep(.cm-searchMatch) {
  border-radius: 2px;
  background: var(--el-color-warning-light-5);
}

.editor-cm :deep(.cm-searchMatch-selected) {
  background: var(--el-color-warning-light-3);
  box-shadow: inset 0 0 0 1px var(--el-color-warning);
}

.editor-cm :deep(.cm-gutters) {
  background: transparent;
  border-right: 1px solid var(--el-border-color-lighter);
}

.editor-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 16px;
  margin-top: 8px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.editor-meta__lang {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.editor-meta__muted {
  color: var(--el-text-color-secondary);
}
</style>

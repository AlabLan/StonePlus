<template>
  <el-dialog
    :model-value="modelValue"
    :title="dialogTitle"
    width="640px"
    :close-on-click-modal="false"
    @update:model-value="$emit('update:modelValue', $event)"
  >
    <div class="mc-body">
      <div class="mc-source">
        <span class="mc-source__action">{{ actionLabel }}</span>
        <span class="mc-source__name">{{ entry?.name }}</span>
        <span class="mc-source__dir">{{ sourceDir }}</span>
      </div>

      <div class="mc-label">
        目标位置
      </div>

      <div class="mc-nav">
        <el-button
          size="small"
          :icon="Top"
          :disabled="!canGoUp"
          @click="goUp"
        >
          上一级
        </el-button>
        <el-breadcrumb
          class="mc-crumbs"
          separator="/"
        >
          <el-breadcrumb-item
            v-for="(p, i) in crumbs"
            :key="p"
          >
            <el-link
              :underline="false"
              :type="i === crumbs.length - 1 ? 'primary' : 'info'"
              @click="loadDir(p)"
            >
              {{ crumbLabel(p) }}
            </el-link>
          </el-breadcrumb-item>
        </el-breadcrumb>
      </div>

      <el-input
        v-model="pathInput"
        size="small"
        placeholder="也可以直接输入或粘贴绝对路径后回车"
        class="mc-path"
        @keydown.enter.prevent="jumpToPath"
      >
        <template #append>
          <el-button @click="jumpToPath">
            跳转
          </el-button>
        </template>
      </el-input>

      <div
        v-loading="browsing"
        class="mc-dirs"
      >
        <div
          v-if="!dirs.length && !browsing"
          class="mc-dirs__empty"
        >
          此目录下没有子目录，可直接用当前目录
        </div>
        <div
          v-for="d in dirs"
          :key="d.path"
          class="mc-dirs__item"
          :class="{ 'is-current': d.path === browsePath }"
          @click="loadDir(d.path)"
        >
          <el-icon class="mc-dirs__icon">
            <Folder />
          </el-icon>
          <span class="mc-dirs__name">{{ d.name }}</span>
        </div>
      </div>

      <div class="mc-target">
        <span class="mc-target__label">目标名称</span>
        <el-input
          v-model="targetName"
          size="small"
          :placeholder="entry?.name ?? '沿用原名称'"
          class="mc-target__input"
          @input="schedulePrecheck"
        />
      </div>

      <el-alert
        v-if="blockReason"
        type="warning"
        :closable="false"
        show-icon
        class="mc-note"
        :title="blockReason"
      />

      <template v-else-if="conflict?.exists">
        <el-alert
          type="info"
          :closable="false"
          show-icon
          class="mc-note"
          :title="`目标位置已有同名${conflict.directory ? '目录' : '文件'}「${effectiveName}」`"
          :description="conflict.directory
            ? '同名目录无法覆盖（会被当成一个要放入的容器），请换一个名称或目标目录。'
            : `已有文件大小 ${formatFileSize(conflict.size)}，勾选下方选项可替换它。`"
        />
        <el-checkbox
          v-if="!conflict.directory"
          v-model="overwrite"
          class="mc-overwrite"
        >
          覆盖已存在的同名文件
        </el-checkbox>
      </template>

      <div class="mc-hint">
        {{ actionLabel }}后，远端文件会{{ mode === 'copy' ? '在原位置保留一份，同时在目标位置出现新的一份' : '移动到目标位置（原位置不再存在）' }}。
      </div>
    </div>

    <template #footer>
      <el-button @click="$emit('update:modelValue', false)">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="submitting"
        :disabled="!canSubmit"
        @click="submit"
      >
        {{ actionLabel }}到这里
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Folder, Top } from '@element-plus/icons-vue'
import {
  copyFile,
  listFiles,
  moveFile,
  precheckUpload,
  type FileEntry,
  type FileListResponse,
  type FileScopeParams,
  type UploadPrecheckItem
} from '@/api/file'
import { baseName, formatFileSize, isDisplayDirectory, parentPath } from '@/utils/fileFormat'
import { useErrorHandler } from '@/composables/useErrorHandler'

/**
 * 复制 / 移动的目标选择器 (V13.4 PR-4)。
 * <p>
 * 为什么要有它而不是"填个路径字符串就行": 用户真正要回答的问题是"放到哪个目录" ——
 * 靠手打路径既容易错 (一个字符之差就是另一棵树), 也看不到目标目录里已经有什么。
 * 所以给的是"能走进去看"的选择器 + 可编辑的目标名, 并在选定后做一次同名预检。
 *
 * <p>三条前端提前拦下的无效动作 (后端同样会拒, 这里只是省掉一次白跑的往返):
 * <ul>
 *   <li>目标落在**源目录内部** —— 复制会一路复制自己直到写满磁盘</li>
 *   <li>目标与源完全重合 —— 没有任何效果</li>
 *   <li>目标已有**同名目录** —— 无法覆盖 (cp/mv 会把它当成容器塞进去)</li>
 * </ul>
 *
 * <p>预检是<b>优化不是门槛</b>: 拿不到结论 (失败 / 超时) 一律放行, 由提交时的服务端判定兜底 ——
 * 与上传预检同一条既定理念。
 */
const props = defineProps<{
  modelValue: boolean
  base: FileScopeParams
  /** 源条目 (文件或目录) */
  entry: FileEntry | null
  mode: 'copy' | 'move'
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  /** 成功 — 父组件据此刷新列表; 载荷是最终落点的绝对路径 */
  (e: 'done', targetPath: string): void
}>()

const { handle } = useErrorHandler()

const browsing = ref(false)
const submitting = ref(false)
const browsePath = ref('')
const dirList = ref<FileListResponse | null>(null)
const dirs = ref<FileEntry[]>([])
const targetName = ref('')
const overwrite = ref(false)
const pathInput = ref('')
const conflict = ref<UploadPrecheckItem | null>(null)
let precheckTimer: ReturnType<typeof setTimeout> | null = null

const actionLabel = computed(() => (props.mode === 'copy' ? '复制' : '移动'))
const dialogTitle = computed(() => (props.mode === 'copy' ? '复制到…' : '移动到…'))
const sourceDir = computed(() => (props.entry ? parentPath(props.entry.path) : ''))
/** 目标名称留空 = 沿用源名 (与后端语义一致, 这里算一次供各处复用) */
const effectiveName = computed(() => targetName.value.trim() || props.entry?.name || '')
const crumbs = computed(() => dirList.value?.breadcrumbs ?? [])
const canGoUp = computed(() => !!browsePath.value && browsePath.value !== '/')

/** 目标落在源目录内部 (含源本身) */
const insideSource = computed(() => {
  const src = props.entry?.path
  if (!src || !browsePath.value) return false
  return browsePath.value === src || browsePath.value.startsWith(`${src}/`)
})

/** 目标与源完全重合 */
const sameAsSource = computed(
  () => !!props.entry && browsePath.value === sourceDir.value && effectiveName.value === props.entry.name
)

/** 挡住提交的原因 (空串 = 可以提交) */
const blockReason = computed(() => {
  if (!props.entry) return '没有选中要操作的文件'
  if (insideSource.value) return `目标位置在源目录内部，无法${actionLabel.value}（会无限套娃）`
  if (sameAsSource.value) return '目标位置和源完全相同，请换个目录或改个名称'
  if (conflict.value?.exists && conflict.value.directory) {
    return `目标位置已有同名目录「${effectiveName.value}」，请换个名称或目标目录`
  }
  return ''
})

const canSubmit = computed(() => !blockReason.value && !submitting.value && !!browsePath.value)

function crumbLabel(path: string): string {
  return baseName(path) || path
}

// ---------- 目录浏览 ----------

async function loadDir(path: string) {
  browsing.value = true
  conflict.value = null
  try {
    const r = await listFiles({ ...props.base, path })
    dirList.value = r
    // breadcrumbs 最后一项是 canonical 后的当前目录 — 用户从软链进来时也拿真实路径
    browsePath.value = r.breadcrumbs[r.breadcrumbs.length - 1] ?? path
    dirs.value = r.entries.filter((e) => isDisplayDirectory(e))
    pathInput.value = browsePath.value
    void runPrecheck()
  } catch (e) {
    handle(e)
  } finally {
    browsing.value = false
  }
}

function goUp() {
  if (canGoUp.value) void loadDir(parentPath(browsePath.value))
}

function jumpToPath() {
  const target = pathInput.value.trim()
  if (!target) return
  if (!target.startsWith('/')) {
    ElMessage.warning('请输入绝对路径（以 / 开头）')
    return
  }
  void loadDir(target)
}

// ---------- 同名预检 (优化, 拿不到结论就放行) ----------

function schedulePrecheck() {
  if (precheckTimer) clearTimeout(precheckTimer)
  precheckTimer = setTimeout(() => void runPrecheck(), 300)
}

async function runPrecheck() {
  conflict.value = null
  const name = effectiveName.value
  const dir = browsePath.value
  if (!props.entry || !name || !dir || insideSource.value) return
  try {
    const r = await precheckUpload({ ...props.base, targetDir: dir }, [name])
    // 用户可能在等待期间又换了目录 / 名称 — 只认与本次请求同条件的结论
    if (browsePath.value === dir && effectiveName.value === name) {
      conflict.value = r.items[0] ?? null
    }
  } catch {
    // 预检失败不拦人: 提交时服务端仍会给出准确结论
    conflict.value = null
  }
}

// ---------- 打开 / 提交 ----------

function init() {
  if (!props.entry) return
  targetName.value = props.entry.name
  overwrite.value = false
  conflict.value = null
  const startDir = parentPath(props.entry.path)
  browsePath.value = startDir
  pathInput.value = startDir
  void loadDir(startDir)
}

watch(
  () => props.modelValue,
  (v) => {
    if (v) init()
  }
)

onBeforeUnmount(() => {
  if (precheckTimer) clearTimeout(precheckTimer)
})

async function submit() {
  if (!props.entry || !canSubmit.value) return
  submitting.value = true
  try {
    const payload = {
      ...props.base,
      path: props.entry.path,
      targetDir: browsePath.value,
      newName: effectiveName.value,
      overwrite: overwrite.value
    }
    const target = props.mode === 'copy' ? await copyFile(payload) : await moveFile(payload)
    ElMessage.success(`${actionLabel.value}完成：${target}`)
    emit('done', target)
    emit('update:modelValue', false)
  } catch (e) {
    handle(e)
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.mc-source {
  display: flex;
  align-items: baseline;
  gap: 10px;
  padding-bottom: 10px;
  margin-bottom: 12px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}

.mc-source__action {
  flex-shrink: 0;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.mc-source__name {
  font-weight: 600;
  word-break: break-all;
}

.mc-source__dir {
  color: var(--el-text-color-secondary);
  font-size: 12px;
  word-break: break-all;
}

.mc-label {
  margin-bottom: 8px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.mc-nav {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 8px;
}

.mc-crumbs {
  flex: 1;
  min-width: 0;
  overflow: hidden;
}

.mc-path {
  margin-bottom: 8px;
}

.mc-dirs {
  height: 180px;
  overflow: auto;
  padding: 4px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  background: var(--el-fill-color-blank);
}

.mc-dirs__empty {
  padding: 16px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  text-align: center;
}

.mc-dirs__item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 8px;
  border-radius: 4px;
  cursor: pointer;
}

.mc-dirs__item:hover {
  background: var(--el-fill-color-light);
}

.mc-dirs__item.is-current {
  background: var(--el-color-primary-light-9);
}

.mc-dirs__icon {
  color: var(--el-color-warning);
}

.mc-dirs__name {
  font-size: 13px;
  word-break: break-all;
}

.mc-target {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 14px;
}

.mc-target__label {
  flex-shrink: 0;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.mc-target__input {
  width: 280px;
}

.mc-note {
  margin-top: 12px;
}

.mc-overwrite {
  margin-top: 8px;
}

.mc-hint {
  margin-top: 12px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.6;
}
</style>

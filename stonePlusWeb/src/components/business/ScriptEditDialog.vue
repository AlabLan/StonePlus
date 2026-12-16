<template>
  <el-dialog
    :model-value="visible"
    :title="title"
    width="820px"
    append-to-body
    @update:model-value="onClose"
    @closed="draft = ''"
  >
    <div class="script-edit__toolbar">
      <span class="script-edit__hint">等宽深色编辑区，适合多行脚本；点「格式化」自动缩进排版</span>
      <el-button
        size="small"
        :icon="MagicStick"
        :loading="formatting"
        @click="formatScript"
      >
        格式化
      </el-button>
    </div>
    <el-input
      v-model="draft"
      type="textarea"
      :rows="16"
      spellcheck="false"
      class="script-edit__editor"
      placeholder="在此输入多行命令 / 脚本"
    />
    <div class="script-edit__format-tip">
      格式化基于 shfmt 引擎（Go 官方 shell 格式化器）：自动缩进 if / for / case / 函数体，不影响命令语义。语法错误时保留原内容。
    </div>
    <template #footer>
      <el-button @click="onClose">
        取消
      </el-button>
      <el-button
        type="primary"
        @click="apply"
      >
        确定
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { MagicStick } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
// shfmt WASM (Go 官方 shell 格式化器) — Vite 入口需手动 init
import init, { format as shfmtFormat } from '@wasm-fmt/shfmt/vite'

const props = defineProps<{
  /** 控制对话框显隐 */
  visible: boolean
  /** 弹窗标题 */
  title: string
  /** 当前脚本内容 (打开时同步进草稿) */
  modelValue: string
}>()

const emit = defineEmits<{
  'update:visible': [value: boolean]
  'update:modelValue': [value: string]
}>()

const draft = ref('')
const formatting = ref(false)

/** WASM 只初始化一次 */
let shfmtReady: Promise<void> | null = null
function ensureShfmt(): Promise<void> {
  if (!shfmtReady) shfmtReady = init()
  return shfmtReady
}

// 打开时同步当前值, 供草稿编辑
watch(
  () => props.visible,
  (v) => {
    if (v) draft.value = props.modelValue
  }
)

function onClose() {
  emit('update:visible', false)
}

/** 代码格式化 (shfmt 引擎): 自动缩进 if/for/case/函数体, 不影响语义; 语法错误保留原文 */
async function formatScript() {
  if (!draft.value.trim()) return
  formatting.value = true
  try {
    await ensureShfmt()
    draft.value = shfmtFormat(draft.value, 'script.sh', { indent: 2 })
  } catch (e) {
    console.warn('[shfmt] 格式化失败:', e)
    ElMessage.warning('格式化失败，已保留原内容（请检查命令语法）')
  } finally {
    formatting.value = false
  }
}

function apply() {
  emit('update:modelValue', draft.value)
  emit('update:visible', false)
}
</script>

<style scoped>
.script-edit__toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.script-edit__hint {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}

/* 深色编辑器质感: 等宽字体, 浅色文字 */
.script-edit__editor :deep(.el-textarea__inner) {
  background: #0f172a;
  color: #e2e8f0;
  caret-color: #e2e8f0;
  border-radius: 8px;
  border-color: #1e293b;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 13px;
  line-height: 1.7;
  resize: vertical;
  padding: 12px 14px;
}

.script-edit__editor :deep(.el-textarea__inner::placeholder) {
  color: #475569;
}

.script-edit__editor :deep(.el-textarea__inner:focus) {
  border-color: var(--sp-brand-primary);
}

.script-edit__format-tip {
  margin-top: 6px;
  color: var(--sp-text-muted);
  font-size: 12px;
  line-height: 1.5;
}
</style>

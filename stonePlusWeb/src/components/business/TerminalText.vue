<template>
  <!-- eslint-disable vue/no-v-html — html prop 由 utils/highlight.ts 先 escapeHtml 再包 mark, 无 XSS 风险 -->
  <div
    v-if="text"
    class="term-text"
    :class="{ 'term-text--wrap': wrap }"
    title="点击查看完整内容"
    @click="open"
  >
    <span
      v-if="html"
      class="term-text__inner"
      v-html="html"
    />
    <span
      v-else
      class="term-text__inner"
    >{{ displayText }}</span>
  </div>
  <span
    v-else
    class="muted"
  >{{ emptyText }}</span>

  <!-- 完整内容弹窗 (终端质感, 与特征匹配 CMD 弹窗一致) -->
  <el-dialog
    v-model="visible"
    :title="title"
    width="720px"
    top="8vh"
    append-to-body
    destroy-on-close
  >
    <div class="term-text__dialog">
      <pre
        v-if="html"
        class="term-text__body"
        v-html="html"
      />
      <pre
        v-else
        class="term-text__body"
      >{{ text }}</pre>
    </div>
    <template #footer>
      <el-button
        :icon="CopyDocument"
        @click="copy"
      >
        复制
      </el-button>
      <el-button
        type="primary"
        @click="visible = false"
      >
        关闭
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { CopyDocument } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'

const props = withDefaults(
  defineProps<{
    /** 长文本内容; 空则显示 emptyText */
    text: string | null | undefined
    /** 可选高亮 HTML (如特征命中后的命令行); 提供时列表与弹窗均渲染 HTML, 不再做字符截断 */
    html?: string
    /** 弹窗标题 (如"完整命令行") */
    title: string
    /** 空值占位文案 */
    emptyText?: string
    /** 列表展示的最大字符数, 超出截断为 "前 N 字符…", 详情点开弹窗看 */
    maxChars?: number
    /** 自动换行模式: 超长命令行按容器宽度折行 (默认 false = 单行截断 + 省略号) */
    wrap?: boolean
  }>(),
  { html: '', emptyText: '-', maxChars: 80, wrap: false }
)

/** 列表只展示前 N 字符 (超长截断), 全部详细内容点开弹窗细看; wrap 模式换行完整展示, 不截断 */
const displayText = computed(() => {
  if (props.wrap) return props.text ?? ''
  const t = props.text ?? ''
  return t.length > props.maxChars ? t.slice(0, props.maxChars) + '…' : t
})

const visible = ref(false)
const activeText = ref('')

function open() {
  activeText.value = props.text ?? ''
  visible.value = true
}

async function copy() {
  try {
    await navigator.clipboard.writeText(activeText.value)
    ElMessage.success('已复制')
  } catch {
    ElMessage.warning('复制失败，请手动选择复制')
  }
}
</script>

<style scoped>
/* 终端风格深色块 — 单行截断, 点击弹窗看全值 (与特征匹配 CMD 同思路) */
.term-text {
  display: block;
  max-width: 100%;
  min-width: 0;            /* grid item 必须 min-width: 0 才能让内容收缩 (el-descriptions 列不被超长 cmd 撑大) */
  padding: 4px 10px;
  border-radius: 6px;
  background: #0f172a;
  color: #e2e8f0;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12.5px;
  line-height: 1.6;
  cursor: pointer;
  transition: background-color 0.15s;
  overflow: hidden;
}

.term-text:hover {
  background: #1e293b;
}

.term-text__inner {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 自动换行模式 — 详情页宽单元格: 超长命令行按容器宽度折行 (VSCode word-wrap 体验).
   overflow-wrap: anywhere 既让无空格的长路径/长 token 在任意字符处折行,
   又把单元格 min-content 压窄 — el-descriptions 表格列不再被超长命令行撑爆.
   高亮 html (v-html 内联 <mark>) 与点击弹窗逻辑不受影响. */
.term-text--wrap .term-text__inner {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  word-break: normal;
  text-overflow: clip;
}

.term-text__dialog {
  max-height: 60vh;
  overflow-y: auto;
  border-radius: 8px;
  background: #0f172a;
}

.term-text__body {
  margin: 0;
  padding: 14px 16px;
  color: #e2e8f0;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 13px;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-all;
}
</style>

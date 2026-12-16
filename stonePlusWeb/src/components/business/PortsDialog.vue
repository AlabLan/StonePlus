<template>
  <el-dialog
    v-model="visible"
    :title="title"
    width="640px"
    top="8vh"
    append-to-body
    destroy-on-close
  >
    <div class="ports-dialog__list">
      <div
        v-for="(p, i) in ports"
        :key="`${p.ip ?? '?'}:${p.port ?? 0}`"
        class="ports-dialog__row"
      >
        <span class="ports-dialog__index">{{ i + 1 }}</span>
        <code class="ports-dialog__addr">{{ formatPortAddress(p) }}</code>
        <el-button
          size="small"
          :icon="CopyDocument"
          class="ports-dialog__copy"
          @click="copy(p)"
        >
          复制
        </el-button>
      </div>
    </div>
    <template #footer>
      <el-button
        :icon="CopyDocument"
        @click="copyAll"
      >
        复制全部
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
import { computed } from 'vue'
import { CopyDocument } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { formatPortAddress, type PortBinding } from '@/utils/portFormat'

const props = withDefaults(
  defineProps<{
    /** v-model 控制显示 */
    modelValue: boolean
    /** 弹窗标题 (e.g. "监听端口 - sshd"); 留空默认 "监听端口" */
    title?: string
    /** 端口列表 */
    ports: PortBinding[]
  }>(),
  { title: '监听端口' }
)

const emit = defineEmits<{
  /** v-model update */
  'update:modelValue': [value: boolean]
}>()

const visible = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})

/** 复制单条 — 用规范地址 (0.0.0.0:22), 非展示文本 (*:22) */
async function copy(p: PortBinding) {
  const text = formatPortAddress(p)
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success(`已复制 ${text}`)
  } catch (e) {
    ElMessage.error(`复制失败：${e instanceof Error ? e.message : '未知错误'}`)
  }
}

/** 复制全部 — 一行一个规范地址, 适合防火墙白名单批量导入 */
async function copyAll() {
  const text = props.ports.map(formatPortAddress).join('\n')
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success(`已复制 ${props.ports.length} 条`)
  } catch (e) {
    ElMessage.error(`复制失败：${e instanceof Error ? e.message : '未知错误'}`)
  }
}
</script>

<style scoped>
/* 端口列表弹窗 — 仿 TerminalText 终端深色块, 但每行独立可复制 (2026-09-01 统一可点击列交互) */
.ports-dialog__list {
  background: #0f172a;
  border-radius: 8px;
  padding: 6px 8px;
  max-height: 60vh;
  overflow-y: auto;
}

.ports-dialog__row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 6px 8px;
  border-radius: 4px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
}

.ports-dialog__row:hover {
  background: #1e293b;
}

.ports-dialog__index {
  flex: 0 0 24px;
  color: #64748b;
  font-size: 12px;
  text-align: right;
}

.ports-dialog__addr {
  flex: 1;
  color: #e2e8f0;
  font-size: 13px;
  line-height: 1.6;
  user-select: all;
}

.ports-dialog__copy {
  flex: 0 0 auto;
}

.ports-dialog__list::-webkit-scrollbar {
  width: 8px;
}
.ports-dialog__list::-webkit-scrollbar-thumb {
  background: #334155;
  border-radius: 4px;
}
.ports-dialog__list::-webkit-scrollbar-track {
  background: transparent;
}
</style>

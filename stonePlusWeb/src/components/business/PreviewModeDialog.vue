<template>
  <el-dialog
    :model-value="modelValue"
    title="选择预览方式"
    width="min(760px, 92vw)"
    :close-on-click-modal="false"
    @update:model-value="onVisibleChange"
  >
    <div
      v-if="entry"
      class="pmd"
    >
      <!-- 文件上下文: 选头还是选尾的第一依据就是"这文件多大" -->
      <div class="pmd__meta">
        <span
          class="pmd__name"
          :title="entry.path"
        >{{ entry.name }}</span>
        <span class="pmd__size">{{ formatFileSize(entry.size) }}</span>
      </div>

      <div
        v-if="elevated"
        class="pmd__elevated"
      >
        本次将以 root（高权限）身份读取（相当于 sudo head / sudo tail）
      </div>

      <div class="pmd__cards">
        <!-- 卡片即按钮: 整卡可点, hover/焦点高亮。--rec 高亮只在末尾卡 (大文件推荐);
             小文件两卡平权 (回车默认开头, 但不加徽标 — 规格如此) -->
        <button
          ref="headCardRef"
          type="button"
          class="pmd-card"
          @click="choose('head')"
        >
          <span class="pmd-card__head">
            <el-icon
              class="pmd-card__icon"
              :size="18"
            ><Top /></el-icon>
            <span class="pmd-card__title">查看开头</span>
            <span class="pmd-card__en">head</span>
          </span>
          <span class="pmd-card__desc">从文件头开始看，最多显示前 {{ headLimitLabel }}；文件更大时只显示开头，完整内容请下载后本地查看。</span>
          <span class="pmd-card__fit">✓ 配置文件等需要从头看的文件</span>
          <span class="pmd-card__fit">✓ 超过 {{ headLimitLabel }} 的部分不会显示</span>
        </button>

        <button
          ref="tailCardRef"
          type="button"
          class="pmd-card pmd-card--tail"
          :class="{ 'pmd-card--rec': recommended === 'tail' }"
          @click="choose('tail')"
        >
          <span class="pmd-card__head">
            <el-icon
              class="pmd-card__icon"
              :size="18"
            ><Bottom /></el-icon>
            <span class="pmd-card__title">查看末尾</span>
            <span class="pmd-card__en">tail</span>
            <el-tag
              v-if="recommended === 'tail'"
              size="small"
              type="warning"
              class="pmd-card__badge"
            >大文件推荐</el-tag>
          </span>
          <span class="pmd-card__desc">只看文件末尾约 {{ tailLimitLabel }}（按整行截取），自动定位到最新内容；无论文件多大都秒开，不受 {{ headLimitLabel }} 限制。</span>
          <span class="pmd-card__fit">✓ 日志等持续追加的文件</span>
          <span class="pmd-card__fit">✓ 点「刷新」随时查看最新内容</span>
        </button>
      </div>

      <div class="pmd__foot">
        <!-- 文案原则: 用户视角 (你会看到什么 / 适合什么 / 看不到什么),
             不写机制词 (不加载 / 提示下载 / 只传 N 字节 / 被拦截) —
             限制本身由代码兜底, 这里只陈述事实 -->
        <span class="pmd__foot-note">两种方式都只看不改；压缩包、图片等二进制文件无法按文本查看。</span>
        <span class="pmd__kbd">
          <kbd>Enter</kbd> 打开「{{ recommended === 'tail' ? '查看末尾' : '查看开头' }}」 · <kbd>Esc</kbd> 取消
        </span>
      </div>
    </div>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { Bottom, Top } from '@element-plus/icons-vue'
import { formatFileSize } from '@/utils/fileFormat'
import type { FileEntry } from '@/api/file'

/**
 * 预览方式选择对话框 (V13.6) — 点「预览 / 高权限预览 / 文件名」后的分流器。
 *
 * 替代初版 ElMessageBox 单行文案 (2026-10-28 拍板): 卡片可点 + 文件上下文
 * (name·size, 列表里现成的 FileEntry) + 尺寸感知推荐。不做日志特判:
 * 任何文本文件都可能两种读法, 二进制选哪个都会被探测拦截, 与直接预览同路径。
 *
 * 推荐与键盘契约:
 * - size > previewLimitBytes → 末尾卡「大文件推荐」徽标 + 描边, 回车 = 查看末尾;
 * - 否则两卡平权 (无徽标), 回车 = 查看开头 (老路径默认, 2026-10-28 拍板);
 * - Esc 走 el-dialog 原生关闭 = 取消, 两个请求都不发。
 *
 * 限制声明只陈述事实, 约束全部在代码里 (开头: 后端 readPrefix 封顶截断;
 * 末尾: 后端只读 tail-bytes 窗口且无写路径)。文案里的 5MB / 256KB 镜像
 * max-preview-bytes / tail-bytes 的 yml 默认值, 改配置需同步 (DEMO 接受漂移)。
 */
const props = withDefaults(defineProps<{
  modelValue: boolean
  /** 目标文件 (列表条目, 提供 name/size 做上下文与推荐); null = 未选中 */
  entry: FileEntry | null
  /** 是否走 sudo 高权限通道 — 只影响提示文案, 分流动作在父组件 */
  elevated?: boolean
  /** 从头预览上限 (字节) — 测试可注入, 默认 5MB */
  previewLimitBytes?: number
  /** 末尾快照窗口 (字节) — 仅文案用, 默认 256KB */
  tailLimitBytes?: number
}>(), {
  elevated: false,
  previewLimitBytes: 5 * 1024 * 1024,
  tailLimitBytes: 256 * 1024
})

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  (e: 'choose', mode: 'head' | 'tail'): void
}>()

/** 尺寸感知推荐: 超从头预览上限 → 推荐末尾 */
const recommended = computed<'head' | 'tail'>(() =>
  (props.entry?.size ?? 0) > props.previewLimitBytes ? 'tail' : 'head'
)

/** formatFileSize 给 "5.0 MB", 文案要 "5MB" — 去掉小数尾巴 */
const headLimitLabel = computed(() => formatFileSize(props.previewLimitBytes).replace('.0 ', ''))
const tailLimitLabel = computed(() => formatFileSize(props.tailLimitBytes).replace('.0 ', ''))

const headCardRef = ref<HTMLButtonElement | null>(null)
const tailCardRef = ref<HTMLButtonElement | null>(null)

function choose(mode: 'head' | 'tail') {
  emit('update:modelValue', false)
  emit('choose', mode)
}

function onVisibleChange(v: boolean) {
  emit('update:modelValue', v)
}

/**
 * 回车 = 打开推荐项。preventDefault 必须有: 聚焦中的卡片按钮 Enter 会触发
 * 原生 click, 与本监听叠加就是 choose 双发 (既开 tail 又开 head)。
 * 行操作一次只有一个弹窗 (与 ElMessageBox.prompt 不共存), window 监听够用;
 * 将来若出现叠加弹窗需改挂到 focus-trap 内。
 */
function onKeydown(e: KeyboardEvent) {
  if (e.key !== 'Enter') return
  e.preventDefault()
  choose(recommended.value)
}

watch(
  () => props.modelValue,
  (v) => {
    if (v) {
      window.addEventListener('keydown', onKeydown)
      // 打开即聚焦推荐卡 — 键盘用户的起点可见 (focus ring)
      void nextTick(() => {
        (recommended.value === 'tail' ? tailCardRef : headCardRef).value?.focus()
      })
    } else {
      window.removeEventListener('keydown', onKeydown)
    }
  }
)

onBeforeUnmount(() => window.removeEventListener('keydown', onKeydown))
</script>

<style scoped>
.pmd__meta {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin-bottom: 12px;
  min-width: 0;
}

.pmd__name {
  min-width: 0;
  overflow: hidden;
  font-weight: 600;
  color: var(--el-text-color-primary);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pmd__size {
  flex-shrink: 0;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.pmd__elevated {
  margin-bottom: 12px;
  font-size: 13px;
  color: var(--el-color-warning);
}

.pmd__cards {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 14px;
}

.pmd-card {
  display: block;
  padding: 14px 16px;
  font: inherit;
  color: inherit;
  text-align: left;
  cursor: pointer;
  background: var(--el-fill-color-blank);
  border: 1px solid var(--el-border-color);
  border-radius: 8px;
  transition: border-color 0.15s, box-shadow 0.15s, background 0.15s;
}

.pmd-card:hover {
  border-color: var(--el-color-primary-light-5);
  box-shadow: var(--el-box-shadow-light);
}

.pmd-card:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 2px;
}

.pmd-card--rec {
  background: var(--el-color-primary-light-9);
  border-color: var(--el-color-primary);
}

.pmd-card__head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.pmd-card__icon {
  color: var(--el-color-primary);
}

.pmd-card__title {
  font-size: 15px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}

.pmd-card__en {
  padding: 0 6px;
  font-family: 'SF Mono', Menlo, Consolas, monospace;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 4px;
}

.pmd-card__badge {
  margin-left: auto;
}

.pmd-card__desc {
  display: block;
  margin-bottom: 10px;
  font-size: 13px;
  line-height: 1.7;
  color: var(--el-text-color-regular);
}

.pmd-card__fit {
  display: block;
  font-size: 12px;
  line-height: 1.9;
  color: var(--el-text-color-secondary);
}

.pmd__foot {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 8px 12px;
  margin-top: 14px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.pmd__kbd kbd {
  padding: 0 4px;
  font-size: 11px;
  background: var(--el-fill-color-light);
  border: 1px solid var(--el-border-color);
  border-radius: 3px;
}
</style>

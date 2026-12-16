<template>
  <el-dialog
    :model-value="modelValue"
    title="删除确认"
    width="640px"
    :close-on-click-modal="false"
    @update:model-value="onVisibleChange"
  >
    <div
      v-loading="previewing"
      class="delete-body"
    >
      <template v-if="previewData">
        <el-alert
          type="error"
          :closable="false"
          show-icon
          class="delete-alert"
          :title="summaryTitle"
        >
          <div class="delete-alert__desc">
            {{ summaryDescription }}
          </div>
        </el-alert>

        <!-- 待删清单: 前 200 条缩进展示层级 (目录 📁 形态区分), 只用于展示 — 执行时后端会重新核对 -->
        <div
          v-if="previewData.items.length > 1 || previewData.items[0]?.directory"
          class="delete-list"
        >
          <div
            v-for="item in visibleItems"
            :key="item.path"
            class="delete-list__row"
            :style="{ paddingLeft: `${Math.min(item.depth, 8) * 18 + 8}px` }"
          >
            <el-icon>
              <Folder v-if="item.directory" />
              <Document v-else />
            </el-icon>
            <span class="delete-list__name">{{ item.path.split('/').pop() || item.path }}</span>
          </div>
          <div
            v-if="hiddenCount > 0"
            class="delete-list__more"
          >
            … 另有 {{ hiddenCount }} 项未显示
          </div>
        </div>

        <!-- 数量大 → 确认词升级为「删除 N 项」, 强制用户看到具体数字 (§11.2.5) -->
        <el-form @submit.prevent>
          <el-form-item :label="escalated ? `输入「删除${previewData.totalCount}项」` : '输入「删除」'">
            <el-input
              v-model="confirmInput"
              :placeholder="escalated ? `删除${previewData.totalCount}项` : '删除'"
              clearable
              @keyup.enter="execute"
            />
          </el-form-item>
        </el-form>
      </template>

      <!-- 执行结果: 单条失败不中止, 按原因分组给出下一步指引 -->
      <template v-if="result">
        <el-alert
          type="warning"
          :closable="false"
          show-icon
          :title="`已删除 ${result.deletedCount} 项${result.failedCount > 0 ? `，${result.failedCount} 项失败` : ''}`"
        >
          <template v-if="result.failedCount > 0">
            <div class="delete-failures">
              <div
                v-for="group in groupedFailures"
                :key="group.reason"
                class="delete-failures__group"
              >
                <div class="delete-failures__reason">
                  {{ group.reason }}（{{ group.count }}）
                </div>
                <div
                  v-for="f in group.items"
                  :key="f.path"
                  class="delete-failures__path"
                >
                  {{ f.path }}
                </div>
                <div
                  v-if="group.hidden > 0"
                  class="delete-failures__more"
                >
                  … 该原因下另有 {{ group.hidden }} 项
                </div>
              </div>
              <div
                v-if="giOverflow > 0"
                class="delete-failures__more"
              >
                … 另有 {{ giOverflow }} 类原因未显示
              </div>
              <div class="delete-failures__hint">
                如失败原因以权限不足为主，请换用更高权限的账号或使用远程终端处理。
              </div>
            </div>
          </template>
        </el-alert>
      </template>
    </div>

    <template #footer>
      <template v-if="!result">
        <el-button @click="onVisibleChange(false)">
          取消
        </el-button>
        <el-button
          type="danger"
          :loading="deleting"
          :disabled="!confirmValid"
          @click="execute"
        >
          确认删除
        </el-button>
      </template>
      <template v-else>
        <el-button
          type="primary"
          @click="onVisibleChange(false)"
        >
          完成
        </el-button>
      </template>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { Document, Folder } from '@element-plus/icons-vue'
import {
  deleteFile,
  previewFileDelete,
  type FileDeletePreviewResponse,
  type FileDeleteResult,
  type FileScopeParams
} from '@/api/file'
import { useErrorHandler } from '@/composables/useErrorHandler'

/**
 * 两阶段删除对话框 (SPEC §4.8 / §11.2.5 / §11.2.6):
 * - 阶段一: 拉待删清单展示 (缩进层级, 最多 200 条), 让用户看清要删什么
 * - 确认词升级: 待删超过 1000 项时要求输入「删除 N 项」具体数字, 防扫一眼就点掉
 * - 阶段二: 执行后汇总「已删 X 失败 Y」+ 失败按原因分组 (前 10 类各前 10 条), 给下一步指引
 */
const props = defineProps<{
  modelValue: boolean
  base: FileScopeParams
  targetPath: string
  /** 展示名 (列表里最后一跳的名字) */
  targetName: string
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  /** 有条目被成功删除 — 父组件刷新当前目录 */
  (e: 'deleted'): void
}>()

const { handle } = useErrorHandler()

const PREVIEW_SHOW_LIMIT = 200
const ESCALATE_THRESHOLD = 1000

const previewing = ref(false)
const deleting = ref(false)
const previewData = ref<FileDeletePreviewResponse | null>(null)
const result = ref<FileDeleteResult | null>(null)
const confirmInput = ref('')

const escalated = computed(() => (previewData.value?.totalCount ?? 0) > ESCALATE_THRESHOLD)
const confirmValid = computed(() => {
  if (!previewData.value) return false
  const expect = escalated.value
    ? `删除${previewData.value.totalCount}项`
    : '删除'
  return confirmInput.value.trim() === expect
})

const summaryTitle = computed(() => {
  if (!previewData.value) return ''
  const n = previewData.value.totalCount
  const target = previewData.value.items.length > 1 || previewData.value.items[0]?.directory
    ? `「${props.targetName}」及其包含的内容`
    : `「${props.targetName}」`
  if (previewData.value.scanLimitHit || previewData.value.truncated) {
    return `已发现超过 ${previewData.value.items.length} 项，未完全统计`
  }
  return `将删除 ${target}${n > 1 ? `，共 ${n} 项` : ''}`
})

const summaryDescription = computed(() => {
  if (!previewData.value) return ''
  if (previewData.value.scanLimitHit) {
    return '由于目录规模较大，未能完整统计全部内容。实际删除数量可能更多，请谨慎确认。'
  }
  return '删除后无法恢复。清单仅供预览，执行时系统会重新核对每一项。'
})

const visibleItems = computed(() => previewData.value?.items.slice(0, PREVIEW_SHOW_LIMIT) ?? [])
const hiddenCount = computed(() =>
  previewData.value ? Math.max(previewData.value.items.length - PREVIEW_SHOW_LIMIT, 0) : 0
)

// 失败按原因分组: 前 10 类原因各取前 10 条, 避免几千条失败路径刷屏 (§11.2.6)
const groupedFailures = computed(() => {
  const map = new Map<string, string[]>()
  for (const f of result.value?.failures ?? []) {
    const list = map.get(f.reason) ?? []
    list.push(f.path)
    map.set(f.reason, list)
  }
  return [...map.entries()].slice(0, 10).map(([reason, paths]) => ({
    reason,
    count: paths.length,
    items: paths.slice(0, 10).map((p) => ({ path: p })),
    hidden: Math.max(paths.length - 10, 0)
  }))
})

const giOverflow = computed(() => {
  const reasons = new Set((result.value?.failures ?? []).map((f) => f.reason))
  return Math.max(reasons.size - 10, 0)
})

async function loadPreview() {
  previewing.value = true
  result.value = null
  confirmInput.value = ''
  try {
    previewData.value = await previewFileDelete({ ...props.base, path: props.targetPath })
  } catch (e) {
    handle(e)
    emit('update:modelValue', false)
  } finally {
    previewing.value = false
  }
}

async function execute() {
  if (!confirmValid.value || deleting.value) return
  deleting.value = true
  try {
    result.value = await deleteFile({
      ...props.base,
      path: props.targetPath,
      confirm: confirmInput.value.trim()
    })
    if (result.value.deletedCount > 0) emit('deleted')
  } catch (e) {
    handle(e)
  } finally {
    deleting.value = false
  }
}

function onVisibleChange(v: boolean) {
  emit('update:modelValue', v)
}

watch(
  () => props.modelValue,
  (v) => {
    if (v) loadPreview()
  }
)
</script>

<style scoped>
.delete-alert {
  margin-bottom: 12px;
}

.delete-alert__desc {
  margin-top: 4px;
  font-size: 12px;
}

.delete-list {
  max-height: 240px;
  overflow: auto;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  padding: 8px 4px;
  margin-bottom: 12px;
  font-size: 13px;
}

.delete-list__row {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 2px 0;
  color: var(--el-text-color-regular);
}

.delete-list__name {
  word-break: break-all;
}

.delete-list__more {
  color: var(--el-text-color-secondary);
  font-size: 12px;
  padding: 4px 8px;
}

.delete-failures {
  margin-top: 6px;
  font-size: 12px;
}

.delete-failures__group {
  margin-bottom: 8px;
}

.delete-failures__reason {
  font-weight: 600;
  margin-bottom: 2px;
}

.delete-failures__path {
  color: var(--el-text-color-secondary);
  word-break: break-all;
  padding-left: 12px;
}

.delete-failures__more {
  color: var(--el-text-color-secondary);
  padding-left: 12px;
}

.delete-failures__hint {
  margin-top: 4px;
  color: var(--el-text-color-secondary);
}
</style>

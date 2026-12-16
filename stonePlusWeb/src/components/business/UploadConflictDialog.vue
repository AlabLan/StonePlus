<template>
  <el-dialog
    :model-value="modelValue"
    title="远端已有同名文件"
    width="680px"
    :close-on-click-modal="false"
    @update:model-value="$emit('update:modelValue', $event)"
  >
    <el-alert
      type="warning"
      :closable="false"
      show-icon
      class="conflict-notice"
      title="下列文件在目标目录中已存在，请选择处理方式"
      description="「覆盖」会就地替换远端文件（保留原属主与权限，不会删除重建）；「跳过」则不传输该文件。默认全部跳过，要覆盖请显式选择。"
    />

    <div class="conflict-toolbar">
      <span class="conflict-toolbar__summary">
        共 {{ rows.length }} 个同名文件 · 将覆盖 {{ overwriteCount }} 个 / 跳过 {{ rows.length - overwriteCount }} 个
      </span>
      <el-button
        link
        type="primary"
        size="small"
        @click="setAll('overwrite')"
      >
        全部覆盖
      </el-button>
      <el-button
        link
        size="small"
        @click="setAll('skip')"
      >
        全部跳过
      </el-button>
    </div>

    <el-table
      :data="rows"
      size="small"
      max-height="320"
      class="conflict-table"
    >
      <el-table-column
        prop="name"
        label="文件名"
        min-width="200"
        show-overflow-tooltip
      />
      <el-table-column
        label="远端已有"
        width="100"
      >
        <template #default="{ row }">
          <span
            v-if="row.directory"
            class="conflict-tag"
          >目录</span>
          <span v-else>{{ formatFileSize(row.size ?? 0) }}</span>
        </template>
      </el-table-column>
      <el-table-column
        label="修改时间"
        width="160"
      >
        <template #default="{ row }">
          <span v-if="row.directory">—</span>
          <span v-else>{{ row.modifyTime ? formatUtc(row.modifyTime, settings.timezone) : '—' }}</span>
        </template>
      </el-table-column>
      <el-table-column
        label="处理方式"
        width="170"
      >
        <template #default="{ row }">
          <el-radio-group
            v-model="row.action"
            size="small"
          >
            <el-radio-button
              value="overwrite"
              :disabled="row.directory"
            >
              覆盖
            </el-radio-button>
            <el-radio-button value="skip">
              跳过
            </el-radio-button>
          </el-radio-group>
        </template>
      </el-table-column>
    </el-table>

    <p
      v-if="hasDirectory"
      class="conflict-hint"
    >
      远端同名项是目录，无法覆盖 —— 只能跳过，或先在文件列表里改名 / 删除后再上传。
    </p>

    <template #footer>
      <el-button @click="$emit('cancel')">
        取消本次上传
      </el-button>
      <el-button
        type="primary"
        @click="onConfirm"
      >
        确定并开始上传
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { formatFileSize } from '@/utils/fileFormat'
import { formatUtc } from '@/utils/datetime'
import { useSettingsStore } from '@/stores/settings'

/**
 * 上传同名冲突决策弹窗 (V13.3).
 *
 * 语义:
 * - 每个同名文件独立选「覆盖 / 跳过」, 顶部给「全部覆盖 / 全部跳过」快捷操作
 * - **默认全部「跳过」** — 与后端「静默覆盖生产文件是事故」的立场一致:
 *   覆盖必须是用户的显式动作, 不能靠一个默认值替他决定
 * - 「取消本次上传」= 本批一个都不传 (含非同名文件), 由父组件决定口径
 * - 同名项是目录时禁用「覆盖」: SFTP 无法向已存在的目录写文件, 让用户点了再报错是耍人
 *
 * 组件不做任何 IO: 只把 decisions 交回父组件, 由 FileUploadDrawer 决定谁进队列、谁标跳过.
 */

type ConflictAction = 'overwrite' | 'skip'

interface ConflictRow {
  /** 与父组件 UploadItem.uid 对应 */
  uid: number
  name: string
  /** 同名项是目录 — 不可覆盖 */
  directory: boolean
  size: number | null
  /** UTC ISO */
  modifyTime: string | null
}

interface ConflictRowState extends ConflictRow {
  action: ConflictAction
}

const props = defineProps<{
  modelValue: boolean
  conflicts: ConflictRow[]
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  (e: 'confirm', decisions: Record<number, ConflictAction>): void
  (e: 'cancel'): void
}>()

const settings = useSettingsStore()
const rows = ref<ConflictRowState[]>([])

/** 每次打开都从 props 深拷一份 — 取消时不能污染父组件的数据 */
watch(
  () => props.modelValue,
  (open) => {
    if (!open) return
    rows.value = props.conflicts.map((c) => ({ ...c, action: 'skip' as ConflictAction }))
  },
  { immediate: true }
)

const overwriteCount = computed(() => rows.value.filter((r) => r.action === 'overwrite').length)
const hasDirectory = computed(() => rows.value.some((r) => r.directory))

function setAll(action: ConflictAction) {
  for (const r of rows.value) {
    // 目录不支持覆盖 — 「全部覆盖」跳过这些行, 不擅自替用户做无效选择
    if (action === 'overwrite' && r.directory) continue
    r.action = action
  }
}

function onConfirm() {
  const decisions: Record<number, ConflictAction> = {}
  for (const r of rows.value) decisions[r.uid] = r.action
  emit('confirm', decisions)
}
</script>

<style scoped>
.conflict-notice {
  margin-bottom: 12px;
}

.conflict-toolbar {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.conflict-toolbar__summary {
  flex: 1;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

.conflict-table {
  width: 100%;
}

.conflict-tag {
  color: var(--el-color-warning);
}

.conflict-hint {
  margin: 10px 0 0;
  color: var(--el-color-warning);
  font-size: 12px;
  line-height: 1.6;
}
</style>

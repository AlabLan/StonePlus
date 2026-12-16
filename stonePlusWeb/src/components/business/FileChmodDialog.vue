<template>
  <el-dialog
    :model-value="modelValue"
    title="修改权限"
    width="480px"
    :close-on-click-modal="false"
    @update:model-value="$emit('update:modelValue', $event)"
    @open="onOpen"
  >
    <div
      v-loading="submitting"
      class="chmod-body"
    >
      <div class="chmod-target">
        <span class="chmod-target__name">{{ entry?.name }}</span>
        <span class="chmod-target__perm">{{ entry?.permissions }}</span>
      </div>

      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="chmod-note"
      >
        权限按「属主 / 组 / 其他」三组控制。如需修改文件属主或组 (chown), 当前版本不支持, 请使用远程终端。
      </el-alert>

      <div class="chmod-grid">
        <div class="chmod-grid__row chmod-grid__row--head">
          <span />
          <span>读</span>
          <span>写</span>
          <span>执行</span>
          <span>数字</span>
        </div>
        <div
          v-for="(role, roleKey) in grid"
          :key="roleKey"
          class="chmod-grid__row"
        >
          <span class="chmod-grid__role">{{ ROLE_LABELS[roleKey as keyof typeof ROLE_LABELS] }}</span>
          <el-checkbox
            v-model="role.read"
            @change="syncFromGrid"
          />
          <el-checkbox
            v-model="role.write"
            @change="syncFromGrid"
          />
          <el-checkbox
            v-model="role.execute"
            @change="syncFromGrid"
          />
          <code class="chmod-grid__octal">{{ roleOctal(roleKey as RoleKey) }}</code>
        </div>
      </div>

      <el-form
        label-width="90px"
        class="chmod-form"
      >
        <el-form-item label="权限数字">
          <el-input
            v-model="octalInput"
            style="width: 160px"
            placeholder="如 644 / 755"
            @input="syncFromOctal"
          />
          <el-button
            v-for="preset in PRESETS"
            :key="preset"
            size="small"
            style="margin-left: 8px"
            @click="applyPreset(preset)"
          >
            {{ preset }}
          </el-button>
        </el-form-item>
      </el-form>
    </div>

    <template #footer>
      <el-button @click="$emit('update:modelValue', false)">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="submitting"
        :disabled="!isValidOctal(octalInput)"
        @click="submit"
      >
        保存
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { chmodFile, type FileEntry, type FileScopeParams } from '@/api/file'
import {
  gridToOctal,
  isValidOctal,
  octalToGrid,
  parsePermissionGrid,
  type PermissionGrid
} from '@/utils/permissions'
import { useErrorHandler } from '@/composables/useErrorHandler'

/**
 * 权限修改对话框: 九宫格复选框与数字输入框双向绑定 (改任一处另一处同步),
 * 附常用预设。属主/组变更 (chown) v1 不支持 — 明确告知走远程终端。
 */
const props = defineProps<{
  modelValue: boolean
  base: FileScopeParams
  entry: FileEntry | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  (e: 'saved'): void
}>()

const { handle } = useErrorHandler()

const ROLE_LABELS = { owner: '属主', group: '属组', other: '其他' } as const
type RoleKey = keyof typeof ROLE_LABELS
const PRESETS = ['644', '600', '755'] as const

const grid = ref<PermissionGrid>(emptyGrid())
const octalInput = ref('644')
const submitting = ref(false)

function emptyGrid(): PermissionGrid {
  return {
    owner: { read: false, write: false, execute: false },
    group: { read: false, write: false, execute: false },
    other: { read: false, write: false, execute: false }
  }
}

function onOpen() {
  if (!props.entry) return
  grid.value = parsePermissionGrid(props.entry.permissionsRaw)
  octalInput.value = gridToOctal(grid.value)
}

function roleOctal(roleKey: RoleKey): string {
  const t = grid.value[roleKey]
  const bits = (t.read ? 4 : 0) | (t.write ? 2 : 0) | (t.execute ? 1 : 0)
  return String(bits)
}

/** 九宫格 → 数字输入框 */
function syncFromGrid() {
  octalInput.value = gridToOctal(grid.value)
}

/** 数字输入框 → 九宫格 (合法时同步, 非法时保留输入等用户改完) */
function syncFromOctal() {
  const parsed = octalToGrid(octalInput.value)
  if (parsed) grid.value = parsed
}

function applyPreset(preset: string) {
  const parsed = octalToGrid(preset)
  if (parsed) {
    grid.value = parsed
    octalInput.value = preset
  }
}

watch(
  () => props.modelValue,
  (v) => {
    if (v) onOpen()
  }
)

async function submit() {
  if (!props.entry) return
  submitting.value = true
  try {
    await chmodFile({ ...props.base, path: props.entry.path, permissions: octalInput.value.trim() })
    ElMessage.success('权限已更新')
    emit('update:modelValue', false)
    emit('saved')
  } catch (e) {
    handle(e)
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.chmod-target {
  display: flex;
  align-items: baseline;
  gap: 12px;
  margin-bottom: 12px;
}

.chmod-target__name {
  font-weight: 600;
  word-break: break-all;
}

.chmod-target__perm {
  color: var(--el-text-color-secondary);
  font-family: monospace;
}

.chmod-note {
  margin-bottom: 16px;
}

.chmod-grid {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  padding: 8px 16px;
  margin-bottom: 16px;
}

.chmod-grid__row {
  display: grid;
  grid-template-columns: 64px 1fr 1fr 1fr 64px;
  align-items: center;
  text-align: center;
  padding: 4px 0;
}

.chmod-grid__row--head {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.chmod-grid__role {
  text-align: left;
  font-size: 13px;
}

.chmod-grid__octal {
  color: var(--el-text-color-secondary);
  font-family: monospace;
}
</style>

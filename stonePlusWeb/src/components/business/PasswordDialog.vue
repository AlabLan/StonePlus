<template>
  <el-dialog
    :model-value="modelValue"
    title="账号明文密码"
    width="480px"
    :close-on-click-modal="false"
    @update:model-value="(v) => emit('update:modelValue', v)"
  >
    <div v-loading="loading">
      <el-form
        v-if="data"
        label-width="100px"
      >
        <el-form-item label="账号 ID">
          <span class="password-dialog__value">{{ data.id ?? '-' }}</span>
        </el-form-item>
        <el-form-item label="用户名">
          <span class="password-dialog__value">{{ data.username ?? '-' }}</span>
        </el-form-item>
        <el-form-item label="密码">
          <!--
            readonly (而非 disabled) 让用户能手动选中按 Ctrl/Cmd+C 复制;
            复制按钮一键兜底. 双通道覆盖.
          -->
          <el-input
            :model-value="data.password ?? ''"
            readonly
            class="password-dialog__password"
          >
            <template #append>
              <el-button
                :icon="DocumentCopy"
                @click="copyToClipboard(data.password)"
              >
                复制
              </el-button>
            </template>
          </el-input>
        </el-form-item>
      </el-form>
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        title="高敏字段: 仅供运维排障 / SSH 接管; 需 POWER_USER 或 ADMIN 角色, 操作日志将被记录"
        style="margin-top: 8px"
      />
    </div>
    <template #footer>
      <el-button @click="emit('update:modelValue', false)">
        关闭
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { DocumentCopy } from '@element-plus/icons-vue'
import type { PlainPasswordVO } from '@/api/account'
import { copyToClipboard } from '@/composables/useClipboard'

withDefaults(
  defineProps<{
    /** v-model: dialog 显隐 */
    modelValue: boolean
    /** 加载中: 调接口期间显示 */
    loading?: boolean
    /** 密码数据; null = 未加载完成或加载失败 */
    data: PlainPasswordVO | null
  }>(),
  { loading: false }
)

const emit = defineEmits<{
  'update:modelValue': [boolean]
}>()
</script>

<style scoped>
.password-dialog__value {
  font-family: var(--sp-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  color: var(--sp-text-primary);
}

/* 密码字段全宽 + 让光标可选中 */
.password-dialog__password {
  width: 100%;
}

.password-dialog__password :deep(input) {
  font-family: var(--sp-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  cursor: text;
}
</style>

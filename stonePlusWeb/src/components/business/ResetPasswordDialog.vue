<template>
  <el-dialog
    :model-value="modelValue"
    title="重置密码"
    width="420px"
    :close-on-click-modal="false"
    @update:model-value="(v) => emit('update:modelValue', v)"
    @open="onOpen"
  >
    <p class="reset-password-dialog__context">
      正在为 <strong>{{ user?.username }}</strong> 重置密码
    </p>
    <el-form
      ref="formRef"
      :model="form"
      :rules="rules"
      label-width="100px"
    >
      <el-form-item
        label="新密码"
        prop="newPassword"
      >
        <el-input
          v-model="form.newPassword"
          type="password"
          :placeholder="PLATFORM_PASSWORD_DESCRIPTION"
          show-password
        />
      </el-form-item>
      <el-form-item
        label="确认密码"
        prop="confirmPassword"
      >
        <el-input
          v-model="form.confirmPassword"
          type="password"
          show-password
        />
      </el-form-item>
    </el-form>
    <el-alert
      type="warning"
      :closable="false"
      show-icon
    >
      重置成功后该用户所有 session 会被强制下线, 需用新密码重新登录.
    </el-alert>

    <template #footer>
      <el-button @click="emit('update:modelValue', false)">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="saving"
        @click="onSubmit"
      >
        重置
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import type { FormInstance, FormRules } from 'element-plus'
import { ElMessage } from 'element-plus'
import * as adminApi from '@/api/admin'
import type { UserVO } from '@/api/admin'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { PLATFORM_PASSWORD_DESCRIPTION, platformPasswordError } from '@/utils/passwordRule'

const props = defineProps<{
  modelValue: boolean
  user: UserVO | null
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  saved: [user: UserVO]
}>()

const { handle } = useErrorHandler()
const formRef = ref<FormInstance | null>(null)
const saving = ref(false)

const form = reactive({
  newPassword: '',
  confirmPassword: ''
})

const rules: FormRules = {
  newPassword: [
    {
      // 长度 + 含字母/数字 + 字符集白名单合并为一条, 具体原因由 platformPasswordError 给出;
      // 与后端 UpdateUserRequest 的 @Pattern 逐字对齐 (见 utils/passwordRule.ts).
      required: true,
      message: '请输入新密码',
      validator: (_rule, value: string, cb) => {
        const error = platformPasswordError(value)
        if (error) return cb(new Error(error))
        cb()
      },
      trigger: 'blur'
    }
  ],
  confirmPassword: [
    {
      required: true,
      validator: (_rule, value: string, cb) => {
        if (!value) return cb(new Error('请再次输入新密码'))
        if (value !== form.newPassword) return cb(new Error('两次输入不一致'))
        cb()
      },
      trigger: 'blur'
    }
  ]
}

function onOpen() {
  form.newPassword = ''
  form.confirmPassword = ''
}

async function onSubmit() {
  if (!props.user) return
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return

  saving.value = true
  try {
    const saved = await adminApi.updateUser(props.user.id, { password: form.newPassword })
    ElMessage.success('已重置')
    emit('saved', saved)
    emit('update:modelValue', false)
  } catch (e) {
    handle(e)
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.reset-password-dialog__context {
  margin: 0 0 16px;
  color: var(--sp-text-secondary);
}
</style>
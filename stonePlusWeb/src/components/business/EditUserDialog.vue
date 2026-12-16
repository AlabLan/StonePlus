<template>
  <el-dialog
    :model-value="modelValue"
    title="编辑用户"
    width="480px"
    :close-on-click-modal="false"
    @update:model-value="(v) => emit('update:modelValue', v)"
    @closed="resetForm"
  >
    <el-form
      ref="formRef"
      :model="form"
      :rules="rules"
      label-width="80px"
    >
      <el-form-item
        label="用户名"
        prop="username"
      >
        <el-input
          v-model="form.username"
          maxlength="20"
          show-word-limit
        />
      </el-form-item>
      <el-form-item
        label="邮箱"
        prop="email"
      >
        <el-input v-model="form.email" />
      </el-form-item>
      <el-form-item
        label="手机号"
        prop="phone"
      >
        <el-input
          v-model="form.phone"
          placeholder="可选"
        />
      </el-form-item>
      <el-form-item
        label="状态"
        prop="status"
      >
        <el-select
          v-model="form.status"
          style="width: 100%"
        >
          <el-option
            v-for="(meta, key) in USER_STATUS_META"
            :key="key"
            :label="meta.label"
            :value="key"
          />
        </el-select>
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="emit('update:modelValue', false)">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="saving"
        @click="onSubmit"
      >
        保存
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import type { FormInstance, FormRules } from 'element-plus'
import { ElMessage } from 'element-plus'
import * as adminApi from '@/api/admin'
import type { UpdateUserRequest, UserVO } from '@/api/admin'
import { USER_STATUS, USER_STATUS_META } from '@/constants/enums'
import { useErrorHandler } from '@/composables/useErrorHandler'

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
  username: '',
  email: '',
  phone: '',
  status: USER_STATUS.ACTIVE as UserVO['status']
})

const rules: FormRules = {
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { pattern: /^[A-Za-z][A-Za-z0-9_-]{3,19}$/, message: '以字母开头, 4-20 位字母数字下划线短横线', trigger: 'blur' }
  ],
  email: [{ type: 'email', message: '邮箱格式不合法', trigger: 'blur' }]
}

/**
 * modelValue 打开 + user 非 null 时回填表单.
 * <p>用 {@code watch} 而非 {@code @open} 事件 — Element Plus dialog 的 open 事件
 * 在 happy-dom 测试环境可能延迟触发, watch 配合 {@code immediate} 保证 mount
 * 即同步到位.
 */
watch(
  () => [props.modelValue, props.user] as const,
  ([open, user]) => {
    if (open && user) {
      form.username = user.username
      form.email = user.email ?? ''
      form.phone = user.phone ?? ''
      form.status = user.status
    }
  },
  { immediate: true }
)

function resetForm() {
  formRef.value?.resetFields()
}

async function onSubmit() {
  if (!props.user) return
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return

  saving.value = true
  try {
    const req: UpdateUserRequest = {
      username: form.username.trim(),
      email: form.email.trim(),
      phone: form.phone.trim() || null,
      status: form.status
    }
    const saved = await adminApi.updateUser(props.user.id, req)
    ElMessage.success('已保存')
    emit('saved', saved)
    emit('update:modelValue', false)
  } catch (e) {
    handle(e)
  } finally {
    saving.value = false
  }
}
</script>
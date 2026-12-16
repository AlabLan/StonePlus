<template>
  <div class="register-view">
    <div class="register-view__panel">
      <!-- ============ 品牌区 ============ -->
      <div class="register-view__brand">
        <div class="register-view__logo">
          <svg
            viewBox="0 0 24 24"
            width="22"
            height="22"
            fill="none"
            aria-hidden="true"
          >
            <path
              d="M4 18 L10 6 L14 14 L20 4"
              stroke="currentColor"
              stroke-width="2.2"
              stroke-linecap="round"
              stroke-linejoin="round"
            />
          </svg>
        </div>
        <div class="register-view__product">
          StonePlus
        </div>
        <div class="register-view__tagline">
          注册用户
        </div>
      </div>

      <h1 class="register-view__title">
        创建用户
      </h1>
      <p class="register-view__subtitle">
        注册后用户处于「待审核」状态，待管理员审批后方可登录
      </p>

      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        label-position="top"
        class="register-view__form"
        @submit.prevent="onSubmit"
      >
        <el-form-item
          label="用户名"
          prop="username"
        >
          <el-input
            v-model="form.username"
            placeholder="字母开头, 4-20 位"
            autocomplete="username"
            size="large"
          />
        </el-form-item>
        <el-form-item
          label="密码"
          prop="password"
        >
          <el-input
            v-model="form.password"
            type="password"
            :placeholder="PLATFORM_PASSWORD_DESCRIPTION"
            autocomplete="new-password"
            show-password
            size="large"
          />
        </el-form-item>
        <el-form-item
          label="确认密码"
          prop="confirmPassword"
        >
          <el-input
            v-model="form.confirmPassword"
            type="password"
            placeholder="再次输入"
            autocomplete="new-password"
            show-password
            size="large"
          />
        </el-form-item>
        <el-form-item
          label="邮箱"
          prop="email"
        >
          <el-input
            v-model="form.email"
            placeholder="name@example.com"
            size="large"
          />
        </el-form-item>
        <el-form-item
          label="手机号"
          prop="phone"
        >
          <el-input
            v-model="form.phone"
            placeholder="11 位手机号"
            size="large"
          />
        </el-form-item>
        <el-button
          type="primary"
          size="large"
          :loading="submitting"
          class="register-view__submit"
          @click="onSubmit"
        >
          注册
        </el-button>
      </el-form>

      <p class="register-view__login-link">
        已有用户?
        <el-button
          text
          type="primary"
          @click="router.push('/login')"
        >
          立即登录
        </el-button>
      </p>
    </div>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import * as authApi from '@/api/auth'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { PLATFORM_PASSWORD_DESCRIPTION, platformPasswordError } from '@/utils/passwordRule'

const router = useRouter()
const { handle } = useErrorHandler()

const formRef = ref<FormInstance | null>(null)
const submitting = ref(false)

const form = reactive({
  username: '',
  password: '',
  confirmPassword: '',
  email: '',
  phone: ''
})

const rules: FormRules = {
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    {
      pattern: /^[A-Za-z][A-Za-z0-9_-]{3,19}$/,
      message: '以字母开头, 4-20 位字母数字下划线短横线',
      trigger: 'blur'
    }
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    {
      // 长度 + 含字母/数字 + 字符集白名单合并为一条, 具体原因由 platformPasswordError 给出;
      // 与后端 RegisterRequest 的 @Pattern 逐字对齐 (见 utils/passwordRule.ts).
      validator: (_rule, value, cb) => {
        const error = platformPasswordError(value)
        if (error) cb(new Error(error))
        else cb()
      },
      trigger: 'blur'
    }
  ],
  confirmPassword: [
    { required: true, message: '请再次输入密码', trigger: 'blur' },
    {
      validator: (_rule, value, cb) => {
        if (value !== form.password) cb(new Error('两次输入不一致'))
        else cb()
      },
      trigger: 'blur'
    }
  ],
  email: [
    { required: true, message: '请输入邮箱', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不合法', trigger: 'blur' }
  ],
  phone: [
    { required: true, message: '请输入手机号', trigger: 'blur' },
    {
      pattern: /^1[3-9]\d{9}$/,
      message: '手机号格式不合法',
      trigger: 'blur'
    }
  ]
}

async function onSubmit() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    await authApi.register({
      username: form.username.trim(),
      password: form.password,
      email: form.email.trim(),
      phone: form.phone.trim()
    })
    ElMessage.success('注册成功, 请等待管理员审核后登录')
    router.push('/login')
  } catch (e) {
    handle(e)
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.register-view {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 100vh;
  padding: var(--sp-space-6);
  background: var(--sp-surface-canvas);
}

.register-view__panel {
  width: 100%;
  max-width: 440px;
  padding: var(--sp-space-8) var(--sp-space-8);
  background: var(--sp-surface-raised);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-xl);
  box-shadow: var(--sp-shadow-sm);
}

/* ============ 品牌区 ============ */
.register-view__brand {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--sp-space-2);
  margin-bottom: var(--sp-space-6);
}

.register-view__logo {
  display: grid;
  width: 44px;
  height: 44px;
  place-items: center;
  color: var(--sp-text-on-primary);
  background: linear-gradient(135deg, var(--sp-brand-primary) 0%, var(--sp-accent) 100%);
  border-radius: var(--sp-radius-md);
  margin-bottom: var(--sp-space-2);
  box-shadow: var(--sp-shadow-primary);
  transition: transform 0.2s ease;
}

.register-view__logo:hover {
  transform: scale(1.05);
}

.register-view__product {
  font-size: var(--sp-font-size-lg);
  font-weight: 600;
  letter-spacing: -0.01em;
  color: var(--sp-text-primary);
}

.register-view__tagline {
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-muted);
  letter-spacing: 0.02em;
}

.register-view__title {
  margin: 0 0 var(--sp-space-2);
  font-size: var(--sp-font-size-xl);
  font-weight: 600;
  letter-spacing: -0.02em;
  color: var(--sp-text-primary);
}

.register-view__subtitle {
  margin: 0 0 var(--sp-space-5);
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-muted);
  line-height: 1.5;
}

/* ============ 表单 — label-position="top" 让 5 个输入框起点全对齐 ============ */
.register-view__form {
  display: flex;
  flex-direction: column;
  gap: var(--sp-space-4);
}

.register-view__form :deep(.el-form-item) {
  margin-bottom: 0;
}

.register-view__form :deep(.el-form-item__label) {
  font-weight: 500;
  color: var(--sp-text-secondary);
  font-size: var(--sp-font-size-sm);
  padding: 0 0 var(--sp-space-2);
  line-height: 1.4;
  height: auto;
}

.register-view__submit {
  margin-top: var(--sp-space-2);
  width: 100%;
  height: 44px;
  font-size: var(--sp-font-size-md);
  font-weight: 500;
  background: linear-gradient(135deg, var(--sp-brand-primary) 0%, var(--sp-brand-primary-hover) 100%);
  border: none;
  box-shadow: var(--sp-shadow-primary);
  transition: all 0.18s ease;
}

.register-view__submit:hover {
  transform: translateY(-1px);
  box-shadow: 0 6px 18px rgba(30, 58, 138, 0.28);
}

.register-view__login-link {
  margin: var(--sp-space-5) 0 0;
  text-align: center;
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}

@media (max-width: 480px) {
  .register-view__panel {
    padding: var(--sp-space-6) var(--sp-space-5);
  }
}
</style>

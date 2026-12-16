<template>
  <div class="login-view">
    <!-- ============ 左侧: 品牌区 (深色 + 装饰图) ============ -->
    <aside
      class="login-view__hero"
      aria-hidden="true"
    >
      <div class="login-view__hero-overlay" />

      <div class="login-view__hero-inner">
        <!-- 顶部品牌 -->
        <div class="login-view__brand">
          <div class="login-view__logo">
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
          <div class="login-view__product">
            StonePlus
          </div>
        </div>

        <!-- 主标 + 副标 -->
        <div class="login-view__hero-content">
          <h2 class="login-view__hero-title">
            更稳的基础设施
          </h2>
          <p class="login-view__hero-subtitle">
            我们相信，好的运维是隐于无形的 —— 隐于每一次自动化的执行、可信的访问与可追溯的操作之中。
          </p>

          <!-- 三个亮点 — 横向 3 卡片 -->
          <div class="login-view__features">
            <div class="login-view__feature">
              <div class="login-view__feature-icon">
                <el-icon><Monitor /></el-icon>
              </div>
              <div class="login-view__feature-title">
                自动化先行
              </div>
              <div class="login-view__feature-desc">
                让人专注真正重要的判断
              </div>
            </div>
            <div class="login-view__feature">
              <div class="login-view__feature-icon">
                <el-icon><Key /></el-icon>
              </div>
              <div class="login-view__feature-title">
                安全内建
              </div>
              <div class="login-view__feature-desc">
                高敏操作，每一步都有据可循
              </div>
            </div>
            <div class="login-view__feature">
              <div class="login-view__feature-icon">
                <el-icon><Operation /></el-icon>
              </div>
              <div class="login-view__feature-title">
                简单可依赖
              </div>
              <div class="login-view__feature-desc">
                复杂留在底层，界面回到直觉
              </div>
            </div>
          </div>
        </div>

        <!-- 底部版权 -->
        <div class="login-view__hero-footer">
          © {{ year }} StonePlus · 企业级运维平台
        </div>
      </div>
    </aside>

    <!-- ============ 右侧: 登录表单区 ============ -->
    <main class="login-view__panel">
      <div class="login-view__panel-inner">
        <h1 class="login-view__title">
          登录
        </h1>
        <p class="login-view__subtitle">
          输入账号信息以继续
        </p>

        <el-form
          ref="formRef"
          :model="form"
          :rules="rules"
          label-position="top"
          class="login-view__form"
          @submit.prevent="onSubmit"
        >
          <el-form-item
            label="用户名"
            prop="username"
          >
            <el-input
              v-model="form.username"
              placeholder="请输入用户名"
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
              placeholder="请输入密码"
              autocomplete="current-password"
              show-password
              size="large"
              @keyup.enter="onSubmit"
            />
          </el-form-item>
          <el-button
            type="primary"
            size="large"
            :loading="submitting"
            class="login-view__submit"
            @click="onSubmit"
          >
            登录
          </el-button>
        </el-form>

        <p class="login-view__register-link">
          还没有账号?
          <el-button
            text
            type="primary"
            @click="router.push('/register')"
          >
            立即注册
          </el-button>
        </p>
      </div>
    </main>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { Key, Monitor, Operation } from '@element-plus/icons-vue'
import { useAuthStore } from '@/stores/auth'
import { useErrorHandler } from '@/composables/useErrorHandler'
import loginHeroUrl from '@/assets/login-hero.webp'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const { handle } = useErrorHandler()

const formRef = ref<FormInstance | null>(null)
const submitting = ref(false)
const year = new Date().getFullYear()

/**
 * hero 装饰图走 Vite 资源管线 (import → 内容 hash → 产物落 `/assets/`)。
 * 不能退回 `public/` + 根路径 `url('/login-hero.png')` 的写法: prod fatjar 下
 * `AuthFilter` 白名单只放 `/assets/**` 与 `/index.html`, 根路径的 public 资源未登录访问
 * 会被 401 挡掉——而登录页恰好就是未登录场景, 症状是 hero 静默退化成 background-color。
 */
const heroBg = `url(${loginHeroUrl})`

const form = reactive({
  username: '',
  password: ''
})

const rules: FormRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 6, message: '密码至少 6 位', trigger: 'blur' }
  ]
}

async function onSubmit() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    await auth.login({ username: form.username.trim(), password: form.password })
    await auth.fetchMe()
    const next = (route.query.next as string | undefined) ?? '/'
    ElMessage.success('登录成功')
    router.push(next.startsWith('/') ? next : '/')
  } catch (e) {
    handle(e)
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
/* ============ 整页 — 100vh 横向 flex 容器 ============ */
.login-view {
  display: flex;
  flex-direction: row;
  min-height: 100vh;
  width: 100%;
  background: var(--sp-surface-canvas);
  overflow: hidden;
}

/* ============ 左侧: 品牌区 (深色 + 装饰图) ============ */
.login-view__hero {
  position: relative;
  flex: 0 0 58%;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  padding: var(--sp-space-10) var(--sp-space-12);
  color: #ffffff;
  background-color: #0b1b3d;
  background-image: v-bind(heroBg);
  background-size: cover;
  background-position: center;
  background-repeat: no-repeat;
  overflow: hidden;
}

/* 深色蒙版: 让装饰图变暗, 突出前景文字 */
.login-view__hero-overlay {
  position: absolute;
  inset: 0;
  background: linear-gradient(
    135deg,
    rgba(11, 27, 61, 0.92) 0%,
    rgba(30, 58, 138, 0.78) 60%,
    rgba(20, 184, 166, 0.25) 100%
  );
  pointer-events: none;
}

.login-view__hero-inner {
  position: relative;
  z-index: 1;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  height: 100%;
  gap: var(--sp-space-10);
}

/* 顶部品牌 (与主框架 logo 保持一致) */
.login-view__brand {
  display: flex;
  align-items: center;
  gap: var(--sp-space-3);
}

.login-view__logo {
  display: grid;
  width: 40px;
  height: 40px;
  place-items: center;
  color: var(--sp-text-on-primary);
  background: linear-gradient(135deg, var(--sp-brand-primary) 0%, var(--sp-accent) 100%);
  border-radius: var(--sp-radius-md);
  box-shadow: 0 4px 14px rgba(20, 184, 166, 0.35);
  flex-shrink: 0;
}

.login-view__product {
  font-size: var(--sp-font-size-xl);
  font-weight: 600;
  letter-spacing: -0.01em;
  color: #ffffff;
}

/* 中部主标 */
.login-view__hero-content {
  max-width: 480px;
}

.login-view__hero-title {
  margin: 0 0 var(--sp-space-5);
  font-size: 40px;
  font-weight: 700;
  letter-spacing: -0.02em;
  line-height: 1.2;
  color: #ffffff;
}

.login-view__hero-subtitle {
  margin: 0 0 var(--sp-space-8);
  font-size: var(--sp-font-size-md);
  line-height: 1.7;
  color: rgba(226, 232, 240, 0.85);
}

/* 三个 feature 亮点 — 横向 3 卡片 */
.login-view__features {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: var(--sp-space-4);
  margin-top: var(--sp-space-8);
}

.login-view__feature {
  display: flex;
  flex-direction: column;
  gap: var(--sp-space-3);
  padding: var(--sp-space-5);
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.08);
  border-radius: var(--sp-radius-lg);
  transition: background 0.2s ease, border-color 0.2s ease, transform 0.2s ease;
}

.login-view__feature:hover {
  background: rgba(255, 255, 255, 0.07);
  border-color: rgba(20, 184, 166, 0.35);
  transform: translateY(-2px);
}

.login-view__feature-icon {
  display: grid;
  width: 36px;
  height: 36px;
  place-items: center;
  flex-shrink: 0;
  background: rgba(20, 184, 166, 0.18);
  border: 1px solid rgba(20, 184, 166, 0.35);
  border-radius: var(--sp-radius-md);
  color: var(--sp-accent);
  font-size: 18px;
}

.login-view__feature-icon .el-icon {
  font-size: 18px;
}

.login-view__feature-title {
  font-size: var(--sp-font-size-md);
  font-weight: 600;
  color: #ffffff;
  letter-spacing: 0.01em;
}

.login-view__feature-desc {
  font-size: var(--sp-font-size-sm);
  line-height: 1.6;
  color: rgba(203, 213, 225, 0.8);
}

/* 底部版权 */
.login-view__hero-footer {
  font-size: var(--sp-font-size-xs);
  color: rgba(148, 163, 184, 0.7);
  letter-spacing: 0.02em;
}

/* ============ 右侧: 表单区 (灰画布 + 白卡片, 跟注册页视觉一致) ============ */
.login-view__panel {
  flex: 1 1 auto;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: var(--sp-space-10) var(--sp-space-8);
  background: var(--sp-surface-canvas);
  overflow-y: auto;
}

.login-view__panel-inner {
  width: 100%;
  max-width: 440px;
  padding: var(--sp-space-10) var(--sp-space-8);
  background: var(--sp-surface-raised);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-xl);
  box-shadow: var(--sp-shadow-sm);
}

/* 表单标题 */
.login-view__title {
  margin: 0 0 var(--sp-space-2);
  font-size: var(--sp-font-size-2xl);
  font-weight: 600;
  letter-spacing: -0.02em;
  color: var(--sp-text-primary);
}

.login-view__subtitle {
  margin: 0 0 var(--sp-space-8);
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-muted);
}

/* 表单 — label-position="top" 让标签在输入框上方, 两个输入框自然对齐 */
.login-view__form {
  display: flex;
  flex-direction: column;
  gap: var(--sp-space-5);
}

.login-view__form :deep(.el-form-item) {
  margin-bottom: 0;
}

.login-view__form :deep(.el-form-item__label) {
  font-weight: 500;
  color: var(--sp-text-secondary);
  font-size: var(--sp-font-size-sm);
  padding: 0 0 var(--sp-space-2);
  line-height: 1.4;
  height: auto;
}

.login-view__submit {
  margin-top: var(--sp-space-2);
  width: 100%;
  height: 44px;
  font-size: var(--sp-font-size-md);
  font-weight: 500;
  letter-spacing: 0.01em;
  background: linear-gradient(135deg, var(--sp-brand-primary) 0%, var(--sp-brand-primary-hover) 100%);
  border: none;
  box-shadow: var(--sp-shadow-primary);
  transition: all 0.18s ease;
}

.login-view__submit:hover {
  transform: translateY(-1px);
  box-shadow: 0 6px 18px rgba(30, 58, 138, 0.28);
}

.login-view__register-link {
  margin: var(--sp-space-6) 0 0;
  text-align: center;
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}

/* ============ 响应式: 平板以下单列, 隐藏 hero ============ */
@media (max-width: 960px) {
  .login-view {
    flex-direction: column;
  }

  .login-view__hero {
    flex: 0 0 auto;
    padding: var(--sp-space-6) var(--sp-space-6);
    min-height: 180px;
  }

  .login-view__hero-inner {
    gap: var(--sp-space-4);
  }

  .login-view__hero-title {
    font-size: var(--sp-font-size-xl);
  }

  .login-view__hero-subtitle {
    margin-bottom: 0;
    font-size: var(--sp-font-size-sm);
  }

  .login-view__features {
    grid-template-columns: 1fr;
    gap: var(--sp-space-3);
    margin-top: var(--sp-space-4);
  }

  .login-view__hero-footer {
    display: none;
  }

  .login-view__panel {
    flex: 1 1 auto;
    padding: var(--sp-space-8) var(--sp-space-6);
  }
}

@media (max-width: 480px) {
  .login-view__hero {
    padding: var(--sp-space-5) var(--sp-space-5);
    min-height: 140px;
  }

  .login-view__panel-inner {
    max-width: 100%;
  }
}
</style>

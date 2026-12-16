<template>
  <PageHeader
    title="个人中心"
    subtitle="查看账号信息, 修改邮箱 / 手机 / 密码"
  >
    <template #actions>
      <el-alert
        v-if="isAdmin"
        type="warning"
        :closable="false"
        show-icon
        class="profile-view__admin-banner"
      >
        <template #title>
          <el-button
            text
            type="warning"
            @click="router.push('/admin/users')"
          >
            进入用户管理后台 →
          </el-button>
        </template>
      </el-alert>
    </template>
  </PageHeader>

  <div class="page-body profile-view">
    <!-- ============ Card 1: 基本信息 ============ -->
    <el-card class="profile-view__card">
      <template #header>
        <span class="profile-view__card-title">基本信息</span>
      </template>

      <el-descriptions
        :column="2"
        border
      >
        <el-descriptions-item label="用户名">
          {{ user?.username }}
        </el-descriptions-item>
        <el-descriptions-item label="角色">
          <RoleTags :codes="user?.roles" />
        </el-descriptions-item>
        <el-descriptions-item label="状态">
          <StatusTag
            :value="user?.status ?? ''"
            :meta-map="USER_STATUS_META"
          />
        </el-descriptions-item>
        <el-descriptions-item label="最近登录">
          <TimeDisplay
            v-if="user?.lastLoginAt"
            :iso="user.lastLoginAt"
          />
          <span
            v-else
            class="muted"
          >-</span>
        </el-descriptions-item>
        <el-descriptions-item label="登录 IP">
          {{ user?.lastLoginIp ?? '-' }}
        </el-descriptions-item>
        <el-descriptions-item label="注册时间">
          <TimeDisplay
            v-if="user?.createTime"
            :iso="user.createTime"
          />
          <span
            v-else
            class="muted"
          >-</span>
        </el-descriptions-item>
      </el-descriptions>

      <el-divider />

      <el-form
        ref="profileFormRef"
        :model="profileForm"
        :rules="profileRules"
        label-width="100px"
      >
        <el-form-item
          label="邮箱"
          prop="email"
        >
          <el-input
            v-model="profileForm.email"
            placeholder="name@example.com"
          />
        </el-form-item>
        <el-form-item
          label="手机号"
          prop="phone"
        >
          <el-input
            v-model="profileForm.phone"
            placeholder="可选"
          />
        </el-form-item>
        <el-form-item>
          <el-button
            type="primary"
            :loading="profileSaving"
            @click="onSaveProfile"
          >
            保存
          </el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- ============ Card 2: 修改密码 ============ -->
    <el-card class="profile-view__card">
      <template #header>
        <span class="profile-view__card-title">修改密码</span>
      </template>

      <el-form
        ref="passwordFormRef"
        :model="passwordForm"
        :rules="passwordRules"
        label-width="100px"
      >
        <el-form-item
          label="当前密码"
          prop="oldPassword"
        >
          <el-input
            v-model="passwordForm.oldPassword"
            type="password"
            show-password
          />
        </el-form-item>
        <el-form-item
          label="新密码"
          prop="newPassword"
        >
          <el-input
            v-model="passwordForm.newPassword"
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
            v-model="passwordForm.confirmPassword"
            type="password"
            show-password
          />
        </el-form-item>
        <el-form-item>
          <el-button
            type="primary"
            :loading="passwordSaving"
            @click="onChangePassword"
          >
            修改密码
          </el-button>
        </el-form-item>
      </el-form>
      <el-alert
        type="warning"
        :closable="false"
        show-icon
      >
        修改成功后您的所有 session 会被强制下线, 需用新密码重新登录.
      </el-alert>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import RoleTags from '@/components/common/RoleTags.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import { useAuthStore } from '@/stores/auth'
import { USER_STATUS_META } from '@/constants/enums'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { PLATFORM_PASSWORD_DESCRIPTION, platformPasswordError } from '@/utils/passwordRule'

const auth = useAuthStore()
const router = useRouter()
const { handle } = useErrorHandler()

const user = computed(() => auth.currentUser)
const isAdmin = computed(() => auth.hasPermission('admin:user:manage'))

// ============ Card 1: 基本信息 ============
const profileFormRef = ref<FormInstance | null>(null)
const profileSaving = ref(false)
const profileForm = reactive({ email: '', phone: '' })

const profileRules: FormRules = {
  email: [
    { required: true, message: '请输入邮箱', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不合法', trigger: 'blur' }
  ],
  phone: [
    {
      pattern: /^$|^1[3-9]\d{9}$/,
      message: '手机号格式不合法',
      trigger: 'blur'
    }
  ]
}

watch(
  () => auth.currentUser,
  (u) => {
    if (u) {
      profileForm.email = u.email ?? ''
      profileForm.phone = u.phone ?? ''
    }
  },
  { immediate: true }
)

async function onSaveProfile() {
  const valid = await profileFormRef.value?.validate().catch(() => false)
  if (!valid) return
  profileSaving.value = true
  try {
    await auth.updateProfile({
      email: profileForm.email.trim(),
      phone: profileForm.phone.trim() || null
    })
    ElMessage.success('已将您登出, 请重新登录')
    router.push('/login')
  } catch (e) {
    handle(e)
  } finally {
    profileSaving.value = false
  }
}

// ============ Card 2: 修改密码 ============
const passwordFormRef = ref<FormInstance | null>(null)
const passwordSaving = ref(false)
const passwordForm = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })

const passwordRules: FormRules = {
  oldPassword: [{ required: true, message: '请输入当前密码', trigger: 'blur' }],
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    {
      // 长度 + 含字母/数字 + 字符集白名单合并为一条, 具体原因由 platformPasswordError 给出;
      // 与后端 ChangePasswordRequest 的 @Pattern 逐字对齐 (见 utils/passwordRule.ts).
      validator: (_rule, value, cb) => {
        const error = platformPasswordError(value)
        if (error) cb(new Error(error))
        else cb()
      },
      trigger: 'blur'
    }
  ],
  confirmPassword: [
    { required: true, message: '请再次输入新密码', trigger: 'blur' },
    {
      validator: (_rule, value, cb) => {
        if (value !== passwordForm.newPassword) cb(new Error('两次输入不一致'))
        else cb()
      },
      trigger: 'blur'
    }
  ]
}

async function onChangePassword() {
  const valid = await passwordFormRef.value?.validate().catch(() => false)
  if (!valid) return
  passwordSaving.value = true
  try {
    await auth.changePassword({
      oldPassword: passwordForm.oldPassword,
      newPassword: passwordForm.newPassword
    })
    ElMessage.success('已将您登出, 请重新登录')
    router.push('/login')
  } catch (e) {
    handle(e)
  } finally {
    passwordSaving.value = false
  }
}
</script>

<style scoped>
.profile-view {
  display: flex;
  flex-direction: column;
  gap: var(--sp-space-4);
}

.profile-view__admin-banner {
  padding: var(--sp-space-1) var(--sp-space-3);
}

.profile-view__card-title {
  font-weight: 600;
  color: var(--sp-text-primary);
}
</style>
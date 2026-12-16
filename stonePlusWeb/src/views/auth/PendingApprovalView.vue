<template>
  <div class="pending-view">
    <div class="pending-view__panel">
      <div class="pending-view__icon">
        <svg
          viewBox="0 0 48 48"
          width="40"
          height="40"
          fill="none"
          aria-hidden="true"
        >
          <circle
            cx="24"
            cy="24"
            r="20"
            stroke="currentColor"
            stroke-width="1.5"
          />
          <path
            d="M24 14 V24 L30 28"
            stroke="currentColor"
            stroke-width="2"
            stroke-linecap="round"
            stroke-linejoin="round"
          />
        </svg>
      </div>

      <h1 class="pending-view__title">
        您的用户正在等待管理员审核
      </h1>
      <p class="pending-view__subtitle">
        审批通过后即可登录使用, 请耐心等待
      </p>

      <div class="pending-view__info">
        <el-descriptions
          :column="1"
          border
        >
          <el-descriptions-item label="用户名">
            {{ user?.username ?? '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="注册时间">
            {{ user?.createTime ? formatUtc(user.createTime, settings.timezone) : '-' }}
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
        </el-descriptions>
      </div>

      <el-button
        plain
        class="pending-view__logout"
        size="large"
        @click="onLogout"
      >
        退出登录
      </el-button>
      <p class="pending-view__tip">
        每 30 秒自动检查审批状态; ACTIVE 后自动跳到工作台, LOCKED 后回到登录页
      </p>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import StatusTag from '@/components/common/StatusTag.vue'
import RoleTags from '@/components/common/RoleTags.vue'
import { useAuthStore } from '@/stores/auth'
import { useSettingsStore } from '@/stores/settings'
import { USER_STATUS, USER_STATUS_META } from '@/constants/enums'
import { formatUtc } from '@/utils/datetime'

const auth = useAuthStore()
const settings = useSettingsStore()
const router = useRouter()

const user = computed(() => auth.currentUser)

let pollTimer: ReturnType<typeof setInterval> | null = null

async function checkStatus() {
  try {
    await auth.fetchMe()
    const status = auth.currentUser?.status
    if (status === USER_STATUS.ACTIVE) {
      ElMessage.success('用户已通过审批')
      router.replace('/')
    } else if (status === USER_STATUS.LOCKED) {
      ElMessage.warning('您的用户已被锁定')
      router.replace('/login')
    }
  } catch {
    // 401 已被拦截器处理, 这里静默
  }
}

function onLogout() {
  void auth.logout().then(() => router.replace('/login'))
}

onMounted(() => {
  // 立即拉一次, 然后 30s 轮询
  void checkStatus()
  pollTimer = setInterval(checkStatus, 30_000)
})

onUnmounted(() => {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
})
</script>

<style scoped>
.pending-view {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 100vh;
  padding: var(--sp-space-6);
  background: var(--sp-surface-canvas);
}

.pending-view__panel {
  display: flex;
  flex-direction: column;
  align-items: center;
  width: 100%;
  max-width: 480px;
  padding: var(--sp-space-10) var(--sp-space-8);
  background: var(--sp-surface-raised);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-xl);
  box-shadow: var(--sp-shadow-sm);
}

.pending-view__icon {
  display: grid;
  width: 72px;
  height: 72px;
  place-items: center;
  color: var(--sp-warning);
  background: var(--sp-warning-soft);
  border-radius: 50%;
  margin-bottom: var(--sp-space-5);
}

.pending-view__title {
  margin: 0 0 var(--sp-space-2);
  font-size: var(--sp-font-size-xl);
  font-weight: 600;
  letter-spacing: -0.01em;
  text-align: center;
  color: var(--sp-text-primary);
}

.pending-view__subtitle {
  margin: 0 0 var(--sp-space-6);
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
  text-align: center;
}

.pending-view__info {
  width: 100%;
  margin-bottom: var(--sp-space-6);
}

.pending-view__logout {
  width: 100%;
  height: 44px;
  font-size: var(--sp-font-size-md);
}

.pending-view__tip {
  margin: var(--sp-space-3) 0 0;
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-xs);
  text-align: center;
  line-height: 1.6;
}
</style>

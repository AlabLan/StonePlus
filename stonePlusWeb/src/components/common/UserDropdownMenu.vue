<template>
  <div class="user-dropdown-menu">
    <!-- ============ 未登录 ============ -->
    <template v-if="!auth.isAuthenticated">
      <el-button
        text
        class="auth-link"
        @click="router.push('/login')"
      >
        登录
      </el-button>
      <el-button
        text
        type="primary"
        class="auth-link"
        @click="router.push('/register')"
      >
        注册
      </el-button>
    </template>

    <!-- ============ 已登录 ============ -->
    <el-dropdown
      v-else
      trigger="click"
      @command="onCommand"
    >
      <button
        type="button"
        class="user-dropdown-menu__trigger"
        aria-label="用户菜单"
      >
        <UserAvatar
          v-if="auth.currentUser"
          :username="auth.currentUser.username"
          :size="32"
          class="user-dropdown-menu__avatar"
        />
        <span class="user-dropdown-menu__name">{{ auth.currentUser?.username }}</span>
        <el-icon class="user-dropdown-menu__icon">
          <ArrowDown />
        </el-icon>
      </button>
      <template #dropdown>
        <el-dropdown-menu>
          <div class="user-dropdown-menu__header">
            <div class="user-dropdown-menu__header-name">
              {{ auth.currentUser?.username }}
            </div>
            <RoleTags
              :codes="auth.roles"
              :max="1"
              class="user-dropdown-menu__header-role"
            />
          </div>
          <el-dropdown-item command="profile">
            <el-icon><User /></el-icon>
            <span>个人中心</span>
          </el-dropdown-item>
          <el-dropdown-item
            command="logout"
            divided
          >
            <el-icon><SwitchButton /></el-icon>
            <span>登出</span>
          </el-dropdown-item>
        </el-dropdown-menu>
      </template>
    </el-dropdown>
  </div>
</template>

<script setup lang="ts">
import { useRouter } from 'vue-router'
import { ArrowDown, User, SwitchButton } from '@element-plus/icons-vue'
import UserAvatar from './UserAvatar.vue'
import RoleTags from './RoleTags.vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = useRouter()

type Command = 'profile' | 'logout'

function onCommand(cmd: string | number | null) {
  switch (cmd as Command) {
    case 'profile':
      router.push('/profile')
      break
    case 'logout':
      // store.logout 仅清 auth + 调 api.logout; 路由跳转由 caller 触发 (避免 store 内 useRouter 丢 inject 上下文)
      void auth.logout().then(() => router.push('/login'))
      break
  }
}
</script>

<style scoped>
.user-dropdown-menu {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-space-1);
}

.auth-link {
  font-weight: 500;
}

.user-dropdown-menu__trigger {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-space-2);
  padding: 4px 8px;
  background: transparent;
  border: 0;
  border-radius: var(--sp-radius-md);
  color: var(--sp-text-secondary);
  cursor: pointer;
  transition: background 0.15s ease;
}

.user-dropdown-menu__trigger:hover,
.user-dropdown-menu__trigger:focus-visible {
  background: var(--sp-surface-hover);
  outline: none;
}

.user-dropdown-menu__avatar {
  flex-shrink: 0;
}

.user-dropdown-menu__name {
  max-width: 120px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--sp-font-size-sm);
  font-weight: 500;
}

.user-dropdown-menu__icon {
  font-size: 10px;
}

.user-dropdown-menu__header {
  display: flex;
  flex-direction: column;
  gap: var(--sp-space-1);
  padding: 8px 12px;
  min-width: 160px;
  border-bottom: 1px solid var(--sp-border);
}

.user-dropdown-menu__header-name {
  font-weight: 600;
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-primary);
}

.user-dropdown-menu__header-role :deep(.el-tag) {
  align-self: flex-start;
}

@media (max-width: 768px) {
  .user-dropdown-menu__name {
    display: none;
  }
}
</style>
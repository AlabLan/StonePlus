<template>
  <div class="row-actions">
    <el-button
      v-if="user.status === 'PENDING_APPROVAL'"
      type="primary"
      link
      @click="emit('approve', user)"
    >
      审批
    </el-button>
    <el-button
      v-else
      type="primary"
      link
      @click="emit('detail', user)"
    >
      详情
    </el-button>
    <el-dropdown
      trigger="click"
      @command="(cmd) => onCommand(cmd as UserAction)"
    >
      <el-button
        text
        aria-label="更多操作"
        class="row-more-btn"
      >
        更多<el-icon class="row-more-btn__icon">
          <ArrowDown />
        </el-icon>
      </el-button>
      <template #dropdown>
        <el-dropdown-menu>
          <el-dropdown-item
            command="edit"
          >
            <el-icon><Edit /></el-icon>编辑
          </el-dropdown-item>
          <el-dropdown-item
            v-permission="'admin:role:manage'"
            command="assignRoles"
            :disabled="isSelf"
          >
            <el-icon><Key /></el-icon>分配角色
          </el-dropdown-item>
          <el-dropdown-item
            v-permission="'admin:role:manage'"
            command="viewPerms"
          >
            <el-icon><View /></el-icon>查看实际权限
          </el-dropdown-item>
          <el-dropdown-item
            command="resetPassword"
          >
            <el-icon><Key /></el-icon>重置密码
          </el-dropdown-item>
          <el-dropdown-item
            :command="toggleCommand"
            divided
            :disabled="isSelf"
          >
            <el-icon><Lock /></el-icon>{{ toggleLabel }}
          </el-dropdown-item>
        </el-dropdown-menu>
      </template>
    </el-dropdown>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { ArrowDown, Edit, Key, Lock, View } from '@element-plus/icons-vue'
import type { UserVO } from '@/api/admin'

// v3: 调整角色 (PUT /admin/users/{id}/role) 已随 user.role 列废弃 —
// 角色变更统一走「分配角色」(assignUserRoles 多角色 g 行).
type UserAction = 'edit' | 'assignRoles' | 'viewPerms' | 'resetPassword' | 'lock' | 'unlock'

const props = defineProps<{
  user: UserVO
  currentUserId: string
}>()

const emit = defineEmits<{
  detail: [user: UserVO]
  approve: [user: UserVO]
  edit: [user: UserVO]
  assignRoles: [user: UserVO]
  viewPerms: [user: UserVO]
  resetPassword: [user: UserVO]
  toggleLock: [user: UserVO]
}>()

const isSelf = computed(() => props.user.id === props.currentUserId)

const toggleLabel = computed(() => {
  switch (props.user.status) {
    case 'PENDING_APPROVAL':
      return '拒绝注册'
    case 'ACTIVE':
      return '锁定'
    case 'LOCKED':
      return '解锁'
    default:
      return '切换状态'
  }
})

const toggleCommand = computed<UserAction>(() =>
  props.user.status === 'LOCKED' ? 'unlock' : 'lock'
)

function onCommand(action: UserAction) {
  switch (action) {
    case 'edit':
      emit('edit', props.user)
      break
    case 'assignRoles':
      emit('assignRoles', props.user)
      break
    case 'viewPerms':
      emit('viewPerms', props.user)
      break
    case 'resetPassword':
      emit('resetPassword', props.user)
      break
    case 'lock':
    case 'unlock':
      emit('toggleLock', props.user)
      break
  }
}
</script>

<style scoped>
.row-actions {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-space-2);
}

.row-more-btn {
  display: inline-flex;
  align-items: center;
  padding: 4px 6px;
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-secondary);
}

.row-more-btn:hover {
  color: var(--sp-brand-primary);
}

.row-more-btn__icon {
  margin-left: 2px;
  font-size: 10px;
}
</style>

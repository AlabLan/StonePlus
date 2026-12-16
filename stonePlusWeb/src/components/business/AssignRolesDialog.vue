<template>
  <el-dialog
    :model-value="modelValue"
    title="分配角色"
    width="480px"
    @update:model-value="(v: boolean) => emit('update:modelValue', v)"
  >
    <div
      v-if="user"
      v-loading="loading"
      class="assign-roles"
    >
      <div class="assign-roles__user">
        <span>用户 <b>{{ user.username }}</b></span>
        <RoleTags :codes="currentCodes" />
      </div>
      <el-select
        v-model="selected"
        multiple
        filterable
        collapse-tags
        collapse-tags-tooltip
        class="assign-roles__select"
        placeholder="选择角色 (可多选; 清空 = 零权限账号)"
      >
        <el-option
          v-for="role in roleOptions"
          :key="role.code"
          :value="role.code"
          :disabled="selfAdminLocked && role.code === ADMIN_ROLE_CODE"
          :label="role.name"
        >
          <span class="option">{{ role.name }} ({{ role.code }})</span>
          <el-tag
            v-if="selfAdminLocked && role.code === ADMIN_ROLE_CODE"
            size="small"
            type="danger"
            effect="plain"
          >
            不可移除自身 ADMIN
          </el-tag>
          <el-tag
            v-else-if="role.builtin"
            size="small"
            type="info"
            effect="plain"
          >
            预置
          </el-tag>
        </el-option>
      </el-select>
      <div class="muted">
        分配直改直生效 (g 行), 并记变更审计; 含 ADMIN 绑定的自杀保护由后端兜底.
      </div>
    </div>
    <template #footer>
      <el-button @click="emit('update:modelValue', false)">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="saving"
        :disabled="loading"
        @click="onSave"
      >
        保存
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import RoleTags from '@/components/common/RoleTags.vue'
import * as permApi from '@/api/permission'
import type { RoleVO } from '@/api/permission'
import type { UserVO } from '@/api/admin'
import { ADMIN_ROLE_CODE } from '@/constants/roles'
import { useAuthStore } from '@/stores/auth'
import { useErrorHandler } from '@/composables/useErrorHandler'

const props = defineProps<{
  modelValue: boolean
  user: UserVO | null
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  saved: []
}>()

const { handle } = useErrorHandler()
const auth = useAuthStore()

const roleOptions = ref<RoleVO[]>([])
const selected = ref<string[]>([])
/** 打开时服务端当前绑定 (头部展示当前角色 tags). */
const currentCodes = ref<string[]>([])
const loading = ref(false)
const saving = ref(false)

const isSelf = computed(() => props.user != null && props.user.id === auth.currentUser?.id)
/** 前端友好置灰: 自己已绑 ADMIN 时不可在下拉里取消勾选 (后端自杀保护仍为准绳). */
const selfAdminLocked = computed(() => isSelf.value && currentCodes.value.includes(ADMIN_ROLE_CODE))

/**
 * 打开驱动用 watch + immediate (非 @open — initial modelValue=true 时 @open 不触发).
 */
watch(
  () => props.modelValue,
  (open) => {
    if (open) loadContext()
  },
  { immediate: true }
)

async function loadContext() {
  const user = props.user
  if (!user) return
  loading.value = true
  try {
    const [roles, binding] = await Promise.all([
      permApi.listRoles(),
      permApi.getUserRoles(user.id)
    ])
    roleOptions.value = roles
    currentCodes.value = binding.roleCodes ?? []
    selected.value = [...currentCodes.value]
  } catch (e) {
    handle(e)
  } finally {
    loading.value = false
  }
}

async function onSave() {
  const user = props.user
  if (!user) return
  saving.value = true
  try {
    // 前端自杀保护只置灰不强制 (v3: 自杀类判定以后端 g 行为准);
    // 若当前勾选中不含 ADMIN 而用户恰是自身, 后端会拒绝.
    await permApi.assignUserRoles(user.id, [...selected.value])
    ElMessage.success('角色分配已保存')
    emit('update:modelValue', false)
    emit('saved')
  } catch (e) {
    handle(e, { silent: true })
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.assign-roles__user {
  display: flex;
  align-items: center;
  gap: var(--sp-space-2);
  margin-bottom: var(--sp-space-3);
}

.assign-roles__select {
  width: 100%;
  margin-bottom: var(--sp-space-2);
}

.assign-roles :deep(.el-select-dropdown__item) .el-tag {
  margin-left: var(--sp-space-2);
}

.option {
  margin-right: var(--sp-space-2);
}

.muted {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}
</style>

<template>
  <el-dialog
    :model-value="modelValue"
    title="审批注册"
    width="460px"
    :close-on-click-modal="false"
    @update:model-value="(v) => emit('update:modelValue', v)"
  >
    <p class="approve-user-dialog__context">
      正在审批 <strong>{{ user?.username }}</strong> 的注册申请
    </p>
    <el-form v-loading="rolesLoading">
      <el-form-item label="分配角色">
        <el-select
          v-model="roles"
          multiple
          collapse-tags
          collapse-tags-tooltip
          placeholder="选择角色 (可多选; 不选 = 零权限账号)"
          class="approve-user-dialog__select"
        >
          <el-option
            v-for="r in roleOptions"
            :key="r.code"
            :value="r.code"
            :disabled="r.code === ADMIN_ROLE_CODE"
            :label="r.name"
          >
            <span class="approve-user-dialog__option-name">{{ r.name }} ({{ r.code }})</span>
            <el-tag
              v-if="r.code === ADMIN_ROLE_CODE"
              size="small"
              type="danger"
              effect="plain"
            >
              不可通过审批分配
            </el-tag>
            <el-tag
              v-else-if="r.builtin"
              size="small"
              type="info"
              effect="plain"
            >
              预置
            </el-tag>
          </el-option>
        </el-select>
      </el-form-item>
    </el-form>
    <el-alert
      v-if="rolesLoadError"
      type="error"
      :closable="false"
      show-icon
      class="approve-user-dialog__alert"
      :title="rolesLoadError"
    />
    <el-alert
      type="info"
      :closable="false"
      show-icon
      class="approve-user-dialog__alert"
    >
      审批通过后该用户状态变为 ACTIVE, 可立即登录使用; 不选角色 = 零权限账号, 需后续在「分配角色」单独绑定. ADMIN 角色不可通过审批分配.
    </el-alert>

    <template #footer>
      <el-button @click="emit('update:modelValue', false)">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="saving"
        :disabled="rolesLoading || !!rolesLoadError"
        @click="onSubmit"
      >
        通过
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import * as adminApi from '@/api/admin'
import * as permApi from '@/api/permission'
import type { UserVO } from '@/api/admin'
import type { RoleVO } from '@/api/permission'
import { ADMIN_ROLE_CODE } from '@/constants/roles'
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
const saving = ref(false)
const rolesLoading = ref(false)
const rolesLoadError = ref<string | null>(null)
const roleOptions = ref<RoleVO[]>([])
const roles = ref<string[]>([])

/**
 * 打开驱动用 watch + immediate (而非 el-dialog @open) — initial modelValue=true
 * 挂载时 @open 不触发 (单测 / 程序化直开场景), watch 两者都覆盖.
 */
watch(
  () => props.modelValue,
  (open) => {
    if (!open) return
    roles.value = []
    rolesLoadError.value = null
    loadRoles()
  },
  { immediate: true }
)

/** 拉角色清单 (供多选; ADMIN 置灰, 后端 40_021 双保险). */
async function loadRoles() {
  rolesLoading.value = true
  try {
    roleOptions.value = await permApi.listRoles()
  } catch (e) {
    rolesLoadError.value = handle(e, { silent: true }) ?? '角色列表加载失败, 请稍后重试'
  } finally {
    rolesLoading.value = false
  }
}

async function onSubmit() {
  if (!props.user) return
  saving.value = true
  try {
    // 空数组合法 (v3: 零权限 ACTIVE 用户)
    const saved = await adminApi.approveUser(props.user.id, { roles: [...roles.value] })
    ElMessage.success('已通过审批')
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
.approve-user-dialog__context {
  margin: 0 0 16px;
  color: var(--sp-text-secondary);
}

.approve-user-dialog__select {
  width: 100%;
}

.approve-user-dialog__option-name {
  margin-right: var(--sp-space-2);
}

.approve-user-dialog__alert + .approve-user-dialog__alert {
  margin-top: var(--sp-space-2);
}

.approve-user-dialog :deep(.el-select-dropdown__item .el-tag) {
  margin-left: var(--sp-space-2);
}
</style>

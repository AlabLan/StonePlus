<template>
  <PageHeader
    :title="pageTitle"
    subtitle="查看 / 编辑 / 审批系统用户"
  />

  <div class="page-body">
    <el-tabs
      v-model="activeTab"
      class="user-list__tabs"
    >
      <el-tab-pane
        label="全部用户"
        name="all"
      />
      <el-tab-pane
        label="待审核"
        name="pending"
      />
    </el-tabs>

    <el-form
      :inline="true"
      :model="filter"
      class="filter-bar"
    >
      <el-form-item label="关键字">
        <el-input
          v-model="filter.keyword"
          placeholder="用户名 / 邮箱 / 手机号"
          clearable
          style="width: 240px"
          @keyup.enter="reload"
        />
      </el-form-item>
      <el-form-item
        v-if="activeTab === 'all'"
        label="状态"
      >
        <el-select
          v-model="filter.status"
          clearable
          placeholder="全部"
          style="width: 140px"
        >
          <el-option
            v-for="(meta, key) in USER_STATUS_META"
            :key="key"
            :label="meta.label"
            :value="key"
          />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button
          type="primary"
          :icon="Search"
          @click="reload"
        >
          查询
        </el-button>
        <el-button
          :icon="Refresh"
          @click="resetFilter"
        >
          重置
        </el-button>
      </el-form-item>
    </el-form>

    <el-table
      v-loading="loading"
      :data="rows"
    >
      <el-table-column
        prop="username"
        label="用户名"
        min-width="120"
      />
      <el-table-column
        label="邮箱"
        min-width="180"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          <span>{{ row.email || '-' }}</span>
        </template>
      </el-table-column>
      <el-table-column
        label="手机号"
        min-width="120"
      >
        <template #default="{ row }">
          <span>{{ row.phone || '-' }}</span>
        </template>
      </el-table-column>
      <el-table-column
        label="角色"
        min-width="180"
      >
        <template #default="{ row }">
          <UserRolesCell :user="(row as unknown as UserVO)" />
        </template>
      </el-table-column>
      <el-table-column
        label="状态"
        width="100"
      >
        <template #default="{ row }">
          <StatusTag
            :value="row.status"
            :meta-map="USER_STATUS_META"
          />
        </template>
      </el-table-column>
      <el-table-column
        label="最近登录"
        min-width="160"
      >
        <template #default="{ row }">
          <TimeDisplay
            v-if="row.lastLoginAt"
            :iso="row.lastLoginAt"
          />
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="操作"
        width="170"
        fixed="right"
      >
        <template #default="{ row }">
          <UserTableActions
            :user="(row as unknown as UserVO)"
            :current-user-id="currentUserId ?? ''"
            @approve="openApprove"
            @edit="openEdit"
            @assign-roles="openAssignRoles"
            @view-perms="openViewPerms"
            @reset-password="openResetPassword"
            @toggle-lock="onToggleLock"
          />
        </template>
      </el-table-column>
      <template #empty>
        <EmptyState />
      </template>
    </el-table>

    <div class="pagination">
      <el-pagination
        v-model:current-page="page.current"
        v-model:page-size="page.size"
        :total="total"
        :page-sizes="[10, 20, 50, 100]"
        layout="total, sizes, prev, pager, next"
        @size-change="reload"
        @current-change="reload"
      />
    </div>
  </div>

  <!-- ============ dialogs ============ -->
  <EditUserDialog
    v-model="editDialogVisible"
    :user="dialogTarget"
    @saved="onSaved"
  />
  <ResetPasswordDialog
    v-model="resetPwdDialogVisible"
    :user="dialogTarget"
    @saved="onSaved"
  />
  <ApproveUserDialog
    v-model="approveDialogVisible"
    :user="dialogTarget"
    @saved="onSaved"
  />
  <AssignRolesDialog
    v-model="assignRolesDialogVisible"
    :user="dialogTarget"
    @saved="onSaved"
  />
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search, Refresh } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import UserTableActions from '@/components/business/UserTableActions.vue'
import UserRolesCell from '@/components/business/UserRolesCell.vue'
import EditUserDialog from '@/components/business/EditUserDialog.vue'
import ResetPasswordDialog from '@/components/business/ResetPasswordDialog.vue'
import ApproveUserDialog from '@/components/business/ApproveUserDialog.vue'
import AssignRolesDialog from '@/components/business/AssignRolesDialog.vue'
import * as adminApi from '@/api/admin'
import type { PageQueryOfUser, UserVO } from '@/api/admin'
import { USER_STATUS, USER_STATUS_META } from '@/constants/enums'
import { useAuthStore } from '@/stores/auth'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { isCancelError } from '@/utils/errors'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const { handle } = useErrorHandler()

const currentUserId = computed(() => auth.currentUser?.id ?? null)

// ============ Tab (all / pending) — 路由驱动 ============
const activeTab = ref<'all' | 'pending'>(
  route.name === 'admin-user-pending' ? 'pending' : 'all'
)

const tabRouteName = (tab: 'all' | 'pending') =>
  tab === 'pending' ? 'admin-user-pending' : 'admin-user-list'

/** 页头标题随 tab/入口变化 (待审核用户菜单进来仍写"用户管理"会与菜单名打架). */
const pageTitle = computed(() => (activeTab.value === 'pending' ? '待审核用户' : '用户管理'))

/**
 * 菜单互跳同步 (「用户管理」/「待审核用户」两条路由共享本组件 — 切换时组件复用,
 * setup/onMounted 不重跑, 必须 watch route.name 才能换 tab 并重拉数据).
 * route.name 变化是唯一 reload 触发点 (含 tab 点击经下方 watcher 推路由的间接路径).
 */
watch(
  () => route.name,
  (name, prev) => {
    if (name === prev || (name !== 'admin-user-list' && name !== 'admin-user-pending')) {
      return
    }
    activeTab.value = name === 'admin-user-pending' ? 'pending' : 'all'
    page.current = 1
    reload()
  }
)

/** tab 点击 → 路由跟随 (菜单高亮 / 面包屑 / 浏览器回退一致; reload 交由路由 watcher). */
watch(activeTab, (tab) => {
  if (route.name !== tabRouteName(tab)) {
    void router.push({ name: tabRouteName(tab) })
  }
})

const loading = ref(false)
const rows = ref<UserVO[]>([])
const total = ref(0)
const page = reactive({ current: 1, size: 10 })
// v3: 用户分页查询参数已去 role — 筛选条只剩 keyword/status
const filter = reactive<{ keyword: string; status: string }>({
  keyword: '',
  status: ''
})

async function reload() {
  loading.value = true
  try {
    const query: PageQueryOfUser = {
      current: page.current,
      size: page.size,
      keyword: filter.keyword || undefined,
      // 待审核 tab 恒为 PENDING_APPROVAL 集, 不带 status (避免与待审核过滤相交导致空集)
      status:
        activeTab.value === 'all'
          ? ((filter.status || undefined) as PageQueryOfUser['status'])
          : undefined
    }
    const apiFn = activeTab.value === 'pending' ? adminApi.listPending : adminApi.pageUsers
    const r = await apiFn(query)
    rows.value = r.records
    total.value = r.total
  } catch (e) {
    handle(e)
  } finally {
    loading.value = false
  }
}

function resetFilter() {
  filter.keyword = ''
  filter.status = ''
  page.current = 1
  reload()
}

// ============ Dialog 状态 ============
const dialogTarget = ref<UserVO | null>(null)
const editDialogVisible = ref(false)
const resetPwdDialogVisible = ref(false)
const approveDialogVisible = ref(false)
const assignRolesDialogVisible = ref(false)

function openEdit(user: UserVO) {
  dialogTarget.value = user
  editDialogVisible.value = true
}
function openApprove(user: UserVO) {
  dialogTarget.value = user
  approveDialogVisible.value = true
}
function openAssignRoles(user: UserVO) {
  dialogTarget.value = user
  assignRolesDialogVisible.value = true
}
function openResetPassword(user: UserVO) {
  dialogTarget.value = user
  resetPwdDialogVisible.value = true
}

/** 行内「查看实际权限」→ 权限仿真页反查页签 (预填该用户 + 自动反查). */
function openViewPerms(user: UserVO) {
  router.push({
    name: 'admin-permission-simulate',
    query: { tab: 'effective', userId: user.id }
  })
}

function onSaved() {
  reload()
}

// ============ 行操作: 锁定 / 解锁 / 拒绝 ============
async function onToggleLock(user: UserVO) {
  const newStatus =
    user.status === USER_STATUS.LOCKED ? USER_STATUS.ACTIVE : USER_STATUS.LOCKED
  const action = newStatus === USER_STATUS.LOCKED ? '锁定' : '解锁'
  try {
    await ElMessageBox.confirm(
      `确定${action}用户 ${user.username}?`,
      `${action}用户`,
      { type: 'warning', confirmButtonText: `确认${action}`, cancelButtonText: '取消' }
    )
  } catch (e) {
    if (isCancelError(e)) return
    handle(e)
    return
  }
  try {
    await adminApi.updateUser(user.id, { status: newStatus })
    ElMessage.success(`已${action}`)
    reload()
  } catch (e) {
    handle(e)
  }
}

onMounted(reload)
</script>

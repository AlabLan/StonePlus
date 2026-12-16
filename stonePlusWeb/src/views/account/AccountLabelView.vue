<template>
  <PageHeader
    title="账号标签管理"
    subtitle="维护用于 SSH账号筛选和环境分组的标签字典"
  >
    <template #actions>
      <el-button
        type="primary"
        :icon="Plus"
        @click="openCreate"
      >
        新建标签
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <el-form
      :inline="true"
      :model="filter"
      class="filter-bar"
    >
      <el-form-item label="关键字">
        <el-input
          v-model="filter.keyword"
          placeholder="名称 / 描述"
          clearable
          style="width: 240px"
          @keyup.enter="reload"
        />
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
          @click="reset"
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
        prop="labelName"
        label="标签名"
        min-width="160"
      >
        <template #default="{ row }">
          <el-tag
            :color="row.color"
            effect="dark"
            class="label-chip"
          >
            {{ row.labelName }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="labelDesc"
        label="描述"
        min-width="200"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          <span v-if="row.labelDesc">{{ row.labelDesc }}</span>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="颜色"
        width="100"
      >
        <template #default="{ row }">
          <span v-if="row.color">
            <span
              class="color-swatch"
              :style="{ background: row.color }"
            />
            <code style="margin-left: 6px">{{ row.color }}</code>
          </span>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="创建时间"
        width="180"
      >
        <template #default="{ row }">
          {{ formatUtc(row.createTime, settings.timezone) }}
        </template>
      </el-table-column>
      <el-table-column
        label="操作"
        width="100"
        fixed="right"
      >
        <template #default="{ row }">
          <el-dropdown
            trigger="click"
            @command="(cmd) => onAction(cmd as LabelAction, row as unknown as AccountLabelVO)"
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
                <el-dropdown-item command="edit">
                  编辑
                </el-dropdown-item>
                <el-dropdown-item
                  command="delete"
                  divided
                >
                  删除
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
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

  <el-dialog
    v-model="dialogVisible"
    :title="isEdit ? '编辑标签' : '新建标签'"
    width="480px"
    :close-on-click-modal="false"
    @open="onOpen"
  >
    <el-form
      ref="formRef"
      :model="form"
      :rules="rules"
      label-width="80px"
    >
      <el-form-item
        label="名称"
        prop="labelName"
      >
        <el-input
          v-model="form.labelName"
          placeholder="如 生产账号 / 数据库"
        />
        <div class="form-tip">
          保存时自动转为小写（如 MYSQL → mysql）
        </div>
      </el-form-item>
      <el-form-item
        label="描述"
        prop="labelDesc"
      >
        <el-input
          v-model="form.labelDesc"
          type="textarea"
          :rows="2"
        />
      </el-form-item>
      <el-form-item
        label="颜色"
        prop="color"
      >
        <el-color-picker v-model="form.color" />
        <span
          class="muted"
          style="margin-left: 8px"
        >用作标签底色</span>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="dialogVisible = false">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="saving"
        @click="onSave"
      >
        保存
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { Plus, Search, Refresh, ArrowDown } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { isCancelError } from '@/utils/errors'
import PageHeader from '@/components/common/PageHeader.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import {
  pageAccountLabels,
  createAccountLabel,
  updateAccountLabel,
  deleteAccountLabel,
  getAccountLabelUsage,
  type AccountLabelVO,
  type AccountLabelCreateRequest,
  type AccountLabelUpdateRequest
} from '@/api/accountLabel'
import { formatUtc } from '@/utils/datetime'
import { useSettingsStore } from '@/stores/settings'

const settings = useSettingsStore()
const loading = ref(false)
const rows = ref<AccountLabelVO[]>([])
const total = ref(0)
const page = reactive({ current: 1, size: 10 })
const filter = reactive({ keyword: '' })

const dialogVisible = ref(false)
const saving = ref(false)
const isEdit = ref(false)
const editing = ref<AccountLabelVO | null>(null)
const formRef = ref<FormInstance>()
const { handle } = useErrorHandler()

const DEFAULT_LABEL_COLOR = '#246bfd' as const

const form = reactive<AccountLabelCreateRequest>({
  labelName: '',
  labelDesc: '',
  color: DEFAULT_LABEL_COLOR
})

const rules: FormRules = {
  labelName: [{ required: true, message: '标签名必填', trigger: 'blur' }]
}

async function reload() {
  loading.value = true
  try {
    const r = await pageAccountLabels(
      { current: page.current, size: page.size },
      { keyword: filter.keyword || undefined }
    )
    rows.value = r.records
    total.value = r.total
  } finally {
    loading.value = false
  }
}

function reset() {
  filter.keyword = ''
  page.current = 1
  reload()
}

function openCreate() {
  editing.value = null
  isEdit.value = false
  dialogVisible.value = true
}

function openEdit(l: AccountLabelVO) {
  editing.value = l
  isEdit.value = true
  dialogVisible.value = true
}

function onOpen() {
  form.labelName = editing.value?.labelName ?? ''
  form.labelDesc = editing.value?.labelDesc ?? ''
  form.color = editing.value?.color ?? DEFAULT_LABEL_COLOR
}

async function onSave() {
  if (!formRef.value) return
  await formRef.value.validate()
  saving.value = true
  try {
    const editingLabel = editing.value
    if (isEdit.value && editingLabel) {
      const req: AccountLabelUpdateRequest = {
        labelName: form.labelName,
        labelDesc: form.labelDesc,
        color: form.color
      }
      await updateAccountLabel(editingLabel.id, req)
      ElMessage.success('已更新')
    } else {
      await createAccountLabel({ ...form })
      ElMessage.success('已创建')
    }
    dialogVisible.value = false
    reload()
  } finally {
    saving.value = false
  }
}

type LabelAction = 'edit' | 'delete'

async function onAction(action: LabelAction, row: AccountLabelVO) {
  if (action === 'edit') {
    openEdit(row)
    return
  }
  // delete — 先拉引用计数, 弹窗展示具体数字 (失败时降级到 "会清空所有账号的关联")
  let count = -1
  try {
    count = await getAccountLabelUsage(row.id)
  } catch (e) {
    if (!isCancelError(e)) handle(e)
  }
  const usageHint = count >= 0
    ? count > 0
      ? `当前被 ${count} 个账号引用，删除后将清空这些关联`
      : '当前未被任何账号引用'
    : '会清空所有账号的该标签关联'
  try {
    await ElMessageBox.confirm(
      `删除标签「${row.labelName}」后无法恢复，且${usageHint}，确认继续？`,
      '删除标签',
      {
        type: 'warning',
        confirmButtonText: '确认删除',
        cancelButtonText: '取消'
      }
    )
    await deleteAccountLabel(row.id)
    ElMessage.success('已删除')
    reload()
  } catch (e) {
    // 用户取消 → 静默; API 错误 → toast
    if (!isCancelError(e)) handle(e)
  }
}

onMounted(reload)
</script>

<style scoped>
.label-chip {
  color: var(--sp-surface-raised);
  border: 0;
}

.color-swatch {
  display: inline-block;
  width: 16px;
  height: 16px;
  vertical-align: middle;
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-sm);
}

code {
  padding: 1px 4px;
  font-family: var(--sp-font-mono);
  font-size: var(--sp-font-size-xs);
  background: var(--sp-surface-subtle);
  border-radius: var(--sp-radius-sm);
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

.form-tip {
  margin-top: 4px;
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}
</style>

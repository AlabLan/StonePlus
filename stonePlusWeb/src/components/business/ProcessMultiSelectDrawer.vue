<template>
  <el-drawer
    :model-value="modelValue"
    title="选择纳管"
    size="680px"
    :close-on-click-modal="false"
    direction="rtl"
    @update:model-value="onClose"
  >
    <el-form
      :inline="true"
      :model="filter"
      class="filter-bar"
    >
      <el-form-item label="关键字">
        <el-input
          v-model="filter.keyword"
          placeholder="服务名"
          clearable
          style="width: 180px"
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

    <div class="drawer-body">
      <div class="panel panel-left">
        <div class="panel-title">
          候选纳管
          <el-tag
            size="small"
            type="info"
            effect="plain"
          >
            共 {{ total }}
          </el-tag>
        </div>
        <el-table
          ref="tableRef"
          v-loading="loading"
          :data="rows"
          height="100%"
          @selection-change="onSelectionChange"
        >
          <el-table-column
            type="selection"
            width="44"
          />
          <el-table-column
            label="服务名"
            prop="name"
            min-width="140"
            show-overflow-tooltip
          />
          <el-table-column
            label="业务状态"
            width="110"
          >
            <template #default="{ row }">
              <StatusTag
                :value="row.businessState"
                :meta-map="PROCESS_BUSINESS_STATE_META"
              />
            </template>
          </el-table-column>
          <el-table-column
            label="PID"
            width="90"
          >
            <template #default="{ row }">
              <span>{{ row.mainPid ?? '-' }}</span>
            </template>
          </el-table-column>
          <el-table-column
            label="启动命令"
            min-width="160"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              <span>{{ row.execStart || '-' }}</span>
            </template>
          </el-table-column>
        </el-table>
        <div class="panel-pagination">
          <el-pagination
            v-model:current-page="page.current"
            v-model:page-size="page.size"
            :total="total"
            :page-sizes="[10, 20, 50]"
            layout="total, sizes, prev, pager, next, jumper"
            small
            @size-change="reload"
            @current-change="reload"
          />
        </div>
      </div>

      <div class="panel panel-right">
        <div class="panel-title">
          已选 ({{ selected.length }})
          <el-button
            v-if="selected.length"
            text
            type="danger"
            size="small"
            @click="clearSelected"
          >
            清空
          </el-button>
        </div>
        <div class="selected-list">
          <div
            v-for="item in selected"
            :key="item.id"
            class="selected-item"
          >
            <div class="selected-item__main">
              <span class="selected-item__ip">{{ item.name }}</span>
              <span class="selected-item__sub">{{ item.hostId }}</span>
            </div>
            <el-button
              text
              type="danger"
              size="small"
              @click="removeSelected(item.id)"
            >
              移除
            </el-button>
          </div>
          <el-empty
            v-if="!selected.length"
            description="尚未选择纳管"
            :image-size="80"
          />
        </div>
      </div>
    </div>

    <template #footer>
      <el-button @click="onClose">
        取消
      </el-button>
      <el-button
        type="primary"
        :disabled="!selected.length"
        @click="onConfirm"
      >
        确认 ({{ selected.length }})
      </el-button>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
/**
 * 纳管多选抽屉 — 定时调度 SPECIFY 模式专用 (processHealthCheck 探活用).
 * 候选集: 全量纳管分页 (按 name 关键字过滤), 与后端宽容解析语义一致.
 */
import { onMounted, reactive, ref, watch } from 'vue'
import { Search, Refresh } from '@element-plus/icons-vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { pageProcesses, type ProcessManagedVO } from '@/api/process'
import { PROCESS_BUSINESS_STATE_META } from '@/constants/enums'

interface SelectedProcess {
  id: string
  name: string
  hostId?: string
}

const props = defineProps<{
  modelValue: boolean
  selectedIds: string[]
}>()

const emit = defineEmits<{
  'update:modelValue': [v: boolean]
  'update:selectedIds': [ids: string[]]
}>()

const loading = ref(false)
const rows = ref<ProcessManagedVO[]>([])
const total = ref(0)
const page = reactive({ current: 1, size: 20 })
const filter = reactive<{ keyword: string }>({ keyword: '' })
const tableRef = ref()
const selected = ref<SelectedProcess[]>([])

async function reload() {
  loading.value = true
  try {
    const r = await pageProcesses(
      { current: page.current, size: page.size },
      { keyword: filter.keyword || undefined }
    )
    rows.value = r.records
    total.value = r.total
    syncTableSelection()
  } finally {
    loading.value = false
  }
}

function reset() {
  filter.keyword = ''
  page.current = 1
  reload()
}

function onSelectionChange(checked: ProcessManagedVO[]) {
  const currentPageIds = new Set(rows.value.map((r) => r.id as string))
  selected.value = [
    ...selected.value.filter((s) => !currentPageIds.has(s.id)),
    ...checked.map((r) => ({
      id: r.id as string,
      name: r.name as string,
      hostId: r.hostId as string
    }))
  ]
  emit('update:selectedIds', selected.value.map((s) => s.id))
}

function syncTableSelection() {
  if (!tableRef.value) return
  const selectedIds = new Set(selected.value.map((s) => s.id))
  rows.value.forEach((row) => {
    tableRef.value.toggleRowSelection(row, selectedIds.has(row.id as string))
  })
}

function removeSelected(id: string) {
  selected.value = selected.value.filter((s) => s.id !== id)
  emit('update:selectedIds', selected.value.map((s) => s.id))
  syncTableSelection()
}

function clearSelected() {
  selected.value = []
  emit('update:selectedIds', [])
  syncTableSelection()
}

function onConfirm() {
  onClose()
}

function onClose() {
  emit('update:modelValue', false)
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      selected.value = props.selectedIds.map((id) => ({ id, name: id }))
      page.current = 1
      reload()
    }
  }
)

onMounted(() => {
  // 初始不拉取, 打开时再拉 (避免无谓请求)
})
</script>

<style scoped>
.filter-bar {
  margin-bottom: 8px;
}

.drawer-body {
  display: flex;
  gap: 12px;
  height: calc(100vh - 220px);
  min-height: 320px;
}

.panel {
  border: 1px solid var(--el-border-color);
  border-radius: 6px;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.panel-left {
  flex: 1;
}

.panel-right {
  width: 240px;
}

.panel-title {
  padding: 8px 12px;
  font-weight: 600;
  font-size: 13px;
  border-bottom: 1px solid var(--el-border-color);
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.panel :deep(.el-table) {
  flex: 1;
}

.panel-pagination {
  padding: 8px 12px;
  border-top: 1px solid var(--el-border-color);
  display: flex;
  justify-content: flex-end;
}

.selected-list {
  flex: 1;
  overflow-y: auto;
  padding: 8px;
}

.selected-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 6px 8px;
  border-radius: 4px;
  font-size: 13px;
}

.selected-item:hover {
  background: var(--el-fill-color-light);
}

.selected-item__main {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.selected-item__ip {
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.selected-item__sub {
  font-size: 12px;
  color: var(--sp-text-muted);
}
</style>

<template>
  <el-drawer
    :model-value="modelValue"
    title="选择主机"
    size="760px"
    :close-on-click-modal="false"
    direction="rtl"
    @update:model-value="onClose"
  >
    <!-- 搜索 / 过滤 -->
    <el-form
      :inline="true"
      :model="filter"
      class="filter-bar"
    >
      <el-form-item label="关键字">
        <el-input
          v-model="filter.keyword"
          placeholder="IP / hostname"
          clearable
          style="width: 200px"
          @keyup.enter="reload"
        />
      </el-form-item>
      <el-form-item label="状态">
        <el-select
          v-model="filter.status"
          clearable
          placeholder="全部"
          style="width: 130px"
        >
          <el-option
            v-for="(meta, key) in HOST_STATUS_META"
            :key="key"
            :label="meta.label"
            :value="key"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="标签">
        <el-select
          v-model="filter.labelIds"
          multiple
          collapse-tags
          clearable
          placeholder="全部"
          style="width: 180px"
        >
          <el-option
            v-for="l in labelOptions"
            :key="l.id"
            :label="l.label"
            :value="l.id"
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
          @click="reset"
        >
          重置
        </el-button>
      </el-form-item>
    </el-form>

    <div class="drawer-body">
      <div class="panel panel-left">
        <div class="panel-title">
          候选主机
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
          <!-- 通道投影列: IP←label / 主机名←subLabel / 系统←attrs.osType / 状态←status -->
          <el-table-column
            label="IP"
            prop="label"
            width="130"
          />
          <el-table-column
            label="主机名"
            min-width="140"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              <span>{{ row.subLabel || '-' }}</span>
            </template>
          </el-table-column>
          <el-table-column
            label="系统"
            width="80"
          >
            <template #default="{ row }">
              <span>{{ row.attrs.osType || '-' }}</span>
            </template>
          </el-table-column>
          <el-table-column
            label="状态"
            width="100"
          >
            <template #default="{ row }">
              <StatusTag
                :value="row.status"
                :meta-map="HOST_STATUS_META"
              />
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
              <span class="selected-item__ip">{{ item.ip }}</span>
              <span class="selected-item__sub">{{ item.hostname || '—' }}</span>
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
            description="尚未选择主机"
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
 * 主机多选抽屉 — 定时调度 SPECIFY 模式专用 (collectHostInfo 用).
 *
 * <p>候选集迁移到引用数据统一通道 `GET /options/host` (SPEC_OPTION_CHANNEL §5):
 * 搜索/状态/标签过滤走 queryOptions 分页形态, 已选回填走 ids 精确命中;
 * 表格列映射 IP←label / 主机名←subLabel / 系统←attrs.osType / 状态←status;
 * scope 默认 ENABLED (UNVERIFIED+VERIFIED, 排除 DISABLED).
 */
import { reactive, ref, watch } from 'vue'
import { Search, Refresh } from '@element-plus/icons-vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { queryOptions, type HostOptionAttrs, type HostOption } from '@/api/options'
import { useHostLabelOptions } from '@/composables/useOptions'
import { HOST_STATUS_META } from '@/constants/enums'

interface SelectedHost {
  id: string
  ip: string
  hostname?: string | null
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
const rows = ref<HostOption[]>([])
const total = ref(0)
const page = reactive({ current: 1, size: 20 })
const filter = reactive<{ keyword: string; status: string; labelIds: string[] }>({
  keyword: '',
  status: '',
  labelIds: []
})
const tableRef = ref()
const selected = ref<SelectedHost[]>([])

/** 主机标签全量下拉 (标签过滤用) — 走 OPTIONS 通道 */
const { items: labelOptions } = useHostLabelOptions()

async function reload() {
  loading.value = true
  try {
    // OPTIONS 通道分页搜索/状态/标签过滤 (SPEC_OPTION_CHANNEL §5.2 — 取代 pageHosts 搜索分页模式)
    const r = await queryOptions<HostOptionAttrs>('host', {
      keyword: filter.keyword || undefined,
      status: filter.status || undefined,
      labelIds: filter.labelIds.length ? filter.labelIds : undefined,
      page: page.current,
      size: page.size
    })
    rows.value = r.records
    total.value = r.total
    syncTableSelection()
  } finally {
    loading.value = false
  }
}

function reset() {
  filter.keyword = ''
  filter.status = ''
  filter.labelIds = []
  page.current = 1
  reload()
}

function onSelectionChange(checked: HostOption[]) {
  const currentPageIds = new Set(rows.value.map((r) => r.id))
  selected.value = [
    ...selected.value.filter((s) => !currentPageIds.has(s.id)),
    // 通道投影: ip←label, hostname←subLabel
    ...checked.map((r) => ({
      id: r.id,
      ip: r.label,
      hostname: r.subLabel ?? null
    }))
  ]
  emit('update:selectedIds', selected.value.map((s) => s.id))
}

function syncTableSelection() {
  if (!tableRef.value) return
  const selectedIds = new Set(selected.value.map((s) => s.id))
  rows.value.forEach((row) => {
    tableRef.value.toggleRowSelection(row, selectedIds.has(row.id))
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

async function onOpen() {
  if (props.selectedIds.length) {
    // 已选回填: ids 精确命中 (SPEC §3.2 — 与 keyword/filters 互斥时 ids 优先), 取代拉全集再过滤
    const items = await queryOptions<HostOptionAttrs>('host', { ids: props.selectedIds })
    selected.value = items.map((h) => ({ id: h.id, ip: h.label, hostname: h.subLabel ?? null }))
  } else {
    selected.value = []
  }
  page.current = 1
  await reload()
}

watch(
  () => props.modelValue,
  (v) => {
    if (v) onOpen()
  }
)
</script>

<style scoped>
.filter-bar {
  margin-bottom: var(--sp-space-3);
}

.drawer-body {
  display: grid;
  grid-template-columns: 1fr 260px;
  gap: var(--sp-space-3);
  height: calc(100vh - 280px);
  min-height: 400px;
}

.panel {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--sp-border-color);
  border-radius: var(--sp-radius-md);
  overflow: hidden;
  background: var(--sp-bg-card);
}

.panel-title {
  display: flex;
  align-items: center;
  gap: var(--sp-space-2);
  padding: 10px 12px;
  border-bottom: 1px solid var(--sp-border-color);
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-secondary);
  background: var(--sp-bg-soft);
}

.panel-pagination {
  padding: 8px 12px;
  border-top: 1px solid var(--sp-border-color);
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
  padding: 8px 10px;
  margin-bottom: 6px;
  border: 1px solid var(--sp-border-color);
  border-radius: var(--sp-radius-sm);
  background: var(--sp-bg-soft);
  gap: 8px;
}

.selected-item__main {
  display: flex;
  flex-direction: column;
  min-width: 0;
  flex: 1;
}

.selected-item__ip {
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-primary);
}

.selected-item__sub {
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
</style>

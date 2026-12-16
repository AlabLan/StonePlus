<template>
  <el-drawer
    :model-value="modelValue"
    title="选择 SSH账号"
    size="840px"
    :close-on-click-modal="false"
    direction="rtl"
    @update:model-value="onClose"
  >
    <!-- 搜索 / 过滤 -->
    <el-form
      :inline="true"
      :model="filter"
      class="filter-bar"
      size="default"
    >
      <el-form-item label="关键字">
        <el-input
          v-model="filter.keyword"
          placeholder="IP / hostname / 用户名"
          clearable
          style="width: 220px"
          @keyup.enter="reload"
        />
      </el-form-item>
      <el-form-item label="类型">
        <el-select
          v-model="filter.accountType"
          clearable
          placeholder="全部"
          style="width: 130px"
        >
          <el-option
            v-for="(meta, key) in ACCOUNT_TYPE_META"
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
      <!-- 左:可选项表格 -->
      <div class="panel panel-left">
        <div class="panel-title">
          候选账号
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
          <!-- 通道投影列: IP←subLabel / 用户名←label / 类型←attrs.accountType / 主机名←attrs.hostId 映射 host 通道 -->
          <el-table-column
            label="IP"
            width="130"
          >
            <template #default="{ row }">
              <span>{{ row.subLabel || '-' }}</span>
            </template>
          </el-table-column>
          <el-table-column
            label="用户名"
            prop="label"
            width="120"
            show-overflow-tooltip
          />
          <el-table-column
            label="类型"
            width="90"
          >
            <template #default="{ row }">
              <StatusTag
                :value="row.attrs.accountType"
                :meta-map="ACCOUNT_TYPE_META"
              />
            </template>
          </el-table-column>
          <el-table-column
            label="主机名"
            min-width="120"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              <span>{{ hostMap.get(row.attrs.hostId ?? '')?.subLabel || '-' }}</span>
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

      <!-- 右:已选列表 -->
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
              <span class="selected-item__name">{{ item.username }} @ {{ item.ip }}</span>
              <StatusTag
                :value="item.accountType"
                :meta-map="ACCOUNT_TYPE_META"
              />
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
            description="尚未选择账号"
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
 * 账号多选抽屉 — 定时调度 SPECIFY 模式专用.
 *
 * <p>设计要点:
 * <ul>
 *   <li>候选区分页 + 关键字/类型过滤;已选区独立管理(可跨页勾选)</li>
 *   <li>props.selectedIds 入参 → 选中态回显(用于编辑已有调度)</li>
 *   <li>@update:selectedIds 出参 → 父组件 v-model:selectedIds</li>
 *   <li>el-table selection-change → 合并到 selected,避免每次翻页后选中态丢失</li>
 * </ul>
 */
import { computed, reactive, ref, watch } from 'vue'
import { Search, Refresh } from '@element-plus/icons-vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { queryOptions, type AccountOptionAttrs, type AccountOption } from '@/api/options'
import { useAccountLabelOptions, useHostOptions } from '@/composables/useOptions'
import { ACCOUNT_TYPE_META, type AccountType } from '@/constants/enums'

interface SelectedAccount {
  id: string
  username: string
  ip: string
  accountType?: AccountType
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
const rows = ref<AccountOption[]>([])
const total = ref(0)
const page = reactive({ current: 1, size: 20 })
const filter = reactive<{ keyword: string; accountType: string; labelIds: string[] }>({
  keyword: '',
  accountType: '',
  labelIds: []
})
const tableRef = ref()

/** 账号标签全量下拉 (标签过滤用) — 走 OPTIONS 通道 */
const { items: labelOptions } = useAccountLabelOptions()

/**
 * 主机 id→投影 映射 (主机名列展示用) — 账号通道投影只带 attrs.hostId 不带 hostname,
 * 用 host 通道做 id→名映射补全 (SPEC_OPTION_CHANNEL §5.2 域名分离).
 */
const { items: hostOptions } = useHostOptions()
const hostMap = computed(() => new Map(hostOptions.value.map((h) => [h.id, h])))

/** 完整已选列表 (跨页合并, 不止当前页) */
const selected = ref<SelectedAccount[]>([])

async function reload() {
  loading.value = true
  try {
    // OPTIONS 通道分页搜索/类型/标签过滤 (SPEC_OPTION_CHANNEL §5.2 — 取代 pageAccounts 搜索分页模式)
    const r = await queryOptions<AccountOptionAttrs>('account', {
      keyword: filter.keyword || undefined,
      accountType: filter.accountType || undefined,
      labelIds: filter.labelIds.length ? filter.labelIds : undefined,
      page: page.current,
      size: page.size
    })
    rows.value = r.records
    total.value = r.total
    // 翻页后恢复 el-table 选中态
    syncTableSelection()
  } finally {
    loading.value = false
  }
}

function reset() {
  filter.keyword = ''
  filter.accountType = ''
  filter.labelIds = []
  page.current = 1
  reload()
}

/** 通道投影 → 已选项 (username←label / ip←subLabel / accountType←attrs) */
function toSelected(r: AccountOption): SelectedAccount {
  return {
    id: r.id,
    username: r.label,
    ip: r.subLabel ?? '',
    accountType: (r.attrs.accountType ?? undefined) as AccountType | undefined
  }
}

function onSelectionChange(checked: AccountOption[]) {
  // 合并策略: 保留 selected 中不在当前页的项, 加上当前页新勾选的
  const currentPageIds = new Set(rows.value.map((r) => r.id))
  selected.value = [...selected.value.filter((s) => !currentPageIds.has(s.id)), ...checked.map(toSelected)]
  emit('update:selectedIds', selected.value.map((s) => s.id))
}

function syncTableSelection() {
  if (!tableRef.value) return
  const selectedIds = new Set(selected.value.map((s) => s.id))
  rows.value.forEach((row) => {
    if (selectedIds.has(row.id)) {
      tableRef.value.toggleRowSelection(row, true)
    } else {
      tableRef.value.toggleRowSelection(row, false)
    }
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

/** 抽屉打开时拉第一页 + 回显已选 */
async function onOpen() {
  // 已选回填: ids 精确命中 (SPEC §3.2), 取代老的全量翻页循环扫描
  if (props.selectedIds.length) {
    const items = await queryOptions<AccountOptionAttrs>('account', { ids: props.selectedIds })
    selected.value = items.map(toSelected)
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
  align-items: center;
  gap: 6px;
  min-width: 0;
  flex: 1;
}

.selected-item__name {
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
</style>

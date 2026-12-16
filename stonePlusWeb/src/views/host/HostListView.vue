<template>
  <PageHeader
    title="主机资产"
    subtitle="统一管理主机身份、运行状态和主机信息采集"
  >
    <template #actions>
      <el-button
        type="primary"
        :icon="Plus"
        @click="openCreate"
      >
        新建主机
      </el-button>
      <el-button
        :icon="Operation"
        @click="$router.push('/op/collect')"
      >
        批量采集
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <el-form
      :inline="true"
      :model="filter"
      class="filter-bar filter-bar--advanced"
    >
      <el-form-item label="关键字">
        <el-input
          v-model="filter.keyword"
          placeholder="IP / 主机名 / 架构 / 发行版 / 版本"
          clearable
          class="fb-keyword"
          @keyup.enter="reload"
        />
      </el-form-item>
      <el-form-item label="状态">
        <el-select
          v-model="filter.status"
          clearable
          placeholder="全部"
          class="fb-status"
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
        <div class="label-filter">
          <el-select
            v-model="filter.labelIds"
            multiple
            collapse-tags
            placeholder="全部"
            class="fb-label"
          >
            <el-option
              v-for="l in labelOptions"
              :key="l.id"
              :label="l.labelName"
              :value="l.id"
            />
          </el-select>
          <el-radio-group
            v-model="filter.labelMatch"
            size="small"
          >
            <el-radio-button value="ALL">
              全部
            </el-radio-button>
            <el-radio-button value="ANY">
              任一
            </el-radio-button>
          </el-radio-group>
        </div>
      </el-form-item>
      <div class="filter-actions">
        <el-popover
          trigger="click"
          :width="400"
          placement="bottom-end"
        >
          <template #reference>
            <el-button :icon="Filter">
              更多筛选{{ advancedCount ? ` (${advancedCount})` : '' }}
            </el-button>
          </template>
          <div class="filter-adv-panel">
            <div class="filter-adv-row">
              <span class="filter-adv-label">架构</span>
              <el-select
                v-model="filter.arch"
                clearable
                filterable
                :teleported="false"
                placeholder="全部"
                style="flex: 1"
              >
                <el-option
                  v-for="a in filterOptions.arch"
                  :key="a"
                  :label="a"
                  :value="a"
                />
              </el-select>
            </div>
            <div class="filter-adv-row">
              <span class="filter-adv-label">发行版</span>
              <el-select
                v-model="filter.osVersionKey"
                clearable
                filterable
                :teleported="false"
                placeholder="全部"
                style="flex: 1"
              >
                <el-option
                  v-for="o in filterOptions.osVersions"
                  :key="osOptionKey(o)"
                  :label="osOptionLabel(o)"
                  :value="osOptionKey(o)"
                />
              </el-select>
            </div>
            <div class="filter-adv-row">
              <span class="filter-adv-label">配置</span>
              <div class="bucket-filter">
                <el-select
                  v-model="filter.cpuBucket"
                  clearable
                  :teleported="false"
                  placeholder="CPU"
                  style="width: 96px"
                >
                  <el-option
                    v-for="b in CPU_CORE_BUCKETS"
                    :key="b.key"
                    :label="b.label"
                    :value="b.key"
                  />
                </el-select>
                <el-select
                  v-model="filter.memoryBucket"
                  clearable
                  :teleported="false"
                  placeholder="内存"
                  style="width: 104px"
                >
                  <el-option
                    v-for="b in MEMORY_BUCKETS"
                    :key="b.key"
                    :label="b.label"
                    :value="b.key"
                  />
                </el-select>
                <el-select
                  v-model="filter.diskBucket"
                  clearable
                  :teleported="false"
                  placeholder="磁盘"
                  style="width: 104px"
                >
                  <el-option
                    v-for="b in DISK_BUCKETS"
                    :key="b.key"
                    :label="b.label"
                    :value="b.key"
                  />
                </el-select>
              </div>
            </div>
            <div class="filter-adv-footer">
              <el-button
                text
                type="primary"
                :disabled="!advancedCount"
                @click="clearAdvanced"
              >
                清空高级筛选
              </el-button>
            </div>
          </div>
        </el-popover>
        <el-button
          type="primary"
          :icon="Search"
          title="查询"
          @click="reload"
        >
          <span class="fb-btn-text">查询</span>
        </el-button>
        <el-button
          :icon="Refresh"
          title="重置"
          @click="resetFilter"
        >
          <span class="fb-btn-text">重置</span>
        </el-button>
      </div>
    </el-form>

    <el-table
      v-loading="loading"
      :data="rows"
      :empty-text="emptyText"
    >
      <el-table-column
        prop="ip"
        label="IP"
        width="140"
      />
      <el-table-column
        prop="hostname"
        label="主机名"
        min-width="140"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          <span>{{ row.hostname || '-' }}</span>
        </template>
      </el-table-column>
      <el-table-column
        label="发行版·版本"
        width="130"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          {{ osVersionText(row as unknown as HostVO) }}
        </template>
      </el-table-column>
      <el-table-column
        label="架构"
        width="100"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          {{ row.arch || '-' }}
        </template>
      </el-table-column>
      <el-table-column
        label="配置"
        width="250"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          {{ formatHostSpec(row as unknown as HostVO) }}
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
      <el-table-column
        label="最近采集"
        width="170"
      >
        <template #default="{ row }">
          <span v-if="row.lastCollectedAt"><TimeDisplay :iso="row.lastCollectedAt" /></span>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="标签"
        min-width="160"
      >
        <template #default="{ row }">
          <template v-if="(row.labelIds ?? []).length">
            <el-tag
              v-for="lid in row.labelIds"
              :key="lid"
              size="small"
              :color="labelsMap[lid]?.color"
              effect="dark"
              class="label-chip"
              style="margin-right: 4px"
            >
              {{ labelsMap[lid]?.labelName ?? lid }}
            </el-tag>
          </template>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="操作"
        width="140"
        fixed="right"
      >
        <template #default="{ row }">
          <div class="row-actions">
            <el-button
              type="primary"
              link
              @click="$router.push(`/host/detail/${row.id as string}`)"
            >
              详情
            </el-button>
            <el-dropdown
              trigger="click"
              @command="(cmd) => onAction(cmd as HostAction, row as unknown as HostVO)"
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
                  <el-dropdown-item command="collect">
                    采集
                  </el-dropdown-item>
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
          </div>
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

  <HostFormDialog
    v-model="formVisible"
    :host="editingHost"
    :labels="labelOptions"
    @saved="reload"
  />
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { Plus, Search, Refresh, Operation, ArrowDown, Filter } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import HostFormDialog from '@/components/business/HostFormDialog.vue'
import { pageHosts, deleteHost, collectHostInfoSingle, getHostFilterOptions } from '@/api/host'
import { HOST_STATUS_META, CPU_CORE_BUCKETS, MEMORY_BUCKETS, DISK_BUCKETS } from '@/constants/enums'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { useHostLabelOptions } from '@/composables/useOptions'
import { isCancelError } from '@/utils/errors'
import { formatHostSpec } from '@/utils/capacity'
import type { HostVO, HostFilterOptionsVO } from '@/api'
import type { LabelMatchMode } from '@/types/api'

const { handle } = useErrorHandler()

const loading = ref(false)
const rows = ref<HostVO[]>([])
const total = ref(0)
const page = reactive({ current: 1, size: 10 })
const filter = reactive<{
  keyword: string
  labelIds: string[]
  status: string
  labelMatch: LabelMatchMode
  /** 资产档位 (与工作台看板同源的分档 key); 空串 = 不筛 */
  cpuBucket: string
  memoryBucket: string
  diskBucket: string
  /** 架构 (精确等值, 下拉); 空串 = 不筛 */
  arch: string
  /** 发行版+版本组合串 `uos|20` (下发给后端时拆成两个参数); 空串 = 不筛 */
  osVersionKey: string
}>({
  keyword: '',
  labelIds: [],
  status: '',
  labelMatch: 'ANY',
  cpuBucket: '',
  memoryBucket: '',
  diskBucket: '',
  arch: '',
  osVersionKey: ''
})

/** 发行版 / 架构候选值 —— 数据驱动 (来自 host 表 DISTINCT), 不是固定枚举数组 */
const filterOptions = ref<HostFilterOptionsVO>({ arch: [], osVersions: [] })

type OsVersionOption = HostFilterOptionsVO['osVersions'][number]

/**
 * 发行版下拉的 value: `dist|version` 组合串。
 *
 * 用 `|` 而不是空格做分隔符: os-release 的取值可能自带空格 (`20.04.6 LTS`),
 * 空格拆不准而竖线不会出现在取值里 —— 拆得开也拆得准。
 */
function osOptionKey(o: OsVersionOption): string {
  return `${o.distribution}|${o.version}`
}

/** 发行版下拉的展示文案 `uos 20` (与列表列 osVersionText 同口径) */
function osOptionLabel(o: OsVersionOption): string {
  return `${o.distribution} ${o.version}`
}

/** 组合串 → 两个精确筛选参数; 未选时两个都不下发 */
function splitOsVersionKey(): { osDistribution?: string; osVersion?: string } {
  if (!filter.osVersionKey) return {}
  const [distribution, version] = filter.osVersionKey.split('|')
  return { osDistribution: distribution || undefined, osVersion: version || undefined }
}
/**
 * 标签下拉选项 (labelName/color 展示形状) — 走 OPTIONS 通道投影 (SPEC_OPTION_CHANNEL §5.2):
 * labelName←item.label, color←item.attrs.color
 */
const { items: hostLabelItems } = useHostLabelOptions()
const labelOptions = computed(() =>
  hostLabelItems.value.map((l) => ({ id: l.id, labelName: l.label, color: l.attrs.color ?? undefined }))
)
/** id → label 映射 (标签列渲染用, 避免每行反查) */
const labelsMap = computed(() => {
  const map: Record<string, (typeof labelOptions.value)[number]> = {}
  for (const l of labelOptions.value) map[l.id] = l
  return map
})

/** 空态文案: 标签多选时点破 ALL/ANY 语义, 防止"以为没数据" */
const emptyText = computed(() => {
  if (filter.labelIds.length >= 2) {
    return filter.labelMatch === 'ALL' ? '无同时含全部所选标签的主机' : '无含任一所选标签的主机'
  }
  return '暂无数据'
})

/**
 * 已启用的高级筛选数量 (更多筛选按钮上的计数徽标)。
 * 覆盖 popover 里的 5 个字段: 架构 / 发行版 / CPU / 内存 / 磁盘。
 */
const advancedCount = computed(
  () =>
    [filter.arch, filter.osVersionKey, filter.cpuBucket, filter.memoryBucket, filter.diskBucket]
      .filter(Boolean).length
)

/** 清空高级筛选并重查 (与「重置」行为对齐: 清完立刻生效, 不让用户再点一次查询) */
function clearAdvanced() {
  filter.arch = ''
  filter.osVersionKey = ''
  filter.cpuBucket = ''
  filter.memoryBucket = ''
  filter.diskBucket = ''
  page.current = 1
  reload()
}

const formVisible = ref(false)
const editingHost = ref<HostVO | null>(null)

async function reload() {
  loading.value = true
  try {
    const r = await pageHosts(
      { current: page.current, size: page.size },
      {
        keyword: filter.keyword || undefined,
        labelIds: filter.labelIds.length ? filter.labelIds : undefined,
        status: filter.status ? (filter.status as keyof typeof HOST_STATUS_META) : undefined,
        labelMatch: filter.labelIds.length >= 2 ? filter.labelMatch : undefined,
        cpuBucket: filter.cpuBucket || undefined,
        memoryBucket: filter.memoryBucket || undefined,
        diskBucket: filter.diskBucket || undefined,
        arch: filter.arch || undefined,
        ...splitOsVersionKey()
      }
    )
    rows.value = r.records
    total.value = r.total
  } finally {
    loading.value = false
  }
}

function resetFilter() {
  filter.keyword = ''
  filter.labelIds = []
  filter.status = ''
  filter.labelMatch = 'ANY'
  filter.cpuBucket = ''
  filter.memoryBucket = ''
  filter.diskBucket = ''
  filter.arch = ''
  filter.osVersionKey = ''
  page.current = 1
  reload()
}

/**
 * 发行版 + 版本组合展示 (`uos 20` / `centos 7`)。
 *
 * 两字段同源于远端 `/etc/os-release` 解析, 正常"同时有或同时无"; 半有半无 (采集被截断等)
 * 时只显示有值的那个, 不拼出 `? 7` 这种破相组合。
 */
function osVersionText(row: HostVO): string {
  return [row.osDistribution, row.osVersion].filter(Boolean).join(' ') || '-'
}

function openCreate() {
  editingHost.value = null
  formVisible.value = true
}

function openEdit(h: HostVO) {
  editingHost.value = h
  formVisible.value = true
}

/**
 * 行操作列下拉分发. 删除走 ElMessageBox 二次确认 (与 HostDetailView 一致),
 * 不依赖 dropdown 内嵌 popconfirm 的 hack.
 */
type HostAction = 'collect' | 'edit' | 'delete'

async function onAction(action: HostAction, row: HostVO) {
  if (action === 'collect') {
    try {
      const r = await collectHostInfoSingle(row.id as string)
      ElMessage.success(`已提交采集任务: ${r.id}`)
    } catch (e) {
      handle(e)
    }
    return
  }
  if (action === 'edit') {
    openEdit(row)
    return
  }
  // delete
  try {
    await ElMessageBox.confirm(`删除主机 ${row.ip} 后无法恢复，确认继续？`, '删除主机', {
      type: 'warning',
      confirmButtonText: '确认删除',
      cancelButtonText: '取消'
    })
    await deleteHost(row.id as string)
    ElMessage.success('已删除')
    reload()
  } catch (e) {
    // 用户取消 ElMessageBox → 字符串 'cancel'; 真正的 API 错误 → handle 弹 toast
    if (!isCancelError(e)) handle(e)
  }
}

onMounted(async () => {
  // 候选值单独拉: 拿不到只是"下拉没得选", 不该拦住列表渲染, 所以静默降级
  getHostFilterOptions()
    .then((o) => {
      filterOptions.value = o
    })
    .catch(() => undefined)
  reload()
})
</script>

<style scoped>
/* 标签筛选: 多选下拉 + 全部/任一 语义开关 (布局样式已提全局 .filter-bar--advanced / .filter-adv-*) */
.label-filter {
  display: inline-flex;
  gap: 8px;
  align-items: center;
}

/* 配置筛选: CPU / 内存 / 磁盘 三个档位下拉并排 */
.bucket-filter {
  display: flex;
  flex: 1;
  gap: 8px;
  align-items: center;
}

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

<template>
  <el-drawer
    :model-value="visible"
    :title="`已选实例 (${count}${cap ? '/' + cap : ''})`"
    size="420px"
    :close-on-click-modal="false"
    @update:model-value="(v: boolean) => emit('update:visible', v)"
  >
    <div class="drawer-body">
      <!-- 筛选: 一个搜索框 (进程名/IP/账号 前端模糊) + 标签下拉 (同清单批量启停抽屉) -->
      <div class="drawer-filters">
        <el-input
          v-model="keyword"
          placeholder="搜索进程名 / IP / 账号"
          clearable
          size="small"
          :prefix-icon="Search"
        />
        <el-select
          v-model="filterLabelId"
          clearable
          placeholder="标签"
          size="small"
          class="label-select"
        >
          <el-option
            v-for="l in labels"
            :key="l.id"
            :label="l.labelName"
            :value="l.id"
          />
        </el-select>
        <el-button
          text
          type="danger"
          size="small"
          :disabled="!count"
          @click="emit('clear')"
        >
          清空
        </el-button>
      </div>

      <!-- 已选列表 (前端分页 10/页) -->
      <div
        v-if="pagedList.length"
        class="selected-list"
      >
        <div
          v-for="item in pagedList"
          :key="item.processId"
          class="selected-row"
        >
          <div class="row-main">
            <div class="row-name">
              <span
                class="row-name__text"
                :title="item.processName"
              >{{ item.processName }}</span>
              <StatusTag
                :value="item.businessState"
                :meta-map="PROCESS_BUSINESS_STATE_META"
              />
            </div>
            <div class="row-sub">
              <span>{{ item.ip || '未知主机' }}</span>
              <span
                v-if="item.username"
                class="row-sub__user"
              > · {{ item.username }}</span>
            </div>
            <!-- 归属行: 已绑实例才展示 (移出模式这是"将从哪移出"; 加入 clu 模式辅助确认现状) -->
            <div
              v-if="item.serviceName"
              class="row-owner"
            >
              {{ item.serviceName }} ·
              {{ item.clusterNames.length ? item.clusterNames.join('、') : '未指定集群' }}
            </div>
            <div
              v-if="item.labelIds.length"
              class="row-labels"
            >
              <el-tag
                v-for="lid in item.labelIds.slice(0, 3)"
                :key="lid"
                size="small"
                :color="labelMap[lid]?.color"
                effect="dark"
                class="label-chip"
              >
                {{ labelMap[lid]?.labelName ?? lid }}
              </el-tag>
              <span
                v-if="item.labelIds.length > 3"
                class="row-labels__more"
              >+{{ item.labelIds.length - 3 }}</span>
            </div>
          </div>
          <el-button
            type="danger"
            link
            :aria-label="`移除 ${item.processName}`"
            @click="emit('remove', item.processId)"
          >
            <el-icon><Close /></el-icon>
          </el-button>
        </div>
      </div>
      <EmptyState
        v-else
        :description="count ? '没有匹配筛选条件的已选实例' : '尚未勾选任何实例'"
      />

      <!-- 前端分页 -->
      <el-pagination
        v-if="filteredList.length > PAGE_SIZE"
        :current-page="page"
        :page-size="PAGE_SIZE"
        :total="filteredList.length"
        layout="total, prev, pager, next"
        small
        class="drawer-page"
        @current-change="(p: number) => (page = p)"
      />
    </div>

    <template #footer>
      <el-button
        type="primary"
        :disabled="!count"
        :loading="submitting"
        @click="emit('submit')"
      >
        确认{{ mode === 'remove' ? '移出' : '加入' }} ({{ count }})
      </el-button>
    </template>
  </el-drawer>
</template>

<script lang="ts">
/**
 * 勾选快照 (勾选时整行留影, 跨页累计后抽屉仍能完整回显):
 * processId 为主键 (加入链路提交键); instanceId 非空 = 已绑 (移出链路提交键).
 */
export interface TopoSelectionSnapshot {
  processId: string
  /** topo_instance.id; 未加入服务集的行 (加入服务集模式) 为空串 */
  instanceId: string
  processName: string
  businessState: string
  ip: string
  username: string
  labelIds: string[]
  serviceName: string
  clusterNames: string[]
}
</script>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { Search, Close } from '@element-plus/icons-vue'
import EmptyState from '@/components/common/EmptyState.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { PROCESS_BUSINESS_STATE_META } from '@/constants/enums'

/**
 * 批量加入/移出页的已选预览抽屉 (2026-11-10) — 提交前最后检查一遍.
 *
 * <p>
 * 与清单批量启停抽屉 (BatchSelectionDrawer) 同款交互: 内部搜索 (进程名+IP+账号 前端模糊)
 * + 标签筛选 (前端过滤, 快照 labelIds 已随勾选保存) + 逐行移除 + 清空 + 前端分页 10/页.
 * 差异: 行数据直接来自勾选快照 (页内已有 ip/username, 不需要 host/account 字典 props);
 * 已绑实例额外展示归属行 (服务集 · 集群), 移出模式这就是"将从哪移出什么"的前置预览.
 */
const props = defineProps<{
  visible: boolean
  /** add=加入 / remove=移出 (决定底部按钮文案) */
  mode: 'add' | 'remove'
  /** 加入模式的数量上限 (TOPO_INSTANCE_BATCH_MAX); 移出无上限传 0 */
  cap?: number
  /** 提交 loading 态 (防双击重复提交) */
  submitting?: boolean
  selections: TopoSelectionSnapshot[]
  /** 服务标签字典 (筛选下拉 + 标签名回显) — 只消费 id/labelName/color */
  labels: { id: string; labelName: string; color?: string }[]
}>()

const emit = defineEmits<{
  'update:visible': [value: boolean]
  /** 单行移除 (按 processId) */
  remove: [processId: string]
  /** 清空全部 */
  clear: []
  /** 抽屉内确认 → 父级走各自提交流程 (移出模式再弹逐实例确认框) */
  submit: []
}>()

const PAGE_SIZE = 10
const keyword = ref('')
const filterLabelId = ref('')
const page = ref(1)

const labelMap = computed(() => {
  const m: Record<string, (typeof props.labels)[number]> = {}
  for (const l of props.labels) m[l.id] = l
  return m
})

const count = computed(() => props.selections.length)

/** 前端模糊: 进程名 + IP + 账号, 叠加标签筛选 */
const filteredList = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  const labelId = filterLabelId.value
  return props.selections.filter((s) => {
    if (labelId && !s.labelIds.includes(labelId)) return false
    if (!kw) return true
    return (
      s.processName.toLowerCase().includes(kw)
      || s.ip.toLowerCase().includes(kw)
      || s.username.toLowerCase().includes(kw)
    )
  })
})

const pagedList = computed(() =>
  filteredList.value.slice((page.value - 1) * PAGE_SIZE, page.value * PAGE_SIZE)
)

/** 重开抽屉 / 筛选变化时回到第一页 */
watch([() => props.visible, keyword, filterLabelId], () => {
  page.value = 1
})
</script>

<style scoped>
.drawer-body {
  display: flex;
  flex-direction: column;
  height: 100%;
}

.drawer-filters {
  display: flex;
  gap: 8px;
  align-items: center;
  margin-bottom: 10px;
}

.label-select {
  width: 130px;
}

.selected-list {
  flex: 1;
  overflow-y: auto;
}

.selected-row {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  padding: 8px 4px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}

.row-main {
  flex: 1;
  min-width: 0;
}

.row-name {
  display: flex;
  align-items: center;
  gap: 6px;
}

.row-name__text {
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-sub {
  margin-top: 2px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.row-owner {
  margin-top: 2px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.row-labels {
  margin-top: 4px;
  display: flex;
  gap: 4px;
  align-items: center;
}

.row-labels__more {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.label-chip {
  border: 0;
  color: var(--sp-surface-raised, #fff);
}

.drawer-page {
  margin-top: 10px;
  justify-content: center;
}
</style>

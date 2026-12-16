<template>
  <el-drawer
    :model-value="visible"
    :title="`已选服务 (${count}/${PROCESS_BATCH_MAX_ITEMS})`"
    size="420px"
    :close-on-click-modal="false"
    @update:model-value="(v: boolean) => emit('update:visible', v)"
  >
    <div class="drawer-body">
      <!-- 筛选: 一个搜索框 (服务名/用户名/IP 前端模糊) + 标签下拉 -->
      <div class="drawer-filters">
        <el-input
          v-model="keyword"
          placeholder="搜索服务名 / IP / 用户名"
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
          :key="item.id"
          class="selected-row"
        >
          <div class="row-main">
            <div class="row-name">
              <span
                class="row-name__text"
                :title="item.name"
              >{{ item.name }}</span>
              <StatusTag
                :value="item.businessState"
                :meta-map="PROCESS_BUSINESS_STATE_META"
              />
            </div>
            <div class="row-sub">
              <span>{{ item.hostIp ?? '未知主机' }}</span>
              <span
                v-if="item.username"
                class="row-sub__user"
              > · {{ item.username }}</span>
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
            </div>
          </div>
          <el-button
            type="danger"
            link
            :aria-label="`移除 ${item.name}`"
            @click="emit('remove', item.id)"
          >
            <el-icon><Close /></el-icon>
          </el-button>
        </div>
      </div>
      <EmptyState
        v-else
        :description="count ? '没有匹配筛选条件的已选服务' : '尚未勾选任何服务'"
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
        :disabled="!count || !currentOp"
        :loading="submitting"
        @click="emit('submit')"
      >
        提交批量{{ currentMeta?.actionLabel ?? '操作' }} ({{ count }})
      </el-button>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { Search, Close } from '@element-plus/icons-vue'
import EmptyState from '@/components/common/EmptyState.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import type { ProcessBatchOp } from '@/api/process'
import { PROCESS_BATCH_MAX_ITEMS, PROCESS_BATCH_OP_META } from '@/constants/processBatch'
import { PROCESS_BUSINESS_STATE_META } from '@/constants/enums'
import type { ProcessBatchSnapshot } from '@/stores/processBatch'

/**
 * 批量已选抽屉 (2026-10-27) — 跨页勾选的统一查看/管理入口.
 *
 * <p>
 * 列集合固定 (冻结决策 #6): 服务名 / 用户名 / IP / 状态 / 标签 — 清单页列子集,
 * 不放特征/启动命令等详情页字段. 筛选 = 一个搜索框 (服务名+用户名+IP 前端模糊)
 * + 标签下拉 (前端过滤, 快照 labelIds 已随勾选保存). 前端分页 10/页.
 */
const props = defineProps<{
  visible: boolean
  /** 当前操作 (决定底部按钮文案) */
  currentOp: ProcessBatchOp | ''
  /** 提交 loading 态 (防双击重复提交) */
  submitting?: boolean
  selections: ProcessBatchSnapshot[]
  /** 服务标签字典 (筛选下拉 + 标签名回显) — 只消费 id/labelName/color (兼容 OPTIONS 通道投影映射) */
  labels: { id: string; labelName: string; color?: string }[]
}>()

const emit = defineEmits<{
  'update:visible': [value: boolean]
  /** 单行移除 */
  remove: [id: string]
  /** 清空全部 */
  clear: []
  /** 提交批量X (打开确认弹窗) */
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

const currentMeta = computed(() =>
  props.currentOp ? PROCESS_BATCH_OP_META[props.currentOp] : null
)

/** 前端模糊: 服务名 + IP + 用户名 (勾选快照直取), 叠加标签筛选 */
const filteredList = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  const labelId = filterLabelId.value
  return props.selections.filter((s) => {
    if (labelId && !s.labelIds.includes(labelId)) return false
    if (!kw) return true
    return (
      s.name.toLowerCase().includes(kw)
      || (s.hostIp ?? '').toLowerCase().includes(kw)
      || (s.username ?? '').toLowerCase().includes(kw)
    )
  })
})

const pagedList = computed(() =>
  filteredList.value.slice((page.value - 1) * PAGE_SIZE, page.value * PAGE_SIZE)
)

const count = computed(() => props.selections.length)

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

.row-labels {
  margin-top: 4px;
  display: flex;
  gap: 4px;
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

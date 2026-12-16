<template>
  <PageHeader
    :title="pageTitle"
    :subtitle="pageSubtitle"
  >
    <template #actions>
      <!-- 页内切换 服务集/集群 维度 (加入/移出两 op 均开放, 与移出页同款交互) -->
      <el-radio-group
        :model-value="mode"
        @update:model-value="(m) => switchMode(m as 'svc' | 'clu')"
      >
        <el-radio-button value="svc">
          {{ isRemove ? '移出服务集' : '加入服务集' }}
        </el-radio-button>
        <el-radio-button value="clu">
          {{ isRemove ? '移出集群' : '加入集群' }}
        </el-radio-button>
      </el-radio-group>
    </template>
  </PageHeader>

  <!-- 页面主体: 与其他页面同款圆角卡片容器 (.page-body), .bb 保留列内间距 -->
  <div class="page-body bb">
    <!-- 筛选栏: 归属两列按模式显隐 — 加入 svc 两列都隐 (可选行=未绑, 筛归属只会筛出置灰行),
         加入 clu 保留服务集 (服务集圈定人群是 clu 主流程), 移出两列都留; 标签筛选全模式常驻 -->
    <div class="fbar">
      <el-input
        v-model="kwInput"
        class="kw"
        clearable
        placeholder="进程名 / IP / 账号 / 部署路径"
        @change="applyKw"
        @keyup.enter="applyKw"
        @clear="applyKw"
      />
      <el-radio-group
        v-if="!isRemove"
        v-model="seg"
        size="small"
        @change="onSegChange"
      >
        <el-radio-button value="all">
          全部
        </el-radio-button>
        <el-radio-button value="unbound">
          {{ isSvc ? '仅看未加入' : '仅看未指定集群' }}
        </el-radio-button>
      </el-radio-group>
      <el-select
        v-if="showSvcFilter"
        v-model="fSvc"
        class="fselect"
        clearable
        filterable
        placeholder="所属服务集：全部"
        @change="onFilterChange"
      >
        <el-option
          v-for="s in serviceItems"
          :key="s.id"
          :label="s.label"
          :value="s.id"
        />
      </el-select>
      <el-select
        v-if="showCluFilter"
        v-model="fClu"
        class="fselect"
        clearable
        filterable
        placeholder="所属集群：全部"
        @change="onFilterChange"
      >
        <el-option
          v-for="c in clusterItems"
          :key="c.id"
          :label="c.label"
          :value="c.id"
        />
      </el-select>
      <el-select
        v-model="fLabels"
        class="fselect fselect-label"
        clearable
        collapse-tags
        filterable
        multiple
        placeholder="标签：全部"
        @change="onFilterChange"
      >
        <el-option
          v-for="l in labels"
          :key="l.id"
          :label="l.labelName"
          :value="l.id"
        />
      </el-select>
      <el-radio-group
        v-if="fLabels.length >= 2"
        v-model="fLabelMatch"
        size="small"
        @change="onFilterChange"
      >
        <el-radio-button value="ALL">
          全部满足
        </el-radio-button>
        <el-radio-button value="ANY">
          任一满足
        </el-radio-button>
      </el-radio-group>
      <el-button @click="resetFilters">
        重置
      </el-button>
      <span
        v-if="!isRemove"
        class="fbar-hint"
      >
        {{ fbarHintText }}
      </span>
    </div>

    <!-- 预选提示 (从缺口格 / 抽屉 / 接力进入时) -->
    <el-alert
      v-if="intro"
      type="info"
      :closable="false"
      class="intro"
      show-icon
    >
      <template #title>
        <span>{{ introText }}</span>
        <el-button
          link
          type="primary"
          @click="introVisible = false"
        >
          知道了
        </el-button>
      </template>
    </el-alert>

    <el-table
      v-loading="loading"
      :data="rows"
      :row-class-name="rowClass"
      empty-text="没有匹配的实例"
    >
      <el-table-column
        width="44"
        align="center"
      >
        <template #header>
          <el-checkbox
            :model-value="allChecked"
            :disabled="!hasEligible"
            aria-label="全选本页可加入的实例"
            @change="toggleAll"
          />
        </template>
        <template #default="{ row }">
          <el-checkbox
            v-if="eligible(row as TopoInstanceVO)"
            :model-value="selectedIds.has(row.processId)"
            :aria-label="`选择 ${row.processName}`"
            @change="toggleRow(row as TopoInstanceVO)"
          />
          <el-tooltip
            v-else
            :content="ineligibleTip(row as TopoInstanceVO)"
            placement="top"
          >
            <span><el-checkbox
              disabled
              aria-label="不可加入"
            /></span>
          </el-tooltip>
        </template>
      </el-table-column>
      <el-table-column
        label="业务态"
        width="94"
      >
        <template #default="{ row }">
          <StatusTag
            :value="row.businessState"
            :meta-map="PROCESS_BUSINESS_STATE_META"
          />
        </template>
      </el-table-column>
      <el-table-column
        prop="processName"
        label="进程名"
        min-width="130"
        show-overflow-tooltip
      />
      <!-- 归属两列 (加入/移出的判断目标, 紧跟进程名): 移出模式按 instance 提交, 这两列就是"将从哪移出" -->
      <el-table-column
        label="所属服务集"
        min-width="140"
      >
        <template #default="{ row }">
          <span v-if="row.serviceId">{{ serviceName(row.serviceId) }}</span>
          <span
            v-else
            class="muted"
          >未加入任何服务集</span>
        </template>
      </el-table-column>
      <el-table-column
        label="所在集群"
        min-width="130"
      >
        <template #default="{ row }">
          <template v-if="row.serviceId && row.clusterNames.length">
            <el-tag
              v-for="cn in row.clusterNames.slice(0, 2)"
              :key="cn"
              size="small"
              type="info"
              effect="plain"
            >
              {{ cn }}
            </el-tag>
            <span
              v-if="row.clusterNames.length > 2"
              class="muted"
            >+{{ row.clusterNames.length - 2 }}</span>
          </template>
          <el-tag
            v-else-if="row.serviceId"
            size="small"
            type="warning"
            effect="plain"
          >
            未指定集群
          </el-tag>
          <span
            v-else
            class="muted"
          >—</span>
        </template>
      </el-table-column>
      <el-table-column
        prop="ip"
        label="主机 IP"
        width="128"
      />
      <el-table-column
        prop="username"
        label="账号"
        width="96"
      />
      <el-table-column
        label="已运行"
        width="110"
      >
        <template #default="{ row }">
          <el-tooltip
            v-if="row.processStartTime"
            :content="`启动于 ${formatUtc(row.processStartTime, settings.timezone)}`"
            placement="top"
          >
            <span>{{ formatDuration(row.processStartTime) }}</span>
          </el-tooltip>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="监听端口"
        width="150"
      >
        <template #header>
          <el-tooltip
            content="服务最近一次探活时采集到的 TCP 监听端口快照（仅运行中的服务显示；未探活、采集失败或当前未监听显示“未知”）。点击端口可查看全部"
            placement="top"
          >
            <span class="th-hint">
              监听端口<el-icon class="th-hint__icon">
                <QuestionFilled />
              </el-icon>
            </span>
          </el-tooltip>
        </template>
        <template #default="{ row }">
          <ListeningPortChips
            :state="row.businessState"
            :ports="row.listeningPorts"
          />
        </template>
      </el-table-column>
      <el-table-column
        label="标签"
        min-width="140"
      >
        <template #default="{ row }">
          <!-- 标签辅助判断归属 (加进哪个服务集/哪个集群); 字典走 options 通道 process-label, 口径同通用服务清单 -->
          <el-tag
            v-for="lid in row.labelIds ?? []"
            :key="lid"
            size="small"
            :color="labelMap[lid]?.color"
            effect="dark"
            class="label-chip"
          >
            {{ labelName(lid) }}
          </el-tag>
          <span
            v-if="!(row.labelIds ?? []).length"
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        prop="deployPath"
        label="部署路径"
        min-width="150"
        show-overflow-tooltip
      />
    </el-table>

    <div class="pagination">
      <el-pagination
        v-model:current-page="page.current"
        v-model:page-size="page.size"
        :total="total"
        :page-sizes="[10, 20, 50, 100]"
        layout="total, sizes, prev, pager, next"
        @size-change="onSizeChange"
        @current-change="reload"
      />
    </div>

    <!-- 批处理条: 目标表单常驻, 勾选跨页累计; 确认 = 先开预览抽屉最后检查, 真正提交在抽屉 footer -->
    <div class="batchbar">
      <span class="cnt">
        已选
        <el-link
          type="primary"
          :underline="false"
          class="cnt-link"
          title="点击预览已选实例"
          @click="drawerVisible = true"
        >
          <b>{{ selectedIds.size }}</b> 个实例
        </el-link>
        （可跨页累计）
      </span>
      <!-- 加入模式: 目标表单 -->
      <template v-if="!isRemove && isSvc">
        <span class="lab">目标服务集</span>
        <el-select
          v-model="targetSvc"
          class="svc-select"
          filterable
          placeholder="选择服务集"
        >
          <el-option
            v-for="s in serviceItems"
            :key="s.id"
            :label="s.label"
            :value="s.id"
          >
            <span>{{ s.label }}</span>
            <span class="opt-sub">{{ serviceCategoryLabel(s) }}</span>
          </el-option>
        </el-select>
      </template>
      <template v-else-if="!isRemove">
        <span class="lab">要加入的集群（可多选）</span>
        <el-select
          v-model="targetClus"
          class="clu-select"
          multiple
          collapse-tags
          filterable
          placeholder="选择集群"
        >
          <el-option
            v-for="c in clusterItems"
            :key="c.id"
            :label="c.label"
            :value="c.id"
          />
        </el-select>
      </template>
      <!-- 移出集群: 目标集群单选 -->
      <template v-else-if="!isSvc">
        <span class="lab">要移出的集群</span>
        <el-select
          v-model="removeClu"
          class="svc-select"
          filterable
          placeholder="选择集群"
        >
          <el-option
            v-for="c in clusterItems"
            :key="c.id"
            :label="c.label"
            :value="c.id"
          />
        </el-select>
      </template>
      <el-button
        type="primary"
        :disabled="!canSubmit"
        @click="submit"
      >
        {{ isRemove ? '确认移出' : '确认加入' }}
      </el-button>
      <el-button
        v-if="selectedIds.size"
        @click="clearSelection"
      >
        清空选择
      </el-button>
      <span class="bar-hint">{{ barHint }}</span>
    </div>

    <!-- 已选预览抽屉: 确认按钮/已选计数打开, footer 确认才真正提交 (移出模式再弹逐实例确认框) -->
    <TopoBatchSelectionDrawer
      v-model:visible="drawerVisible"
      :mode="isRemove ? 'remove' : 'add'"
      :cap="isRemove ? 0 : TOPO_INSTANCE_BATCH_MAX"
      :submitting="submitting"
      :submit-disabled="!canSubmit"
      :selections="[...selectedMap.values()]"
      :labels="labels"
      @remove="removeSelected"
      @clear="clearSelection"
      @submit="submitFromDrawer"
    />

    <!-- 结果弹窗 -->
    <el-dialog
      v-model="resultVisible"
      :title="resultDialogTitle"
      width="560px"
      :close-on-click-modal="false"
    >
      <el-alert
        v-if="result?.accepted.length"
        type="success"
        :closable="false"
        show-icon
      >
        <template #title>
          <template v-if="result.kind === 'remove-svc'">
            已把 {{ result.accepted.length }} 个实例移出服务集（同时清空其所在集群记录）；通用服务本身不受影响
          </template>
          <template v-else-if="result.kind === 'remove-clu'">
            已把 {{ result.accepted.length }} 个实例移出集群{{ result.clusters.length ? '「' + clusterNamesOf(result.clusters) + '」' : '' }}；实例仍属于其服务集，进程不会停止
          </template>
          <template v-else-if="result.kind === 'clu'">
            已更新 {{ result.accepted.length }} 个实例的所在集群{{ result.clusters.length ? '：' + clusterNamesOf(result.clusters) : '' }}
          </template>
          <template v-else>
            已加入服务集 {{ result.accepted.length }} 个实例{{ result.nextClusterId ? '；它们还没有所在集群，下一步加入集群「' + clusterNamesOf([result.nextClusterId]) + '」即可补齐分布' : '（未指定集群，可稍后单独加入集群）' }}
          </template>
        </template>
      </el-alert>
      <el-alert
        v-else
        type="warning"
        :closable="false"
        show-icon
        :title="isRemoveResult ? '全部移出失败，没有实例发生变化' : '全部被跳过，没有实例发生变化'"
      />
      <div
        v-if="result?.skipped.length"
        class="skip-block"
      >
        <div class="skip-title">
          {{ isRemoveResult ? '移出失败' : '跳过' }} {{ result.skipped.length }} 个：
        </div>
        <el-table
          :data="result.skipped"
          size="small"
          max-height="240"
        >
          <el-table-column label="实例">
            <template #default="{ row }">
              {{ row.processName || row.instanceId }}
            </template>
          </el-table-column>
          <el-table-column
            prop="reason"
            label="原因"
            show-overflow-tooltip
          />
        </el-table>
      </div>
      <template #footer>
        <el-button @click="closeResult">
          {{ isRemoveResult ? '继续移出' : result?.kind === 'clu' ? '继续处理' : '继续加入' }}
        </el-button>
        <el-button
          v-if="result?.kind === 'svc' && result.nextClusterId && result.accepted.length"
          type="primary"
          @click="gotoNextClu"
        >
          下一步：加入集群 {{ clusterNamesOf([result.nextClusterId]) }}
        </el-button>
        <el-button
          v-else
          type="primary"
          @click="goOverview"
        >
          完成并返回总览
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { LocationQueryRaw } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import { QuestionFilled } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import ListeningPortChips from '@/components/business/ListeningPortChips.vue'
import {
  batchAddTopoClusters,
  bindTopoInstances,
  pageTopoInstances,
  unbindTopoInstances,
  removeTopoMembership,
  TOPO_INSTANCE_BATCH_MAX,
  type TopoInstanceVO
} from '@/api/topo'
import TopoBatchSelectionDrawer, { type TopoSelectionSnapshot } from './TopoBatchSelectionDrawer.vue'
import { queryOptions, type OptionItem } from '@/api/options'
import { useProcessLabelOptions } from '@/composables/useOptions'
import {
  PROCESS_BUSINESS_STATE_META,
  TOPO_SERVICE_CATEGORY_META,
  type TopoServiceCategory
} from '@/constants/enums'
import { formatDuration, formatUtc } from '@/utils/datetime'
import { removeConfirmMessage } from '@/utils/topoRemoveTable'
import { useSettingsStore } from '@/stores/settings'
import { useErrorHandler } from '@/composables/useErrorHandler'

/**
 * 批量加入大页面 (SPEC_SERVICE_TOPOLOGY, 两动作拆分):
 * - svc 模式「批量加入服务集」= 归属登记 (恰一个服务集, 未绑行可选 / 已绑行置灰锁定)
 * - clu 模式「批量加入集群」= 位置登记 (多集群增量加入, 已绑行可选 / 未绑行置灰锁定)
 * 筛选 (2026-11-10): 归属两列按模式显隐 (加入 svc 全隐 / 加入 clu 留服务集 / 移出全留);
 * 标签筛选全模式常驻 (labelIds 挂 processId, 未绑行照常参与 — 加入页圈定人群的主筛选);
 * keyword 覆盖 进程名/IP/账号/部署路径 (口径同清单).
 * 提交流程: 确认按钮/已选计数 → TopoBatchSelectionDrawer 预览 (勾选时整行快照, 跨页可回显)
 * → 抽屉 footer 确认 (加入直提 / 移出再弹逐实例确认框).
 * 入口: 总览缺口格 (svc 预选 + 接力 nextClusterId) / 目录抽屉 / 通用服务清单批量栏
 * (跨页携带的勾选走 sessionStorage `topo-bind-batch-ids`, 均为纳管 id).
 */
const CARRIED_KEY = 'topo-bind-batch-ids'

const route = useRoute()
const router = useRouter()
const { handle } = useErrorHandler()
const settings = useSettingsStore()

const isSvc = computed(() => mode.value === 'svc')
const mode = ref<'svc' | 'clu'>('svc')
/** op=remove 时本页变成批量移出 (加入的逆向, 2026-11-09): svc=移出服务集 / clu=移出集群 */
const op = ref<'add' | 'remove'>('add')
const isRemove = computed(() => op.value === 'remove')
const fromScreen = ref<'overview' | 'config' | 'process'>('overview')
const nextClusterId = ref('')

const kwInput = ref('')
const kw = ref('')
const seg = ref<'all' | 'unbound'>('all')
const fSvc = ref('')
const fClu = ref('')
/** 标签筛选 (口径同通用服务清单): ≥2 个时才传 labelMatch */
const fLabels = ref<string[]>([])
const fLabelMatch = ref<'ALL' | 'ANY'>('ALL')
const introVisible = ref(true)
const page = ref({ current: 1, size: 20 })
const total = ref(0)
const rows = ref<TopoInstanceVO[]>([])
const loading = ref(false)

/** 归属筛选显隐 (2026-11-10): 加入 svc 的可选行=未绑行, 筛归属只会筛出置灰行 → 两列全隐;
 *  加入 clu 保留服务集 (服务集圈定人群是 clu 主流程); 移出两列都留 (定位移出对象) */
const showSvcFilter = computed(() => isRemove.value || !isSvc.value)
const showCluFilter = computed(() => isRemove.value)

const targetSvc = ref('')
const targetClus = ref<string[]>([])
/** 移出集群的目标 (单选) */
const removeClu = ref('')
/** 勾选快照: processId 主键, 勾选时整行留影 — 预览抽屉跨页回显 + 移出确认框逐实例归属 */
const selectedMap = ref(new Map<string, TopoSelectionSnapshot>())
const selectedIds = computed(() => new Set(selectedMap.value.keys()))
/** 移出模式按 topo_instance.id 提交 (unbind / membership 接口): 快照里已绑行的 instanceId 集 */
const selectedInstanceIds = computed(() =>
  new Set([...selectedMap.value.values()].filter((s) => s.instanceId).map((s) => s.instanceId))
)
const drawerVisible = ref(false)
const submitting = ref(false)

const serviceItems = ref<OptionItem<{ category?: string | null }>[]>([])
const clusterItems = ref<OptionItem<{ env?: string | null }>[]>([])

/** 服务标签字典 (id → 名称/颜色) — OPTIONS 通道投影, 口径同通用服务清单标签列 */
const { items: processLabelItems } = useProcessLabelOptions()
const labels = computed(() =>
  processLabelItems.value.map((l) => ({ id: l.id, labelName: l.label, color: l.attrs.color ?? undefined }))
)
const labelMap = computed(() => {
  const m: Record<string, (typeof labels.value)[number]> = {}
  for (const l of labels.value) m[l.id] = l
  return m
})
function labelName(id: string): string {
  return labelMap.value[id]?.labelName ?? id
}

const resultVisible = ref(false)
/** 结果弹窗的行级跳过明细 (加入的两种 VO / 移出的本地失败行, 统一成 UI 行) */
interface SkipRow { instanceId: string; processName: string; reason: string }
const result = ref<{ kind: 'svc' | 'clu' | 'remove-svc' | 'remove-clu'; accepted: string[]; skipped: SkipRow[]; clusters: string[]; nextClusterId: string } | null>(null)
const isRemoveResult = computed(() => result.value?.kind === 'remove-svc' || result.value?.kind === 'remove-clu')
const resultDialogTitle = computed(() => {
  if (result.value?.kind === 'remove-svc') return '移出服务集结果'
  if (result.value?.kind === 'remove-clu') return '移出集群结果'
  return result.value?.kind === 'clu' ? '加入集群结果' : '加入结果'
})

const serviceById = computed(() => new Map(serviceItems.value.map((s) => [s.id, s])))
const clusterById = computed(() => new Map(clusterItems.value.map((c) => [c.id, c])))
const serviceName = (id: string) => serviceById.value.get(id)?.label ?? id
const serviceCategoryLabel = (s: OptionItem<{ category?: string | null }>) => {
  const cat = s.attrs?.category as TopoServiceCategory | undefined
  return cat ? TOPO_SERVICE_CATEGORY_META[cat]?.label ?? cat : ''
}
const clusterNamesOf = (ids: string[]) => ids.map((id) => clusterById.value.get(id)?.label ?? id).join('、')

const pageTitle = computed(() => {
  if (isRemove.value) return isSvc.value ? '批量移出服务集' : '批量移出集群'
  return isSvc.value ? '批量加入服务集' : '批量加入集群'
})
// 副标题一句话说清动作边界; 详细后果说明在确认弹窗里, 不在页头堆字
const pageSubtitle = computed(() => {
  if (isRemove.value) {
    return isSvc.value
      ? '勾选实例批量移出；只动登记不动进程'
      : '勾选实例批量移出所在集群；实例仍属于其服务集'
  }
  return isSvc.value
    ? '登记归属：这个部署路径跑的是哪个服务集'
    : '登记位置：给已加入服务集的实例指定所在集群'
})

const introText = computed(() => {
  if (isSvc.value) {
    if (!targetSvc.value) return ''
    const base = `已带入目标：服务集 ${serviceName(targetSvc.value)}`
    const chain = nextClusterId.value ? `；加入后会引导你把这批实例加入集群 ${clusterNamesOf([nextClusterId.value])}` : ''
    return `${base}${chain} —— 勾选后底部确认即可`
  }
  if (!targetClus.value.length) return ''
  return `已带入目标：加入集群 ${clusterNamesOf(targetClus.value)} —— 勾选后底部确认即可`
})
const intro = computed(() => introVisible.value && !!introText.value)

/** 筛选行提示仅加入模式需要 (解释置灰行); 移出模式无置灰行, 不放提示 */
const fbarHintText = computed(() =>
  isSvc.value
    ? '置灰行已加入服务集，不会被重复加入'
    : '置灰行未加入服务集，先加入服务集才能指定集群'
)
const barHint = computed(() => {
  if (isRemove.value) {
    return isSvc.value
      ? '移出会同时清空所在集群记录；进程不会停止'
      : '只解除与集群的关联，不影响服务集归属'
  }
  return isSvc.value
    ? '加入只登记归属；所在集群稍后单独指定'
    : '增量加入；一个实例可同时属于多个集群'
})

/** 可参与本批的行: 加入 svc=未绑 / 加入 clu 与移出=已绑 (移出按 topo_instance.id 提交) */
const eligible = (row: TopoInstanceVO) => (isRemove.value || !isSvc.value ? !!row.id : !row.id)
const ineligibleTip = (row: TopoInstanceVO) =>
  isSvc.value
    ? `已加入服务集「${row.serviceName ?? ''}」，不参与本批`
    : '该实例尚未加入服务集，先加入服务集才能指定集群'
const rowClass = ({ row }: { row: TopoInstanceVO }) => (eligible(row) ? '' : 'dim-row')
const hasEligible = computed(() => rows.value.some(eligible))
const allChecked = computed(() =>
  hasEligible.value && rows.value.every((r) => !eligible(r) || selectedIds.value.has(r.processId))
)
const canSubmit = computed(() => {
  if (!selectedIds.value.size) return false
  if (isRemove.value) return isSvc.value ? true : !!removeClu.value
  return isSvc.value ? !!targetSvc.value : targetClus.value.length > 0
})

const toggleRow = (row: TopoInstanceVO) => {
  toggleSelection(row, !selectedIds.value.has(row.processId))
}
const toggleAll = () => {
  const target = !allChecked.value
  rows.value.forEach((r) => {
    if (eligible(r)) toggleSelection(r, target)
  })
}
/** 勾选即整行留影 (快照): 加入链路提交 processId 键, 移出链路提交快照里的 instanceId */
const snapshotOf = (row: TopoInstanceVO): TopoSelectionSnapshot => ({
  processId: row.processId,
  instanceId: row.id ?? '',
  processName: row.processName,
  businessState: row.businessState,
  ip: row.ip,
  username: row.username,
  labelIds: row.labelIds ?? [],
  serviceName: row.serviceName ?? '',
  clusterNames: row.clusterNames ?? []
})
const toggleSelection = (row: TopoInstanceVO, on: boolean) => {
  if (on) {
    selectedMap.value.set(row.processId, snapshotOf(row))
  } else {
    selectedMap.value.delete(row.processId)
  }
}
/** 抽屉单行移除 (按 processId) */
const removeSelected = (processId: string) => {
  selectedMap.value.delete(processId)
}
const clearSelection = () => {
  selectedMap.value.clear()
}

const applyKw = () => {
  kw.value = kwInput.value.trim()
  page.value.current = 1
  void reload()
}
const onSegChange = () => {
  page.value.current = 1
  void reload()
}
const onFilterChange = () => {
  page.value.current = 1
  void reload()
}
const onSizeChange = () => {
  page.value.current = 1
  void reload()
}
const resetFilters = () => {
  kwInput.value = ''
  kw.value = ''
  seg.value = 'all'
  fSvc.value = ''
  fClu.value = ''
  fLabels.value = []
  fLabelMatch.value = 'ALL'
  page.value.current = 1
  void reload()
}

const reload = async () => {
  loading.value = true
  try {
    // bound 三态: 移出模式恒为已绑; 加入 svc 全部=不传(混合视图) / 仅看未加入=false; 加入 clu 全部=不传 / 未指定集群=true+unclustered
    const bound = isRemove.value ? true : seg.value === 'all' ? undefined : isSvc.value ? false : true
    const unclustered = !isRemove.value && !isSvc.value && seg.value === 'unbound' ? true : undefined
    const p = await pageTopoInstances(
      { current: page.value.current, size: page.value.size },
      {
        keyword: kw.value || undefined,
        serviceId: fSvc.value || undefined,
        clusterId: fClu.value || undefined,
        bound,
        unclustered,
        labelIds: fLabels.value.length ? fLabels.value : undefined,
        labelMatch: fLabels.value.length >= 2 ? fLabelMatch.value : undefined
      }
    )
    rows.value = p.records ?? []
    total.value = p.total ?? 0
    // 携带勾选回填: 清单批量栏/接力带入只有 processId (快照缺详情), 当前页出现时整行补影
    for (const row of rows.value) {
      const snap = selectedMap.value.get(row.processId)
      if (snap && !snap.businessState) selectedMap.value.set(row.processId, snapshotOf(row))
    }
  } catch (e) {
    handle(e)
  } finally {
    loading.value = false
  }
}

const loadOptions = async () => {
  try {
    const [svc, clu] = await Promise.all([
      queryOptions<{ category?: string | null }>('topo-service'),
      queryOptions<{ env?: string | null }>('topo-cluster')
    ])
    serviceItems.value = svc
    clusterItems.value = clu
  } catch (e) {
    handle(e)
  }
}

/** 确认按钮 = 打开已选预览抽屉 (2026-11-10, 提交前最后检查); 真正提交在抽屉 footer */
const submit = () => {
  if (!canSubmit.value) return
  drawerVisible.value = true
}

/** 抽屉 footer 确认: 加入直提; 移出先弹逐实例归属确认框 (共享构建器) 再执行 */
const submitFromDrawer = async () => {
  if (!canSubmit.value) return
  drawerVisible.value = false
  if (isRemove.value) {
    await submitRemove()
    return
  }
  await submitAdd()
}

const submitAdd = async () => {
  submitting.value = true
  try {
    if (isSvc.value) {
      const r = await bindTopoInstances({
        processIds: [...selectedMap.value.keys()],
        serviceId: targetSvc.value,
        clusterIds: []
      })
      result.value = {
        kind: 'svc',
        accepted: r.accepted ?? [],
        skipped: (r.skipped ?? []).map((s) => ({
          instanceId: s.processId ?? '',
          processName: s.name ?? '',
          reason: s.reason ?? ''
        })),
        clusters: [],
        nextClusterId: nextClusterId.value
      }
    } else {
      const r = await batchAddTopoClusters({
        processIds: [...selectedMap.value.keys()],
        clusterIds: targetClus.value
      })
      result.value = {
        kind: 'clu',
        accepted: r.accepted ?? [],
        skipped: (r.skipped ?? []).map((s) => ({
          instanceId: s.instanceId ?? '',
          processName: s.processName ?? '',
          reason: s.reason ?? ''
        })),
        clusters: [...targetClus.value],
        nextClusterId: ''
      }
    }
    clearSelection()
    resultVisible.value = true
    void reload()
  } catch (e) {
    handle(e)
  } finally {
    submitting.value = false
  }
}

const closeResult = () => {
  resultVisible.value = false
}

/** 移出模式提交 (svc=unbind 批量接口 / clu=逐对移出集群成员), 确认弹窗逐实例列归属 (共享构建器) */
const submitRemove = async () => {
  const ids = [...selectedInstanceIds.value]
  if (!ids.length) return
  const isSvcRemove = isSvc.value
  const cluName = clusterById.value.get(removeClu.value)?.label ?? removeClu.value
  // instanceId → 快照 反查 (勾选快照按 processId 键存储)
  const byInstance = new Map(
    [...selectedMap.value.values()].filter((s) => s.instanceId).map((s) => [s.instanceId, s])
  )
  const metas = ids.map((id) => {
    const m = byInstance.get(id)
    return { processName: m?.processName ?? id, serviceName: m?.serviceName ?? '', clusterNames: m?.clusterNames ?? [] }
  })
  try {
    await ElMessageBox.confirm(
      removeConfirmMessage(metas, { mode: isSvcRemove ? 'svc' : 'clu', clusterName: cluName }),
      isSvcRemove ? '批量移出服务集' : `批量移出集群「${cluName}」`,
      { confirmButtonText: `确认移出 ${ids.length} 个`, cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  submitting.value = true
  try {
    if (isSvcRemove) {
      await unbindTopoInstances({ instanceIds: ids })
      result.value = {
        kind: 'remove-svc',
        accepted: ids,
        skipped: [],
        clusters: [],
        nextClusterId: ''
      }
    } else {
      const results = await Promise.allSettled(ids.map((id) => removeTopoMembership(id, removeClu.value)))
      const failed = results
        .map((r, i) => ({ r, name: byInstance.get(ids[i])?.processName ?? ids[i] }))
        .filter((x) => x.r.status === 'rejected')
      result.value = {
        kind: 'remove-clu',
        accepted: ids.filter((_, i) => results[i].status === 'fulfilled'),
        skipped: failed.map((f) => ({ instanceId: '', processName: f.name, reason: '移出失败，请稍后重试' })),
        clusters: [removeClu.value],
        nextClusterId: ''
      }
    }
    clearSelection()
    resultVisible.value = true
    void reload()
  } catch (e) {
    handle(e)
  } finally {
    submitting.value = false
  }
}

/** 页内切换 服务集/集群 维度 (保持当前 op 路径, route watcher 会重新 initState;
 *  维度专属预填随切换剥离: svc 侧 serviceId/nextClusterId/seg, clu 侧 clusterIds;
 *  勾选由 initState 清空——两维度可选项不相交, 旧勾选在新维度下必然不合法) */
const switchMode = (m: 'svc' | 'clu') => {
  const query: LocationQueryRaw = { ...route.query, mode: m }
  if (m === 'clu') {
    delete query.serviceId
    delete query.nextClusterId
  } else {
    delete query.clusterIds
  }
  delete query.seg
  void router.replace({ path: route.path, query })
}
const goOverview = () => {
  resultVisible.value = false
  void router.push(fromScreen.value === 'config' ? '/topo/config' : '/topo')
}
const gotoNextClu = () => {
  const accepted = result.value?.accepted ?? []
  resultVisible.value = false
  sessionStorage.setItem(CARRIED_KEY, JSON.stringify(accepted))
  void router.replace({
    path: '/topo/bind-batch',
    query: { mode: 'clu', clusterIds: nextClusterId.value, from: fromScreen.value }
  })
}

/** 从路由 + sessionStorage 初始化 (进入 / 接力 replace / 移出模式切换 都会走到这里) */
const initState = () => {
  mode.value = route.query.mode === 'clu' ? 'clu' : 'svc'
  // 加入/移出由路径区分 (/topo/bind-batch vs /topo/unbind-batch) — 面包屑与标题各自正确
  op.value = route.path === '/topo/unbind-batch' ? 'remove' : 'add'
  fromScreen.value =
    route.query.from === 'config' || route.query.from === 'process'
      ? (route.query.from as 'config' | 'process')
      : 'overview'
  targetSvc.value = (route.query.serviceId as string) ?? ''
  targetClus.value = route.query.clusterIds
    ? String(route.query.clusterIds).split(',').filter(Boolean)
    : []
  nextClusterId.value = (route.query.nextClusterId as string) ?? ''
  kwInput.value = ''
  kw.value = ''
  // 深链预置分段 (svc 模式): 总览「未加入服务集」卡 → seg=unbound
  seg.value = route.query.seg === 'unbound' && mode.value === 'svc' ? 'unbound' : 'all'
  fSvc.value = ''
  fClu.value = ''
  fLabels.value = []
  fLabelMatch.value = 'ALL'
  removeClu.value = ''
  introVisible.value = true
  page.value = { current: 1, size: 20 }
  selectedMap.value = new Map<string, TopoSelectionSnapshot>()
  const carried = sessionStorage.getItem(CARRIED_KEY)
  if (carried) {
    sessionStorage.removeItem(CARRIED_KEY)
    try {
      const ids = JSON.parse(carried) as string[]
      // 携带只有 processId (清单批量栏/接力), 快照先占位 (进程名回退 id) — 当前页出现时 reload 回填
      if (Array.isArray(ids)) {
        for (const id of ids) {
          if (typeof id === 'string' && id) {
            selectedMap.value.set(id, {
              processId: id, instanceId: '', processName: id, businessState: '',
              ip: '', username: '', labelIds: [], serviceName: '', clusterNames: []
            })
          }
        }
      }
    } catch {
      /* 损坏的携带数据按空处理 */
    }
  }
  resultVisible.value = false
  result.value = null
  void loadOptions()
  void reload()
}

watch(
  () => route.fullPath,
  () => {
    // 双路由同组件: 加入(bind-batch) / 移出(unbind-batch) 任一路径下的 query 变化都要重初始化
    if (route.path === '/topo/bind-batch' || route.path === '/topo/unbind-batch') initState()
  }
)
initState()
</script>

<style scoped>
.bb {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.fbar {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
  align-items: center;
}
.kw {
  width: 200px;
}
.fselect {
  width: 170px;
}
.fselect-label {
  width: 150px;
}
/* 已选计数 = 预览抽屉入口 (点击查看/管理已选) */
.cnt-link {
  font-size: inherit;
  vertical-align: baseline;
}
.cnt-link b {
  color: var(--el-color-primary);
}
/* 操作提示: 独立信息条, 推到行尾与控件区分离 (窄屏自动折行到下一行) */
.fbar-hint {
  margin-left: auto;
  align-self: center;
  max-width: 560px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--el-text-color-secondary);
  background: var(--el-fill-color-light);
  border-radius: 6px;
  padding: 6px 12px;
}
.intro :deep(.el-alert__title) {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
:deep(.dim-row) {
  opacity: 0.55;
}
.muted {
  color: var(--el-text-color-secondary);
}
/* 表头问号提示 (口径同清单/台账实例表) */
.th-hint {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  cursor: help;
}
.th-hint__icon {
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}
.label-chip {
  margin-right: 4px;
  margin-bottom: 2px;
  color: var(--sp-surface-raised);
  border: 0;
}
.pagination {
  display: flex;
  justify-content: flex-end;
}
.batchbar {
  position: sticky;
  bottom: 0;
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  background: var(--el-bg-color);
  border: 1px solid var(--el-color-primary-light-5);
  border-radius: 8px;
  padding: 10px 14px;
  box-shadow: 0 -6px 18px rgba(0, 0, 0, 0.07);
  z-index: 5;
}
.batchbar .cnt {
  font-size: 13px;
  color: var(--el-text-color-regular);
}
.batchbar .cnt b {
  color: var(--el-color-primary);
}
.batchbar .lab {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.svc-select {
  width: 220px;
}
.clu-select {
  min-width: 260px;
}
.bar-hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.opt-sub {
  float: right;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  margin-left: 12px;
}
.skip-block {
  margin-top: 10px;
}
.skip-title {
  font-size: 13px;
  font-weight: 600;
  margin: 8px 0 4px;
}
</style>

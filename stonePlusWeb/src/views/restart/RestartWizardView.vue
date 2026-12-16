<template>
  <PageHeader
    title="新建重启单"
    subtitle="选服务集 → 定范围 → 策略与冻结 (创建即草稿, 详情页开始重启)"
  >
    <template #actions>
      <el-button @click="router.push('/restart')">
        返回服务集重启
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <el-steps
      :active="activeStep"
      align-center
      finish-status="success"
      class="wizard-steps"
    >
      <el-step title="范围" />
      <el-step title="策略与冻结" />
    </el-steps>

    <!-- ============ Step 1: 服务集 + 范围 ============ -->
    <div
      v-show="activeStep === 0"
      v-loading="instancesLoading"
      class="step-panel"
    >
      <el-form
        label-width="96px"
        class="scope-form"
      >
        <el-form-item label="重启单名称">
          <el-input
            v-model="taskName"
            :placeholder="defaultTaskName ? `留空按「${defaultTaskName}」自动命名` : '留空自动命名'"
            :disabled="!serviceId"
            style="width: 380px"
            @input="taskNameTouched = true"
          />
          <div class="form-hint">
            用于重启列表展示; 未手动填写时按「服务集名 重启」自动生成
          </div>
        </el-form-item>
        <el-form-item label="业务域">
          <el-select
            v-model="domainFilter"
            clearable
            placeholder="全部域"
            style="width: 280px"
            @change="loadServiceItems"
          >
            <el-option
              v-for="d in domainItems"
              :key="d.id"
              :label="d.label"
              :value="d.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item
          label="服务集"
          required
        >
          <el-select
            v-model="serviceId"
            filterable
            placeholder="选择要重启的服务集"
            style="width: 380px"
          >
            <el-option
              v-for="s in serviceItems"
              :key="s.id"
              :label="s.label"
              :value="s.id"
            >
              <span>{{ s.label }}</span>
              <span
                v-if="s.attrs?.domainName"
                class="opt-sub"
              >{{ s.attrs.domainName }}</span>
            </el-option>
          </el-select>
        </el-form-item>
        <el-form-item label="重启范围">
          <el-radio-group v-model="scopeType">
            <el-radio-button value="ALL">
              服务全量 ({{ instances.length }} 台)
            </el-radio-button>
            <el-radio-button value="CLUSTER">
              重启单元 (按集群)
            </el-radio-button>
            <el-radio-button value="CUSTOM">
              自定义子集
            </el-radio-button>
          </el-radio-group>
        </el-form-item>
      </el-form>

      <div
        v-if="scopeType === 'CLUSTER'"
        class="scope-panel"
      >
        <template v-if="clusterChips.length">
          <div class="chip-group">
            <el-check-tag
              v-for="c in clusterChips"
              :key="c.id"
              :checked="checkedClusterIdSet.has(c.id)"
              @change="v => toggleCluster(c.id, v === true)"
            >
              {{ c.name }} ({{ c.count }})
            </el-check-tag>
          </div>
          <div
            v-if="unclusteredCount > 0"
            class="form-hint"
          >
            另有 {{ unclusteredCount }} 个实例未加入任何集群, 不在本档可选范围。
          </div>
        </template>
        <div
          v-else
          class="form-hint"
        >
          该服务集的实例还没有集群归属 — 请用「服务全量」或「自定义子集」。
        </div>
      </div>

      <div
        v-if="scopeType === 'CUSTOM'"
        class="scope-panel"
      >
        <el-button
          :icon="Plus"
          @click="customDrawerVisible = true"
        >
          选择实例
        </el-button>
        <span class="form-hint">已选 {{ customIds.length }} 台</span>
        <div
          v-if="customIds.length"
          class="chip-row"
        >
          <el-tag
            v-for="inst in frozenInstances"
            :key="inst.processId"
            closable
            @close="removeCustom(inst.processId)"
          >
            {{ inst.processName || inst.processId }} · {{ inst.ip }}
          </el-tag>
        </div>
      </div>

      <div class="scope-footer">
        <span>将冻结 <b>{{ frozenCount }}</b> 台 · DISABLED 实例已排除</span>
        <span
          v-if="overCap"
          class="danger-text"
        >
          · 超过单张重启单 {{ RESTART_MAX_ITEMS }} 台上限, 请缩小范围
        </span>
      </div>

      <!-- 选中实例明细 (三档通用; 集群档按单元分组展开) -->
      <div
        v-if="frozenCount > 0"
        class="scope-detail"
      >
        <div class="scope-detail__head">
          <span class="section-title">选中实例 ({{ frozenCount }})</span>
          <el-button
            link
            type="primary"
            size="small"
            @click="detailCollapsed = !detailCollapsed"
          >
            {{ detailCollapsed ? '展开' : '收起' }}
          </el-button>
        </div>
        <template v-if="!detailCollapsed">
          <div
            v-for="group in detailGroups"
            :key="group.key"
            class="scope-detail__group"
          >
            <div class="scope-detail__group-title">
              {{ group.name }}
              <span class="muted">{{ group.instances.length }} 台</span>
            </div>
            <el-table
              :data="group.instances"
              size="small"
              class="scope-detail__table"
            >
              <el-table-column label="实例">
                <template #default="{ row }">
                  <div class="cell-main">
                    {{ row.processName || row.processId }}
                  </div>
                  <div class="cell-sub">
                    {{ row.ip }}
                  </div>
                </template>
              </el-table-column>
              <el-table-column
                label="SSH 账号"
                width="120"
              >
                <template #default="{ row }">
                  <span class="mono">{{ row.username || '-' }}</span>
                </template>
              </el-table-column>
              <el-table-column
                label="部署路径"
                min-width="180"
                show-overflow-tooltip
              >
                <template #default="{ row }">
                  <span class="mono">{{ row.deployPath }}</span>
                </template>
              </el-table-column>
              <el-table-column
                v-if="scopeType !== 'CLUSTER'"
                label="集群"
                min-width="120"
              >
                <template #default="{ row }">
                  {{ clusterText(row as TopoInstanceVO) }}
                </template>
              </el-table-column>
            </el-table>
          </div>
        </template>
      </div>
    </div>

    <!-- ============ Step 2: 策略与冻结 ============ -->
    <div
      v-show="activeStep === 1"
      class="step-panel"
    >
      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="unit-note"
        title="批次按重启单元 (服务集 × 集群) 自动划分, 单元间并发、单元内滚动重启; 不人工划批。重启 = 先停止现有进程再启动, 期间服务不可用。"
      />

      <el-form
        :inline="true"
        class="batch-form"
      >
        <el-form-item label="滚动间隔">
          <el-radio-group v-model="rollingInterval">
            <el-radio-button
              v-for="n in RELEASE_ROLLING_INTERVAL_CHOICES"
              :key="n"
              :value="n"
            >
              {{ ROLLING_INTERVAL_LABEL[n] }}
            </el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="启停策略">
          <el-radio-group v-model="stopPreset">
            <el-radio-button
              v-for="(preset, key) in RELEASE_STOP_PRESETS"
              :key="key"
              :value="key"
            >
              {{ preset.label }}
            </el-radio-button>
          </el-radio-group>
          <span class="preset-hint">
            {{ strategyCustomized ? '已按高级设置调整 (当前档位见下方)' : activePreset.hint }}
          </span>
        </el-form-item>
      </el-form>

      <div class="advanced-toggle">
        <el-link
          type="primary"
          :underline="false"
          @click="showAdvanced = !showAdvanced"
        >
          {{ showAdvanced ? '收起高级设置' : '高级设置 · 逐项调整停止与验证策略' }}
        </el-link>
      </div>
      <el-form
        v-show="showAdvanced"
        :inline="true"
        class="batch-form advanced-form"
      >
        <el-form-item label="停止类型">
          <el-radio-group v-model="stopModeChoice">
            <el-radio-button
              v-for="m in RELEASE_STOP_MODE_CHOICES"
              :key="m"
              :value="m"
            >
              {{ RELEASE_STOP_MODE_CHOICE_LABEL[m] }}
            </el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="停止观察窗">
          <el-radio-group v-model="observeChoice">
            <el-radio-button
              v-for="n in RELEASE_OBSERVE_CHOICES"
              :key="n"
              :value="n"
            >
              {{ RELEASE_OBSERVE_LABEL[n] }}
            </el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="验证次数">
          <el-radio-group v-model="verifyChoice">
            <el-radio-button
              v-for="n in RELEASE_VERIFY_CHOICES"
              :key="n"
              :value="n"
            >
              {{ RELEASE_VERIFY_LABEL[n] }}
            </el-radio-button>
          </el-radio-group>
        </el-form-item>
        <div class="advanced-warn">
          「强制停止」直接发 KILL, 跳过停止脚本, 仅用于无状态服务; 观察窗 0 不检测守护拉起。
        </div>
      </el-form>

      <div class="batch-cards">
        <div
          v-for="(u, i) in unitBatches"
          :key="u.clusterId || `ungrouped-${i}`"
          class="batch-card"
        >
          <div class="batch-card__head">
            <span class="batch-card__title">{{ u.name }}</span>
            <el-tag
              size="small"
              type="info"
            >
              {{ u.processIds.length }} 台
            </el-tag>
          </div>
        </div>
      </div>

      <!-- 冻结预览: 逐实例清单 (无版本列 — 重启不改版本) -->
      <el-table
        v-loading="instancesLoading"
        :data="frozenInstances"
        size="small"
        class="freeze-table"
        row-key="processId"
        empty-text="范围未确定"
      >
        <el-table-column label="实例">
          <template #default="{ row }">
            <div class="cell-main">
              {{ row.processName || row.processId }}
            </div>
            <div class="cell-sub">
              {{ row.ip }}
            </div>
          </template>
        </el-table-column>
        <el-table-column label="重启单元">
          <template #default="{ row }">
            {{ unitNameOf(row.processId) }}
          </template>
        </el-table-column>
        <el-table-column
          label="SSH 账号"
          width="120"
        >
          <template #default="{ row }">
            <span class="mono">{{ row.username || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column
          label="部署路径"
          min-width="180"
          show-overflow-tooltip
        >
          <template #default="{ row }">
            <span class="mono">{{ row.deployPath }}</span>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- ============ 底部导航 ============ -->
    <div class="wizard-footer">
      <el-button
        v-if="activeStep > 0"
        @click="activeStep--"
      >
        上一步
      </el-button>
      <span class="footer-hint">{{ footerHint }}</span>
      <el-button
        v-if="activeStep < 1"
        type="primary"
        :disabled="!canNext"
        @click="goNext"
      >
        下一步
      </el-button>
      <el-button
        v-else
        type="primary"
        :loading="creating"
        :disabled="frozenCount === 0"
        @click="onCreate"
      >
        生成重启单
      </el-button>
    </div>

    <!-- ============ 自定义子集抽屉 ============ -->
    <el-drawer
      v-model="customDrawerVisible"
      title="选择重启实例"
      size="680px"
      :close-on-click-modal="false"
    >
      <el-input
        v-model="customKeyword"
        clearable
        placeholder="服务名 / IP / 部署路径过滤"
        style="width: 280px"
      />
      <span class="form-hint">已选 {{ customIds.length }} 台</span>
      <el-table
        :data="customFiltered"
        size="small"
        height="60vh"
        class="custom-table"
      >
        <el-table-column
          width="44"
          align="center"
        >
          <template #header>
            <el-checkbox
              :model-value="allCustomChecked"
              :indeterminate="someCustomChecked && !allCustomChecked"
              @change="v => toggleAllCustom(v === true)"
            />
          </template>
          <template #default="{ row }">
            <el-checkbox
              :model-value="customIdSet.has(row.processId)"
              @change="v => toggleCustom(row.processId, v === true)"
            />
          </template>
        </el-table-column>
        <el-table-column label="实例">
          <template #default="{ row }">
            <div class="cell-main">
              {{ row.processName || row.processId }}
            </div>
            <div class="cell-sub">
              {{ row.ip }}
            </div>
          </template>
        </el-table-column>
        <el-table-column
          label="部署路径"
          min-width="180"
        >
          <template #default="{ row }">
            <span class="mono">{{ row.deployPath }}</span>
          </template>
        </el-table-column>
        <el-table-column label="集群">
          <template #default="{ row }">
            {{ clusterText(row as TopoInstanceVO) }}
          </template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button @click="customDrawerVisible = false">
          完成
        </el-button>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 重启向导两步 (SPEC_RESTART §6.2) — 发版向导的裁剪复刻:
 * ① 服务集 + 范围三档 (名称/业务域合并进本步; 无选包 — 重启不动文件)
 * ② 策略与冻结: 滚动间隔档位 + 启停场景预设/高级逐项 + 重启单元只读预览 + 冻结表
 * <p>门控: 第 1 步须已选服务集且范围非空; 创建前确认框带「先停止现有进程」红线文案。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'

import PageHeader from '@/components/common/PageHeader.vue'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { queryOptions, type OptionItem } from '@/api/options'
import { createRestartTask, type RestartScopeSpec } from '@/api/restart'
import { pageTopoInstances, type TopoInstanceVO } from '@/api/topo'
import { buildUnitBatches, describeRollingInterval } from '@/utils/releaseWizard'
import {
  RELEASE_ROLLING_INTERVAL_CHOICES,
  ROLLING_INTERVAL_LABEL,
  RELEASE_STOP_MODE_CHOICES,
  RELEASE_STOP_MODE_CHOICE_LABEL,
  RELEASE_OBSERVE_CHOICES,
  RELEASE_OBSERVE_LABEL,
  RELEASE_VERIFY_CHOICES,
  RELEASE_VERIFY_LABEL,
  RELEASE_STOP_PRESETS,
  type ReleaseRollingInterval,
  type ReleaseStopPresetKey,
  type ReleaseStopModeChoice,
  type ReleaseObserveChoice,
  type ReleaseVerifyChoice
} from '@/constants/enums'

const RESTART_MAX_ITEMS = 200

const router = useRouter()
const route = useRoute()
const { handle } = useErrorHandler()

const activeStep = ref(0)

// ============ Step 1: 服务集 + 范围 ============
const serviceId = ref('')

// 业务域切片: 域选择只影响服务集候选, 不改已选值
const domainFilter = ref('')
const domainItems = ref<OptionItem[]>([])
async function loadDomainItems() {
  try {
    domainItems.value = await queryOptions('topo-domain')
  } catch (e) {
    handle(e)
    domainItems.value = []
  }
}

type ServiceOptionAttrs = { category?: string | null; domainId?: string | null; domainName?: string | null }
const serviceItems = ref<OptionItem<ServiceOptionAttrs>[]>([])

async function loadServiceItems() {
  try {
    serviceItems.value = await queryOptions<ServiceOptionAttrs>(
      'topo-service',
      domainFilter.value ? { domainId: domainFilter.value } : {}
    )
  } catch (e) {
    handle(e)
    serviceItems.value = []
  }
}

// 选了不在当前域切片里的服务集 → 清掉 (防「域显示与实际对象不符」)
watch(domainFilter, () => {
  if (serviceId.value && !serviceItems.value.some(s => s.id === serviceId.value)) {
    serviceId.value = ''
  }
})

// 重启单名称: 未手动编辑时跟随默认「服务集名 重启」
const taskName = ref('')
const taskNameTouched = ref(false)
const defaultTaskName = computed(() => {
  const svc = serviceItems.value.find(s => s.id === serviceId.value)
  return svc?.label ? `${svc.label} 重启` : ''
})
watch(defaultTaskName, v => {
  if (!taskNameTouched.value) taskName.value = v
})

const instancesLoading = ref(false)
const instances = ref<TopoInstanceVO[]>([])
const instancesTotal = ref(0)
const scopeType = ref<'ALL' | 'CLUSTER' | 'CUSTOM'>('ALL')
const checkedClusterIds = ref<string[]>([])
const customIds = ref<string[]>([])
const customDrawerVisible = ref(false)
const customKeyword = ref('')

async function loadInstances() {
  if (!serviceId.value) {
    instances.value = []
    instancesTotal.value = 0
    return
  }
  instancesLoading.value = true
  try {
    const r = await pageTopoInstances(
      { current: 1, size: RESTART_MAX_ITEMS },
      { serviceId: serviceId.value, bound: true, status: 'ENABLED' }
    )
    instances.value = r.records
    instancesTotal.value = r.total
  } catch (e) {
    handle(e)
    instances.value = []
    instancesTotal.value = 0
  } finally {
    instancesLoading.value = false
  }
}

const clusterChips = computed(() => {
  const m = new Map<string, { id: string; name: string; count: number }>()
  for (const inst of instances.value) {
    const ids = inst.clusterIds ?? []
    const names = inst.clusterNames ?? []
    ids.forEach((id, i) => {
      const e = m.get(id)
      if (e) e.count++
      else m.set(id, { id, name: names[i] ?? id, count: 1 })
    })
  }
  return [...m.values()]
})
const checkedClusterIdSet = computed(() => new Set(checkedClusterIds.value))
const unclusteredCount = computed(() => instances.value.filter(it => !(it.clusterIds ?? []).length).length)
const overCap = computed(() => instancesTotal.value > RESTART_MAX_ITEMS)
const frozenInstances = computed<TopoInstanceVO[]>(() => {
  if (scopeType.value === 'ALL') return instances.value
  if (scopeType.value === 'CLUSTER') {
    const checked = checkedClusterIdSet.value
    return instances.value.filter(it => (it.clusterIds ?? []).some(id => checked.has(id)))
  }
  const sel = new Set(customIds.value)
  return instances.value.filter(it => it.processId && sel.has(it.processId))
})
const frozenCount = computed(() => frozenInstances.value.length)

const scopeSpec = computed<RestartScopeSpec>(() => {
  if (scopeType.value === 'CLUSTER') return { type: 'CLUSTER', clusterIds: checkedClusterIds.value }
  if (scopeType.value === 'CUSTOM') return { type: 'CUSTOM', processIds: customIds.value }
  return { type: 'ALL' }
})

function toggleCluster(id: string, on: boolean) {
  checkedClusterIds.value = on
    ? [...checkedClusterIds.value, id]
    : checkedClusterIds.value.filter(c => c !== id)
}
function toggleCustom(pid: string, on: boolean) {
  customIds.value = on ? [...customIds.value, pid] : customIds.value.filter(c => c !== pid)
}
function removeCustom(pid: string) {
  customIds.value = customIds.value.filter(c => c !== pid)
}
const customIdSet = computed(() => new Set(customIds.value))
const customFiltered = computed(() => {
  const kw = customKeyword.value.trim().toLowerCase()
  if (!kw) return instances.value
  return instances.value.filter(it =>
    [it.processName, it.ip, it.deployPath].some(v => v && v.toLowerCase().includes(kw))
  )
})
const allCustomChecked = computed(
  () => customFiltered.value.length > 0 && customFiltered.value.every(r => customIdSet.value.has(r.processId))
)
const someCustomChecked = computed(() => customFiltered.value.some(r => customIdSet.value.has(r.processId)))
function toggleAllCustom(on: boolean) {
  const ids = customFiltered.value.map(r => r.processId).filter(Boolean) as string[]
  customIds.value = on ? [...new Set([...customIds.value, ...ids])] : customIds.value.filter(c => !ids.includes(c))
}
const clusterText = (row: TopoInstanceVO) => (row.clusterNames ?? []).join('、') || '未分组'

// ============ 范围明细 (三档通用; 集群档按单元分组) ============
const detailCollapsed = ref(false)

interface DetailGroup {
  key: string
  name: string
  instances: TopoInstanceVO[]
}

const detailGroups = computed<DetailGroup[]>(() => {
  const list = frozenInstances.value
  if (scopeType.value !== 'CLUSTER') {
    return [{ key: 'all', name: '全部', instances: list }]
  }
  const groups: DetailGroup[] = []
  for (const chip of clusterChips.value) {
    if (!checkedClusterIdSet.value.has(chip.id)) continue
    const groupInstances = list.filter(it => (it.clusterIds ?? []).includes(chip.id))
    if (groupInstances.length) groups.push({ key: chip.id, name: chip.name, instances: groupInstances })
  }
  return groups
})

// ============ Step 2: 重启单元 / 滚动间隔 / 启停策略 ============
const unitBatches = computed(() => buildUnitBatches(frozenInstances.value))
const rollingInterval = ref<ReleaseRollingInterval>(0)

/** 启停策略: 预设一键填三个值; 高级逐项覆盖 ('DEFAULT' 哨兵 = 提交时不传 = 跟随系统默认) */
const stopPreset = ref<ReleaseStopPresetKey>('STANDARD')
const showAdvanced = ref(false)
const stopModeChoice = ref<ReleaseStopModeChoice>('DEFAULT')
const observeChoice = ref<ReleaseObserveChoice>('DEFAULT')
const verifyChoice = ref<ReleaseVerifyChoice>('DEFAULT')

const activePreset = computed(() => RELEASE_STOP_PRESETS[stopPreset.value])
watch(stopPreset, (key) => {
  const p = RELEASE_STOP_PRESETS[key]
  stopModeChoice.value = p.stopMode ?? 'DEFAULT'
  observeChoice.value = (p.stopObserveSeconds ?? 'DEFAULT') as ReleaseObserveChoice
  verifyChoice.value = (p.verifyProbeCount ?? 'DEFAULT') as ReleaseVerifyChoice
}, { immediate: true })
const strategyCustomized = computed(() => {
  const p = activePreset.value
  return stopModeChoice.value !== (p.stopMode ?? 'DEFAULT')
    || observeChoice.value !== (p.stopObserveSeconds ?? 'DEFAULT')
    || verifyChoice.value !== (p.verifyProbeCount ?? 'DEFAULT')
})

/** 提交值: 'DEFAULT' 哨兵 → 不传 (undefined), 后端 NULL 回退; 显式档位 → 具体值 */
function strategyPayload() {
  return {
    stopMode: stopModeChoice.value === 'DEFAULT' ? undefined : stopModeChoice.value,
    stopObserveSeconds: observeChoice.value === 'DEFAULT' ? undefined : observeChoice.value,
    verifyProbeCount: verifyChoice.value === 'DEFAULT' ? undefined : verifyChoice.value
  }
}

const unitOf = computed(() => {
  const m = new Map<string, { name: string }>()
  for (const u of unitBatches.value) {
    for (const pid of u.processIds) m.set(pid, { name: u.name })
  }
  return m
})
const unitNameOf = (pid: string) => unitOf.value.get(pid)?.name ?? '-'

// ============ 步骤门控 ============
const canNext = computed(
  () => !!serviceId.value && frozenCount.value > 0 && frozenCount.value <= RESTART_MAX_ITEMS
)
const footerHint = computed(() => {
  if (activeStep.value === 0) {
    if (!serviceId.value) return '请选择服务集'
    if (instancesLoading.value) return '实例加载中…'
    if (overCap.value) return `超过单张重启单 ${RESTART_MAX_ITEMS} 台上限, 请缩小范围`
    if (frozenCount.value === 0) return '所选范围没有可用实例'
    return `将重启 ${frozenCount.value} 台`
  }
  return `按 ${unitBatches.value.length} 个重启单元重启 ${frozenCount.value} 台 · 间隔 ${ROLLING_INTERVAL_LABEL[rollingInterval.value]}`
})
function goNext() {
  if (!canNext.value) return
  activeStep.value++
}

// ============ 生成重启单 ============
const creating = ref(false)

async function onCreate() {
  if (frozenCount.value === 0) return
  try {
    await ElMessageBox.confirm(
      `将按 ${unitBatches.value.length} 个重启单元滚动重启 ${frozenCount.value} 个实例` +
        ` (${describeRollingInterval(rollingInterval.value, '重启单元')})。` +
        '重启会先停止现有进程再启动, 期间服务不可用约几十秒。确定创建重启单?',
      '生成重启单',
      { confirmButtonText: '生成重启单', cancelButtonText: '再想想', type: 'warning' }
    )
  } catch {
    return
  }
  creating.value = true
  try {
    const task = await createRestartTask({
      serviceId: serviceId.value,
      name: taskName.value.trim() || defaultTaskName.value || undefined,
      scope: scopeSpec.value,
      rollingIntervalSeconds: rollingInterval.value,
      ...strategyPayload()
    })
    ElMessage.success('重启单已生成 (草稿), 可在详情页「开始重启」')
    void router.push(`/restart/tasks/${task.id}`)
  } catch (e) {
    handle(e)
  } finally {
    creating.value = false
  }
}

// ============ 服务集切换 / 深链 ============
watch(serviceId, () => {
  scopeType.value = 'ALL'
  checkedClusterIds.value = []
  customIds.value = []
  void loadInstances().then(applyDeepLinkCluster)
})

const pendingClusterId = ref('')
function applyDeepLinkCluster() {
  if (!pendingClusterId.value) return
  if (clusterChips.value.some(c => c.id === pendingClusterId.value)) {
    scopeType.value = 'CLUSTER'
    checkedClusterIds.value = [pendingClusterId.value]
  }
  pendingClusterId.value = ''
}

onMounted(() => {
  void loadDomainItems()
  void loadServiceItems()
  const q = route.query
  const sid = typeof q.serviceId === 'string' ? q.serviceId : ''
  const cid = typeof q.clusterId === 'string' ? q.clusterId : ''
  if (sid) {
    serviceId.value = sid
    if (cid) pendingClusterId.value = cid
  }
})
</script>

<style scoped>
.wizard-steps {
  margin-bottom: 20px;
}

.step-panel {
  min-height: 320px;
}

.muted {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.mono {
  font-family: 'JetBrains Mono', Menlo, Consolas, monospace;
  font-size: 12px;
}

.danger-text {
  color: var(--el-color-danger);
  font-size: 12px;
}

.form-hint {
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.7;
  margin-left: 8px;
}

.cell-main {
  font-weight: 500;
}

.cell-sub {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.opt-sub {
  color: var(--el-text-color-secondary);
  font-size: 12px;
  margin-left: 8px;
}

.section-title {
  font-weight: 600;
  margin: 12px 0 8px;
}

.scope-form {
  max-width: 640px;
}

.scope-panel {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  padding: 12px 16px;
  margin-bottom: 12px;
}

.chip-group,
.chip-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.scope-footer {
  padding: 10px 16px;
  background: var(--el-fill-color-lighter);
  border-radius: 6px;
  font-size: 13px;
}

.scope-footer b {
  color: var(--el-color-primary);
}

.scope-detail {
  margin-top: 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  padding: 10px 14px 14px;
}

.scope-detail__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.scope-detail__head .section-title {
  margin: 0;
}

.scope-detail__group {
  margin-top: 10px;
}

.scope-detail__group-title {
  font-size: 13px;
  font-weight: 600;
  margin-bottom: 6px;
}

.scope-detail__table {
  width: 100%;
}

.unit-note {
  margin-bottom: 12px;
}

.batch-form {
  margin-bottom: 12px;
}

.preset-hint {
  margin-left: 10px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.advanced-toggle {
  margin: 4px 0 10px;
}

.advanced-form {
  padding: 12px;
  background: var(--el-fill-color-lighter);
  border-radius: 4px;
}

.advanced-warn {
  flex-basis: 100%;
  font-size: 12px;
  color: var(--el-color-warning);
}

.batch-cards {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 12px;
}

.batch-card {
  border: 1px solid var(--el-border-color);
  border-radius: 6px;
  padding: 10px 14px;
  min-width: 230px;
}

.batch-card__head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.batch-card__title {
  font-weight: 600;
  font-size: 13px;
}

.freeze-table {
  width: 100%;
}

.wizard-footer {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px solid var(--el-border-color-lighter);
}

.footer-hint {
  flex: 1;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
</style>

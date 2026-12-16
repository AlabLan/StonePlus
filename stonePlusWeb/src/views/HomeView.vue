<template>
  <PageHeader
    title="工作台"
    subtitle="主机 / SSH账号 / 服务 / 任务 全局总体统计"
  >
    <template #actions>
      <el-button
        :icon="Refresh"
        :loading="loading"
        @click="loadOverview"
      >
        刷新
      </el-button>
    </template>
  </PageHeader>

  <div class="dashboard">
    <el-alert
      v-if="errorMessage"
      title="工作台数据加载失败"
      :description="errorMessage"
      type="error"
      show-icon
      :closable="false"
      class="dashboard__alert"
    >
      <template #default>
        <el-button
          data-testid="overview-retry"
          type="primary"
          link
          @click="loadOverview"
        >
          重新加载
        </el-button>
      </template>
    </el-alert>

    <div
      v-loading="loading"
      class="dashboard__body"
    >
      <!-- ============ 常用操作 (保留快捷入口) ============ -->
      <section class="quick-bar">
        <button
          type="button"
          class="quick-item"
          @click="$router.push('/host/list')"
        >
          <el-icon class="quick-item__icon">
            <CirclePlus />
          </el-icon>
          <div class="quick-item__body">
            <div class="quick-item__title">
              新建主机
            </div>
            <div class="quick-item__hint">
              录入 IP / SSH 端口接入平台
            </div>
          </div>
        </button>
        <button
          type="button"
          class="quick-item"
          @click="$router.push('/account/create')"
        >
          <el-icon class="quick-item__icon">
            <Key />
          </el-icon>
          <div class="quick-item__body">
            <div class="quick-item__title">
              新建 SSH账号
            </div>
            <div class="quick-item__hint">
              绑定主机并录入凭据
            </div>
          </div>
        </button>
        <button
          type="button"
          class="quick-item"
          @click="$router.push('/op/collect')"
        >
          <el-icon class="quick-item__icon">
            <Cpu />
          </el-icon>
          <div class="quick-item__body">
            <div class="quick-item__title">
              主机信息采集
            </div>
            <div class="quick-item__hint">
              单台 / 批量 / 全量采集
            </div>
          </div>
        </button>
        <button
          type="button"
          class="quick-item"
          @click="$router.push('/op/check')"
        >
          <el-icon class="quick-item__icon">
            <Connection />
          </el-icon>
          <div class="quick-item__body">
            <div class="quick-item__title">
              SSH账号登录校验
            </div>
            <div class="quick-item__hint">
              凭据可用性批量复检
            </div>
          </div>
        </button>
      </section>

      <!-- ============ 1 · 主机 ============ -->
      <section
        class="wb-panel"
        data-testid="wb-host-panel"
      >
        <header class="wb-panel__head">
          <div>
            <h2 class="wb-panel__title">
              主机资产
            </h2>
            <p class="wb-panel__subtitle">
              纳管规模 · 验证状态 · 采集资产分布
            </p>
          </div>
          <el-button
            text
            type="primary"
            @click="$router.push('/host/list')"
          >
            查看全部
          </el-button>
        </header>

        <div class="kpi-grid">
          <article
            v-for="k in hostKpis"
            :key="k.testid"
            class="kpi"
            :data-testid="k.testid"
          >
            <header class="kpi__head">
              <span class="kpi__label">{{ k.label }}</span>
              <span
                v-if="k.chip"
                class="kpi__chip"
                :class="`kpi__chip--${k.chipClass}`"
              >{{ k.chip }}</span>
            </header>
            <div class="kpi__value">
              {{ k.value }}
            </div>
            <footer class="kpi__foot">
              {{ k.foot }}
            </footer>
          </article>
        </div>

        <div class="chart-grid chart-grid--4">
          <div class="chart-card">
            <h3 class="chart-card__title">
              状态分布
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="hostStatusOption"
              autoresize
            />
          </div>
          <div class="chart-card">
            <h3 class="chart-card__title">
              近 7 天新增
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="hostTrendOption"
              autoresize
            />
          </div>
          <div class="chart-card">
            <h3 class="chart-card__title">
              厂商归属
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="hostManufacturerOption"
              autoresize
            />
          </div>
          <div class="chart-card">
            <h3 class="chart-card__title">
              发行版 / 版本
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="hostOsVersionOption"
              autoresize
            />
          </div>
        </div>

        <div class="chart-grid chart-grid--4 wb-panel__chart-row">
          <div class="chart-card">
            <h3 class="chart-card__title">
              CPU 架构
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="hostArchOption"
              autoresize
            />
          </div>
          <div class="chart-card">
            <h3 class="chart-card__title">
              CPU 核数分布
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="hostCoreOption"
              autoresize
            />
          </div>
          <div class="chart-card">
            <h3 class="chart-card__title">
              内存规格分布
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="hostMemoryOption"
              autoresize
            />
          </div>
          <div class="chart-card">
            <h3 class="chart-card__title">
              磁盘容量分布
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="hostDiskOption"
              autoresize
            />
          </div>
        </div>
      </section>

      <!-- ============ 2 · SSH账号 ============ -->
      <section
        class="wb-panel"
        data-testid="wb-account-panel"
      >
        <header class="wb-panel__head">
          <div>
            <h2 class="wb-panel__title">
              SSH账号
            </h2>
            <p class="wb-panel__subtitle">
              凭据健康 · 过期预警 · 密度分布
            </p>
          </div>
          <el-button
            text
            type="primary"
            @click="$router.push('/account/list')"
          >
            查看全部
          </el-button>
        </header>

        <div class="kpi-grid">
          <article
            v-for="k in accountKpis"
            :key="k.testid"
            class="kpi"
            :data-testid="k.testid"
          >
            <header class="kpi__head">
              <span class="kpi__label">{{ k.label }}</span>
              <span
                v-if="k.chip"
                class="kpi__chip"
                :class="`kpi__chip--${k.chipClass}`"
              >{{ k.chip }}</span>
            </header>
            <div class="kpi__value">
              {{ k.value }}
            </div>
            <footer class="kpi__foot">
              {{ k.foot }}
            </footer>
          </article>
        </div>

        <CheckStatsCard
          :stats="overview?.account.checkStats ?? null"
          :loading="false"
          scope="global"
          class="wb-panel__checkstats"
        />

        <div class="chart-grid chart-grid--3">
          <div class="chart-card">
            <h3 class="chart-card__title">
              账号类型
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="accountTypeOption"
              autoresize
            />
          </div>
          <div class="chart-card">
            <h3 class="chart-card__title">
              临期分布
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="expiryBucketOption"
              autoresize
            />
          </div>
          <div class="chart-card">
            <h3 class="chart-card__title">
              账号密度 Top5
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="accountHostOption"
              autoresize
            />
          </div>
        </div>
      </section>

      <!-- ============ 3 · 服务 ============ -->
      <section
        class="wb-panel"
        data-testid="wb-process-panel"
      >
        <header class="wb-panel__head">
          <div>
            <h2 class="wb-panel__title">
              服务
            </h2>
            <p class="wb-panel__subtitle">
              纳管状态 · 需要介入项 · 变更原因
            </p>
          </div>
          <el-button
            text
            type="primary"
            @click="$router.push('/process/list')"
          >
            查看全部
          </el-button>
        </header>

        <div class="kpi-grid">
          <article
            v-for="k in processKpis"
            :key="k.testid"
            class="kpi"
            :data-testid="k.testid"
          >
            <header class="kpi__head">
              <span class="kpi__label">{{ k.label }}</span>
              <span
                v-if="k.chip"
                class="kpi__chip"
                :class="`kpi__chip--${k.chipClass}`"
              >{{ k.chip }}</span>
            </header>
            <div class="kpi__value">
              {{ k.value }}
            </div>
            <footer class="kpi__foot">
              {{ k.foot }}
            </footer>
          </article>
        </div>

        <div class="chart-grid chart-grid--3">
          <div class="chart-card">
            <h3 class="chart-card__title">
              业务状态分布
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="processStateOption"
              autoresize
            />
          </div>
          <div class="chart-card">
            <h3 class="chart-card__title">
              按主机分布 Top5
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="processHostOption"
              autoresize
            />
          </div>
          <div class="chart-card">
            <h3 class="chart-card__title">
              最近变更原因 Top5
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="processChangeOption"
              autoresize
            />
          </div>
        </div>

        <!-- systemd 服务纳管概要 (V10, 与进程纳管平行; 无纳管时不显示) -->
        <div
          v-if="systemdTotal > 0"
          class="systemd-summary"
        >
          <el-tag
            size="small"
            effect="dark"
            class="systemd-summary__tag"
          >
            systemd
          </el-tag>
          <span class="systemd-summary__text">
            共 <b>{{ systemdTotal }}</b> 个 systemd 服务：运行中
            <b class="systemd-summary__num">{{ systemdRunning }}</b> ·
            已停止 <b class="systemd-summary__num">{{ systemdStopped }}</b> ·
            追踪丢失
            <b :class="['systemd-summary__num', systemdUntracked > 0 ? 'systemd-summary__num--warn' : '']">{{ systemdUntracked }}</b>
            ·
            失败
            <b :class="['systemd-summary__num', systemdFailed > 0 ? 'systemd-summary__num--warn' : '']">{{ systemdFailed }}</b>
          </span>
          <el-button
            text
            type="primary"
            size="small"
            @click="$router.push('/systemd/list')"
          >
            查看
          </el-button>
        </div>
      </section>

      <!-- ============ 4 · 任务 ============ -->
      <section
        class="wb-panel"
        data-testid="wb-task-panel"
      >
        <header class="wb-panel__head">
          <div>
            <h2 class="wb-panel__title">
              任务
            </h2>
            <p class="wb-panel__subtitle">
              执行规模 · 状态构成 · 类型与触发
            </p>
          </div>
          <el-button
            text
            type="primary"
            @click="$router.push('/task')"
          >
            查看全部
          </el-button>
        </header>

        <div class="kpi-grid">
          <article
            v-for="k in taskKpis"
            :key="k.testid"
            class="kpi"
            :data-testid="k.testid"
          >
            <header class="kpi__head">
              <span class="kpi__label">{{ k.label }}</span>
              <span
                v-if="k.chip"
                class="kpi__chip"
                :class="`kpi__chip--${k.chipClass}`"
              >{{ k.chip }}</span>
            </header>
            <div class="kpi__value">
              {{ k.value }}
            </div>
            <footer class="kpi__foot">
              {{ k.foot }}
            </footer>
          </article>
        </div>

        <div class="chart-grid chart-grid--4">
          <div class="chart-card">
            <h3 class="chart-card__title">
              状态分布
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="taskStatusOption"
              autoresize
            />
          </div>
          <div class="chart-card">
            <h3 class="chart-card__title">
              近 7 天任务趋势
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="taskTrendOption"
              autoresize
            />
          </div>
          <div class="chart-card">
            <h3 class="chart-card__title">
              作业类型 Top8
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="taskOpOption"
              autoresize
            />
          </div>
          <div class="chart-card">
            <h3 class="chart-card__title">
              触发方式
            </h3>
            <v-chart
              class="chart-card__chart"
              :option="taskTriggerOption"
              autoresize
            />
          </div>
        </div>
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import {
  CirclePlus,
  Connection,
  Cpu,
  Key,
  Refresh
} from '@element-plus/icons-vue'
import VChart from 'vue-echarts'
import { use } from 'echarts/core'
import { BarChart, PieChart } from 'echarts/charts'
import {
  GridComponent,
  LegendComponent,
  TitleComponent,
  TooltipComponent
} from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import PageHeader from '@/components/common/PageHeader.vue'
import CheckStatsCard from '@/components/common/CheckStatsCard.vue'
import {
  ACCOUNT_TYPE_META,
  CPU_CORE_BUCKETS,
  DISK_BUCKETS,
  HOST_STATUS_META,
  LAST_CHANGE_CODE_META,
  MEMORY_BUCKETS,
  PROCESS_BUSINESS_STATE_META,
  TASK_STATUS_META,
  TASK_TRIGGER_TYPE_META,
  type HostBucketOption,
  type HostStatus,
  type ProcessBusinessState,
  type TaskStatus,
  type TaskTriggerType,
  type AccountType,
  type LastChangeCode
} from '@/constants/enums'
import { getWorkbenchOverview, type WorkbenchOverviewVO } from '@/api/workbench'
import { formatOperationName } from '@/utils/operationLabel'
import { useErrorHandler } from '@/composables/useErrorHandler'

use([
  PieChart,
  BarChart,
  GridComponent,
  LegendComponent,
  TitleComponent,
  TooltipComponent,
  CanvasRenderer
])

// 主题色 (与 styles/tokens.scss + CheckStatsCard 对齐, 硬编码保证 happy-dom 稳定)
const SUCCESS_COLOR = '#16865c'
const DANGER_COLOR = '#d63c3c'
const WARNING_COLOR = '#c97808'
const INFO_COLOR = '#909399'
const PRIMARY_COLOR = '#185fa5'
const PALETTE = ['#185fa5', '#378add', '#85b7eb', '#d63c3c', '#c97808', '#16865c', '#909399', '#993556', '#5f5e5a', '#1d9e75']

const loading = ref(false)
const errorMessage = ref('')
const overview = ref<WorkbenchOverviewVO | null>(null)
const { handle } = useErrorHandler()

const dist = (map: Record<string, number> | undefined, key: string): number => map?.[key] ?? 0
const fmt = (n: number | undefined): string => (n === undefined ? '-' : n.toLocaleString())
const sum = (a: number | undefined, b: number | undefined): number => (a ?? 0) + (b ?? 0)

/** 枚举 meta → 图表色 */
function tagColor(tagType: string): string {
  if (tagType === 'success') return SUCCESS_COLOR
  if (tagType === 'danger') return DANGER_COLOR
  if (tagType === 'warning') return WARNING_COLOR
  if (tagType === 'primary') return PRIMARY_COLOR
  return INFO_COLOR
}

function pieOption(items: { name: string; value: number; color: string }[]) {
  return {
    tooltip: { trigger: 'item', formatter: '{b}: {c} ({d}%)' },
    legend: { bottom: 0, icon: 'circle', itemWidth: 8, itemHeight: 8, textStyle: { fontSize: 11, color: '#606266' } },
    series: [
      {
        type: 'pie',
        radius: ['42%', '66%'],
        center: ['50%', '44%'],
        avoidLabelOverlap: false,
        label: { show: false },
        labelLine: { show: false },
        data: items.map((it) => ({ name: it.name, value: it.value, itemStyle: { color: it.color } }))
      }
    ]
  }
}

function barOptionH(items: { name: string; value: number; color?: string }[]) {
  return {
    grid: { left: 10, right: 34, top: 6, bottom: 6, containLabel: true },
    tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
    xAxis: { type: 'value', minInterval: 1, axisLabel: { color: '#909399', fontSize: 11 }, splitLine: { lineStyle: { color: '#eee' } } },
    yAxis: {
      type: 'category',
      inverse: true,
      data: items.map((it) => it.name),
      axisLine: { show: false },
      axisTick: { show: false },
      axisLabel: { color: '#606266', fontSize: 12 }
    },
    series: [
      {
        type: 'bar',
        barWidth: 14,
        label: { show: true, position: 'right', color: '#606266', fontSize: 11, formatter: '{c}' },
        data: items.map((it) => ({ value: it.value, itemStyle: { color: it.color ?? PRIMARY_COLOR } }))
      }
    ]
  }
}

function barOptionV(days: string[], values: number[], color: string) {
  return {
    grid: { left: 8, right: 8, top: 24, bottom: 6, containLabel: true },
    tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
    xAxis: {
      type: 'category',
      data: days,
      axisLabel: { color: '#909399', fontSize: 11 },
      axisLine: { lineStyle: { color: '#dcdfe6' } }
    },
    yAxis: { type: 'value', minInterval: 1, axisLabel: { color: '#909399', fontSize: 11 }, splitLine: { lineStyle: { color: '#eee' } } },
    series: [{ type: 'bar', barWidth: 18, itemStyle: { color }, data: values }]
  }
}

// ============ 主机域 ============
const hostKpis = computed(() => {
  const host = overview.value?.host
  const s = host?.statusDistribution
  return [
    { label: '主机总数', value: fmt(host?.total), chip: '资产', chipClass: 'primary', testid: 'host-total', foot: '全部纳管主机' },
    { label: '已验证', value: fmt(dist(s, 'VERIFIED')), chip: '正常', chipClass: 'success', testid: 'host-verified', foot: '资产采集完整' },
    { label: '待验证', value: fmt(dist(s, 'UNVERIFIED')), chip: '待采集', chipClass: 'warning', testid: 'host-unverified', foot: '尚未完成资产采集' },
    { label: '采集失败', value: fmt(dist(s, 'FAILED')), chip: dist(s, 'FAILED') > 0 ? '需关注' : '', chipClass: 'danger', testid: 'host-failed', foot: '最近一次采集失败' }
  ]
})

const hostStatusOption = computed(() => {
  const s = overview.value?.host.statusDistribution ?? {}
  const items = (Object.keys(HOST_STATUS_META) as HostStatus[])
    .map((k) => ({ name: HOST_STATUS_META[k].label, value: s[k] ?? 0, color: tagColor(HOST_STATUS_META[k].tagType) }))
    .filter((it) => it.value > 0)
  return pieOption(items)
})

const hostTrendOption = computed(() => {
  const trend = overview.value?.host.createdTrend7d ?? []
  return barOptionV(trend.map((t) => t.day.slice(5)), trend.map((t) => t.count), PRIMARY_COLOR)
})

// ---- 采集维度分布的公共处理 ----

/** 「未采集」档的展示名 (后端 SQL 层 IFNULL 归一出的一档**真实数据**, 不是"缺组") */
const UNKNOWN_LABEL = '未采集'

/**
 * 采集维度的自由值 → 展示名。
 *
 * 只有 UNKNOWN 需要转中文: 发行版 / 厂商 / 架构都是自由值 (厂商名最长实测 30 字符,
 * 如 `New H3C Technologies Co., Ltd.`), 穷举不了, 一律原样显示。
 */
function distLabel(key: string): string {
  return key === 'UNKNOWN' ? UNKNOWN_LABEL : key
}

/** 分布 map → 图表明细 (不排序, 排序策略由各图自定) */
function distItems(record: Record<string, number> | undefined): { name: string; value: number }[] {
  return Object.entries(record ?? {}).map(([k, v]) => ({ name: distLabel(k), value: v }))
}

/**
 * 数量降序取前 N 项, 其余合并为「其他」。
 *
 * 环形图/横条图的类别数必须收口 —— 厂商实测 12 家, 全画出来图例会换行压掉图本身。
 */
function topN(items: { name: string; value: number }[], n: number) {
  const sorted = [...items].sort((a, b) => b.value - a.value)
  if (sorted.length <= n) return sorted
  const head = sorted.slice(0, n)
  const rest = sorted.slice(n).reduce((acc, it) => acc + it.value, 0)
  if (rest > 0) head.push({ name: '其他', value: rest })
  return head
}

/** 自由值分布的配色: 灰色留给「未采集」(视觉降权), 其余按调色板轮转 */
function freeColor(name: string, i: number): string {
  return name === UNKNOWN_LABEL ? INFO_COLOR : PALETTE[i % PALETTE.length]
}

/** 厂商归属: 横条 Top5 + 其他 (标签过长时 ECharts 自动省略, tooltip 仍显示全名) */
const hostManufacturerOption = computed(() => {
  const rows = topN(distItems(overview.value?.host.manufacturerDistribution), 5)
  return barOptionH(
    rows.map((r) => ({
      name: r.name,
      value: r.value,
      color: r.name === UNKNOWN_LABEL ? INFO_COLOR : PRIMARY_COLOR
    }))
  )
})

/** 发行版 / 版本: 环形 —— key 是「发行版 + 版本」组合名 (如 `uos 20`), 一个发行版通常只有一个版本 */
const hostOsVersionOption = computed(() => {
  const rows = topN(distItems(overview.value?.host.osVersionDistribution), 6).filter((r) => r.value > 0)
  return pieOption(rows.map((r, i) => ({ name: r.name, value: r.value, color: freeColor(r.name, i) })))
})

/** CPU 架构: 环形 (x86_64 / aarch64 之类, 类别天然少, 核心诉求是占比) */
const hostArchOption = computed(() => {
  const rows = distItems(overview.value?.host.archDistribution)
    .filter((r) => r.value > 0)
    .sort((a, b) => b.value - a.value)
  return pieOption(rows.map((r, i) => ({ name: r.name, value: r.value, color: freeColor(r.name, i) })))
})

/**
 * 三张分桶图的公共取数: **按档位数组顺序**逐档取, 不排序、不合并、不滤零。
 *
 * 这是与上面几张图的关键差异 —— 按数量排序会把"规格由小到大"的梯度打散, 而那正是这三张图
 * 唯一的阅读价值; 滤零则会让刻度随数据跳变。档位顺序 = `constants/enums.ts` 里的数组顺序。
 */
function bucketBars(record: Record<string, number> | undefined, buckets: HostBucketOption[]) {
  return buckets.map((b) => ({
    name: b.label,
    value: dist(record, b.key),
    color: b.key === 'UNKNOWN' ? INFO_COLOR : PRIMARY_COLOR
  }))
}

/** CPU 核数分布 (逻辑核; 档位边界按生产实测值域 16~128 核定) */
const hostCoreOption = computed(() => barOptionH(bucketBars(overview.value?.host.coreBucketDistribution, CPU_CORE_BUCKETS)))

/** 内存规格分布 (MB → 档位; 边界取在标称规格之间的空隙, 避开 free -m 的 1.8% 偏差) */
const hostMemoryOption = computed(() => barOptionH(bucketBars(overview.value?.host.memoryBucketDistribution, MEMORY_BUCKETS)))

/** 磁盘容量分布 (GB; 容量规格总和, 不含使用率) */
const hostDiskOption = computed(() => barOptionH(bucketBars(overview.value?.host.diskBucketDistribution, DISK_BUCKETS)))

// ============ 账号域 ============
const accountKpis = computed(() => {
  const a = overview.value?.account
  const stats = a?.checkStats
  return [
    { label: '账号总数', value: fmt(a?.total), chip: '凭据', chipClass: 'accent', testid: 'account-total', foot: '全部 SSH 登录账号' },
    { label: '检测通过', value: fmt(stats?.successCount), chip: '正常', chipClass: 'success', testid: 'account-pass', foot: '最近一次校验成功' },
    { label: '检测失败', value: fmt(stats?.failedCount), chip: (stats?.failedCount ?? 0) > 0 ? '需关注' : '', chipClass: 'danger', testid: 'account-fail', foot: '最近一次校验失败' },
    { label: '7天内临期', value: fmt(a?.expiringWithin7d), chip: (a?.expiringWithin7d ?? 0) > 0 ? '含已过期' : '', chipClass: 'warning', testid: 'account-expiring', foot: '过期时间 ≤ 7 天' }
  ]
})

const accountTypeOption = computed(() => {
  const s = overview.value?.account.typeDistribution ?? {}
  const items = (Object.keys(ACCOUNT_TYPE_META) as AccountType[])
    .map((k) => ({ name: ACCOUNT_TYPE_META[k].label, value: s[k] ?? 0, color: tagColor(ACCOUNT_TYPE_META[k].tagType) }))
    .filter((it) => it.value > 0)
  return pieOption(items)
})

const expiryBucketOption = computed(() => {
  const b = overview.value?.account.expiryBuckets
  const items = [
    { name: '已过期', value: b?.expired ?? 0, color: DANGER_COLOR },
    // 快照陈旧的"已过期"单列: 灰色=待核实, 不跟真实过期抢红色 (与临期页 D9 降级同口径)
    { name: '疑似过期(快照陈旧)', value: b?.stale ?? 0, color: INFO_COLOR },
    { name: '7天内', value: b?.within7d ?? 0, color: WARNING_COLOR },
    { name: '7~30天', value: b?.within30d ?? 0, color: SUCCESS_COLOR }
  ].filter((it) => it.value > 0)
  return pieOption(items)
})

const accountHostOption = computed(() => {
  const rows = overview.value?.account.topAccountsByHost ?? []
  return barOptionH(rows.map((r) => ({ name: r.name, value: r.count })))
})

// ============ 服务域 ============
const processKpis = computed(() => {
  const p = overview.value?.process
  const s = p?.stateDistribution
  const pending = sum(dist(s, 'READY'), dist(s, 'UNTRACKED'))
  const failed = dist(s, 'FAILED')
  return [
    { label: '纳管总数', value: fmt(p?.total), chip: '服务', chipClass: 'accent', testid: 'process-total', foot: '全部纳管服务' },
    { label: '运行中', value: fmt(dist(s, 'ACTIVE')), chip: '正常', chipClass: 'success', testid: 'process-active', foot: 'ACTIVE 追踪正常' },
    { label: '待处理', value: fmt(pending), chip: pending > 0 ? '需介入' : '', chipClass: 'warning', testid: 'process-pending', foot: 'READY 待启动 + 追踪丢失' },
    { label: '异常', value: fmt(failed), chip: failed > 0 ? '需关注' : '', chipClass: 'danger', testid: 'process-failed', foot: 'FAILED 启动失败' }
  ]
})

const processStateOption = computed(() => {
  const s = overview.value?.process.stateDistribution ?? {}
  const items = (Object.keys(PROCESS_BUSINESS_STATE_META) as ProcessBusinessState[])
    .map((k) => ({ name: PROCESS_BUSINESS_STATE_META[k].label, value: s[k] ?? 0, color: tagColor(PROCESS_BUSINESS_STATE_META[k].tagType) }))
    .filter((it) => it.value > 0)
  return pieOption(items)
})

const processHostOption = computed(() => {
  const rows = overview.value?.process.topByHost ?? []
  return barOptionH(rows.map((r) => ({ name: r.name, value: r.count })))
})

const processChangeOption = computed(() => {
  const rows = overview.value?.process.topChangeCodes ?? []
  const items = rows.map((r) => {
    const meta = LAST_CHANGE_CODE_META[r.name as LastChangeCode]
    return { name: meta?.label ?? r.name, value: r.count, color: meta ? tagColor(meta.tagType) : INFO_COLOR }
  })
  return barOptionH(items)
})

// ============ systemd 域 (V10, 并入服务面板概要条) ============
const systemdTotal = computed(() => overview.value?.systemd?.total ?? 0)
const systemdRunning = computed(() => dist(overview.value?.systemd?.stateDistribution, 'RUNNING'))
const systemdStopped = computed(() => dist(overview.value?.systemd?.stateDistribution, 'STOPPED'))
const systemdUntracked = computed(() => dist(overview.value?.systemd?.stateDistribution, 'UNTRACKED'))
const systemdFailed = computed(() => dist(overview.value?.systemd?.stateDistribution, 'FAILED'))

// ============ 任务域 ============
const taskKpis = computed(() => {
  const t = overview.value?.task
  const s = t?.statusDistribution
  const active = sum(dist(s, 'PENDING'), dist(s, 'RUNNING'))
  const today = t?.trend7d?.at(-1)?.count ?? 0
  return [
    { label: '任务总数', value: fmt(t?.total), chip: '作业', chipClass: 'primary', testid: 'task-total', foot: '累计执行任务' },
    { label: '进行中', value: fmt(active), chip: active > 0 ? '运行中' : '', chipClass: 'warning', testid: 'task-active', foot: 'PENDING + RUNNING' },
    { label: '累计失败', value: fmt(dist(s, 'FAILED')), chip: dist(s, 'FAILED') > 0 ? '需关注' : '', chipClass: 'danger', testid: 'task-failed', foot: 'FAILED 状态累计' },
    { label: '今日执行', value: fmt(today), chip: '', chipClass: 'primary', testid: 'task-today', foot: '今天创建的任务数' }
  ]
})

const taskStatusOption = computed(() => {
  const s = overview.value?.task.statusDistribution ?? {}
  const items = (Object.keys(TASK_STATUS_META) as TaskStatus[])
    .map((k) => ({ name: TASK_STATUS_META[k].label, value: s[k] ?? 0, color: tagColor(TASK_STATUS_META[k].tagType) }))
    .filter((it) => it.value > 0)
  return pieOption(items)
})

const taskTrendOption = computed(() => {
  const trend = overview.value?.task.trend7d ?? []
  return barOptionV(trend.map((t) => t.day.slice(5)), trend.map((t) => t.count), PRIMARY_COLOR)
})

const taskOpOption = computed(() => {
  const s = overview.value?.task.opNameDistribution ?? {}
  const items = Object.entries(s)
    .sort((a, b) => b[1] - a[1])
    .map(([k, v], i) => ({ name: formatOperationName(k), value: v, color: PALETTE[i % PALETTE.length] }))
  return barOptionH(items)
})

const taskTriggerOption = computed(() => {
  const s = overview.value?.task.triggerTypeDistribution ?? {}
  const items = (Object.keys(TASK_TRIGGER_TYPE_META) as TaskTriggerType[])
    .map((k) => ({ name: TASK_TRIGGER_TYPE_META[k].label, value: s[k] ?? 0, color: tagColor(TASK_TRIGGER_TYPE_META[k].tagType) }))
    .filter((it) => it.value > 0)
  return pieOption(items)
})

async function loadOverview() {
  loading.value = true
  errorMessage.value = ''
  try {
    overview.value = await getWorkbenchOverview()
  } catch (error) {
    overview.value = null
    errorMessage.value = handle(error, { silent: true, fallback: '请稍后重试' }) ?? '请稍后重试'
  } finally {
    loading.value = false
  }
}

onMounted(loadOverview)
</script>

<style scoped>
.dashboard {
  padding: var(--sp-space-4);
}

.dashboard__alert {
  margin-bottom: var(--sp-space-4);
}

/* ============ 快捷操作 ============ */
.quick-bar {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--sp-space-4);
  margin-bottom: var(--sp-space-4);
}

.quick-item {
  display: flex;
  align-items: center;
  gap: var(--sp-space-3);
  padding: var(--sp-space-4);
  background: var(--sp-surface-raised);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-lg);
  text-align: left;
  cursor: pointer;
  transition: border-color 0.15s ease;
}

.quick-item:hover {
  border-color: var(--sp-border-strong);
}

.quick-item__icon {
  display: grid;
  width: 36px;
  height: 36px;
  place-items: center;
  flex-shrink: 0;
  font-size: 17px;
  color: var(--sp-text-muted);
  background: var(--sp-surface-subtle);
  border-radius: var(--sp-radius-md);
  transition: all 0.12s ease;
}

.quick-item:hover .quick-item__icon {
  background: var(--sp-brand-primary);
  color: var(--sp-text-on-primary);
}

.quick-item__body {
  flex: 1;
  min-width: 0;
}

.quick-item__title {
  font-size: var(--sp-font-size-sm);
  font-weight: 500;
  color: var(--sp-text-primary);
  line-height: 1.3;
}

.quick-item__hint {
  margin-top: 2px;
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
  line-height: 1.3;
}

/* ============ 面板 ============ */
.wb-panel {
  background: var(--sp-surface-raised);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-lg);
  padding: var(--sp-space-5);
  margin-bottom: var(--sp-space-4);
}

.wb-panel__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--sp-space-4);
  margin-bottom: var(--sp-space-4);
}

.wb-panel__title {
  font-size: var(--sp-font-size-md);
  font-weight: 600;
  color: var(--sp-text-primary);
  letter-spacing: -0.005em;
}

.wb-panel__subtitle {
  margin-top: 2px;
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
}

.wb-panel__checkstats {
  margin-bottom: var(--sp-space-4);
}

/* ============ KPI ============ */
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--sp-space-4);
  margin-bottom: var(--sp-space-4);
}

.kpi {
  display: flex;
  flex-direction: column;
  gap: var(--sp-space-3);
  padding: var(--sp-space-4) var(--sp-space-5);
  background: var(--sp-surface-subtle);
  border-radius: var(--sp-radius-md);
}

.kpi__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.kpi__label {
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-muted);
  font-weight: 500;
}

.kpi__chip {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  font-size: var(--sp-font-size-xs);
  font-weight: 500;
  border-radius: var(--sp-radius-sm);
  background: var(--sp-surface-subtle);
  color: var(--sp-text-secondary);
}

.kpi__chip--primary {
  background: var(--sp-primary-soft);
  color: var(--sp-brand-primary);
}

.kpi__chip--accent {
  background: var(--sp-accent-soft);
  color: var(--sp-accent-hover);
}

.kpi__chip--warning {
  background: var(--sp-warning-soft);
  color: var(--sp-warning-strong);
}

.kpi__chip--danger {
  background: var(--sp-danger-soft);
  color: var(--sp-danger-strong);
}

.kpi__chip--success {
  background: var(--sp-success-soft);
  color: var(--sp-success-strong);
}

.kpi__value {
  font-family: var(--sp-font-mono);
  font-size: var(--sp-font-size-3xl);
  font-weight: 600;
  line-height: 1;
  color: var(--sp-text-primary);
  letter-spacing: -0.02em;
  font-variant-numeric: tabular-nums;
}

.kpi__foot {
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
  letter-spacing: 0.02em;
}

/* ============ 图表区 ============ */
.chart-grid {
  display: grid;
  gap: var(--sp-space-4);
}

.chart-grid--4 {
  grid-template-columns: repeat(4, minmax(0, 1fr));
}

.chart-grid--3 {
  grid-template-columns: repeat(3, minmax(0, 1fr));
}

/* 主机面板第二行图表 (六项采集维度), 与第一行留出间距 */
.wb-panel__chart-row {
  margin-top: var(--sp-space-4);
}

.chart-card {
  min-width: 0;
  padding: var(--sp-space-3) var(--sp-space-4);
  background: var(--sp-surface);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-md);
}

.chart-card__title {
  font-size: var(--sp-font-size-xs);
  font-weight: 500;
  color: var(--sp-text-secondary);
  margin-bottom: var(--sp-space-2);
}

.chart-card__chart {
  width: 100%;
  height: 200px;
}

/* ============ systemd 服务纳管概要条 (V10) ============ */
.systemd-summary {
  display: flex;
  align-items: center;
  gap: var(--sp-space-3);
  margin-top: var(--sp-space-4);
  padding: 10px 14px;
  background: var(--sp-surface-raised);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-md);
}

.systemd-summary__tag {
  flex-shrink: 0;
}

.systemd-summary__text {
  flex: 1;
  min-width: 0;
  color: var(--sp-text-secondary);
  font-size: var(--sp-font-size-sm);
}

.systemd-summary__num {
  color: var(--sp-text-primary);
}

.systemd-summary__num--warn {
  color: #E6A23C;
}

/* ============ 响应式 ============ */
@media (max-width: 1280px) {
  .kpi-grid,
  .quick-bar {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .chart-grid--4,
  .chart-grid--3 {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 768px) {
  .dashboard {
    padding: var(--sp-space-3);
  }
  .kpi-grid,
  .quick-bar,
  .chart-grid--4,
  .chart-grid--3 {
    grid-template-columns: 1fr;
  }
}
</style>

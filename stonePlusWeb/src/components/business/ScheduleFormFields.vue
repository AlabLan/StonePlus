<template>
  <div class="schedule-fields">
    <!-- ============ Step 1: 名称 (创建向导) / 全量 (编辑页) ============ -->
    <template v-if="step === 0 || step === 1">
      <el-form-item
        label="调度名称"
        prop="name"
      >
        <el-input
          v-model="model.name"
          placeholder="如 每日凌晨检查 SSH"
          maxlength="64"
          show-word-limit
        />
      </el-form-item>
    </template>

    <!-- ============ Step 2: 目标范围 (创建向导) / 全量 (编辑页) ============ -->
    <template v-if="step === 0 || step === 2">
      <el-form-item
        label="目标范围"
        prop="targetMode"
      >
        <template #label>
          目标范围
          <el-button
            link
            type="primary"
            size="small"
            class="cron-help-btn"
            @click="targetHelpOpen = true"
          >
            帮助
          </el-button>
        </template>
        <el-radio-group v-model="model.targetMode">
          <el-radio-button
            v-for="mode in availableTargetModes"
            :key="mode"
            :value="mode"
          >
            {{ TARGET_MODE_LABELS[mode] }}
            <el-tooltip
              :content="TARGET_MODE_DEFINITIONS[mode]"
              placement="top"
              :show-after="200"
            >
              <el-icon
                class="mode-tip-icon"
                :size="14"
              >
                <QuestionFilled />
              </el-icon>
            </el-tooltip>
          </el-radio-button>
        </el-radio-group>
        <span
          class="muted"
          style="margin-top: 4px; display: block"
        >
          {{ modeExplanation }}
        </span>
      </el-form-item>

      <el-form-item
        v-if="model.targetMode === 'LABEL'"
        label="选择标签"
        prop="selectedLabelIds"
      >
        <el-select
          v-model="model.selectedLabelIds"
          multiple
          clearable
          placeholder="触发时命中任一标签的目标都会执行"
          style="width: 100%"
        >
          <el-option
            v-for="l in (isAccountOp ? accountLabelOptions : hostLabelOptions)"
            :key="l.id"
            :label="l.labelName"
            :value="l.id"
          />
        </el-select>
        <span
          class="muted"
          style="margin-top: 4px; display: block"
        >
          账号类作业用账号标签，主机采集用主机标签
        </span>
      </el-form-item>

      <el-form-item
        v-if="model.targetMode === 'EXPIRING_WITHIN'"
        label="过期窗口"
        prop="expireWithinDays"
      >
        <el-input-number
          v-model="model.expireWithinDays"
          :min="1"
          :max="365"
          :step="1"
          style="width: 160px"
        />
        <span
          class="muted"
          style="margin-left: 8px"
        >
          天内过期（含已过期）的账号，触发时按最近一次过期时间查询结果筛选
        </span>
      </el-form-item>

      <el-form-item
        v-if="model.targetMode === 'SPECIFY'"
        label="选择目标"
        prop="selectedIds"
      >
        <el-button
          type="primary"
          plain
          :icon="Plus"
          @click="pickerOpen = true"
        >
          {{
            model.selectedIds.length
              ? `已选 ${model.selectedIds.length} 个${isProcessOp ? '服务' : ''} — 点击修改`
              : '点击选择'
          }}
        </el-button>
        <span
          v-if="model.selectedIds.length"
          class="muted"
          style="margin-left: 8px"
        >
          <template v-if="isAccountOp">
            共 {{ model.selectedIds.length }} 个账号
          </template>
          <template v-else-if="isProcessOp">
            共 {{ model.selectedIds.length }} 个服务
          </template>
          <template v-else>
            共 {{ model.selectedIds.length }} 台主机
          </template>
        </span>
      </el-form-item>
    </template>

    <!-- ============ Step 3: 触发计划 (创建向导) / 全量 (编辑页) ============ -->
    <template v-if="step === 0 || step === 3">
      <el-form-item
        label="cron 表达式"
        prop="cronExpression"
      >
        <template #label>
          cron 表达式
          <el-button
            link
            type="primary"
            size="small"
            class="cron-help-btn"
            @click="cronHelpOpen = true"
          >
            帮助
          </el-button>
        </template>
        <el-input
          v-model="model.cronExpression"
          placeholder="秒 分 时 日 月 周 (6 字段格式)"
        />
        <div
          v-if="showTemplates"
          class="form-help"
        >
          <div>
            格式：<code>秒 分 时 日 月 周 [年]</code>（年可选）。指定时刻：
            <el-link
              v-for="tpl in CRON_TEMPLATES_AT"
              :key="tpl.value"
              type="primary"
              :underline="false"
              style="margin-left: 8px"
              @click="model.cronExpression = tpl.value"
            >
              {{ tpl.label }}
            </el-link>
          </div>
          <div style="margin-top: 4px">
            按间隔（每 X 时间触发一次）：
            <el-link
              v-for="tpl in CRON_TEMPLATES_EVERY"
              :key="tpl.value"
              type="primary"
              :underline="false"
              style="margin-left: 8px"
              @click="model.cronExpression = tpl.value"
            >
              {{ tpl.label }}
            </el-link>
          </div>
        </div>
        <div class="form-help-preview">
          <CronPreview
            :expression="model.cronExpression"
            :cron-timezone="model.timezone"
          />
        </div>
      </el-form-item>

      <el-form-item
        label="时区"
        prop="timezone"
      >
        <el-select
          v-model="model.timezone"
          style="width: 100%"
        >
          <el-option
            v-for="tz in TIMEZONES"
            :key="tz.value"
            :label="tz.label"
            :value="tz.value"
          />
        </el-select>
      </el-form-item>

      <el-form-item
        v-if="showEnabled"
        label="启用"
      >
        <el-switch
          v-model="model.enabled"
          active-text="立即启用"
          inactive-text="创建后停用"
          inline-prompt
        />
      </el-form-item>
    </template>

    <!-- SPECIFY 模式目标抽屉 (按 op 类型三选) -->
    <AccountMultiSelectDrawer
      v-if="isAccountOp"
      v-model="pickerOpen"
      v-model:selected-ids="model.selectedIds"
    />
    <ProcessMultiSelectDrawer
      v-else-if="isProcessOp"
      v-model="pickerOpen"
      v-model:selected-ids="model.selectedIds"
    />
    <HostMultiSelectDrawer
      v-else
      v-model="pickerOpen"
      v-model:selected-ids="model.selectedIds"
    />

    <!-- 目标范围帮助对话框 -->
    <el-dialog
      v-model="targetHelpOpen"
      title="目标范围怎么选"
      width="760px"
      append-to-body
    >
      <div class="cron-help">
        <div class="cron-help__sec">
          <h4 class="cron-help__sec-title">
            1. 五种目标模式
          </h4>
          <el-table
            :data="TARGET_MODE_ROWS"
            size="small"
            border
          >
            <el-table-column
              prop="mode"
              label="模式"
              width="90"
            />
            <el-table-column
              prop="meaning"
              label="含义"
            />
          </el-table>
        </div>

        <div class="cron-help__sec">
          <h4 class="cron-help__sec-title">
            2. 「全量」对不同作业的含义
          </h4>
          <el-table
            :data="ALL_SEMANTICS_ROWS"
            size="small"
            border
          >
            <el-table-column
              prop="category"
              label="作业类别"
              width="100"
            />
            <el-table-column
              prop="meaning"
              label="触发时执行范围"
            />
          </el-table>
        </div>

        <div class="cron-help__sec">
          <h4 class="cron-help__sec-title">
            3. 作业 × 模式支持矩阵
          </h4>
          <el-table
            :data="modeMatrixRows"
            size="small"
            border
          >
            <el-table-column
              prop="category"
              label="类别"
              width="80"
            />
            <el-table-column
              prop="label"
              label="作业"
              width="180"
            >
              <template #default="{ row }">
                <span :class="{ 'mode-matrix__current': row.value === currentOpName }">
                  {{ row.label }}
                </span>
              </template>
            </el-table-column>
            <el-table-column
              label="全量"
              width="70"
              align="center"
            >
              <template #default="{ row }">
                {{ row.modes.ALL ? '✓' : '—' }}
              </template>
            </el-table-column>
            <el-table-column
              label="指定"
              width="70"
              align="center"
            >
              <template #default="{ row }">
                {{ row.modes.SPECIFY ? '✓' : '—' }}
              </template>
            </el-table-column>
            <el-table-column
              label="按标签"
              width="70"
              align="center"
            >
              <template #default="{ row }">
                {{ row.modes.LABEL ? '✓' : '—' }}
              </template>
            </el-table-column>
            <el-table-column
              label="临期账号"
              width="80"
              align="center"
            >
              <template #default="{ row }">
                {{ row.modes.EXPIRING_WITHIN ? '✓' : '—' }}
              </template>
            </el-table-column>
            <el-table-column
              label="服务引用账号"
              width="95"
              align="center"
            >
              <template #default="{ row }">
                {{ row.modes.SERVICE_REFERENCED ? '✓' : '—' }}
              </template>
            </el-table-column>
          </el-table>
          <p class="cron-help__p">
            当前作业 <strong>{{ selectedOpLabel }}</strong> 会高亮；未列出的模式不可选（与后端校验一致，选了也会被拒绝）。
          </p>
        </div>
      </div>
      <template #footer>
        <el-button @click="targetHelpOpen = false">
          知道了
        </el-button>
      </template>
    </el-dialog>

    <!-- cron 帮助对话框 -->
    <el-dialog
      v-model="cronHelpOpen"
      title="cron 表达式怎么写"
      width="760px"
      append-to-body
    >
      <div class="cron-help">
        <div class="cron-help__sec">
          <h4 class="cron-help__sec-title">
            1. 六段格式
          </h4>
          <p class="cron-help__p">
            cron 表达式由空格分隔的 <strong>6 段</strong> 组成（第 7 段年可选）：
          </p>
          <pre class="cron-help__code">秒  分  时  日  月  周
0   30  2   *   *   ?     →  每天 02:30:00</pre>
          <ul class="cron-help__list">
            <li><code>*</code> 任意值（该字段不限制）</li>
            <li><code>?</code> 只用于「日 / 周」，表示不指定 — 两个字段必须一个填 <code>*</code>、一个填 <code>?</code></li>
            <li><code>a-b</code> 范围，<code>a,b,c</code> 枚举，<code>*/n</code> 每 n 个单位</li>
          </ul>
        </div>

        <div class="cron-help__sec">
          <h4 class="cron-help__sec-title">
            2. 字段允许值
          </h4>
          <el-table
            :data="CRON_FIELDS"
            size="small"
            border
          >
            <el-table-column
              prop="field"
              label="字段"
              width="70"
            />
            <el-table-column
              prop="range"
              label="允许值"
              width="180"
            />
            <el-table-column
              prop="note"
              label="说明"
            />
          </el-table>
        </div>

        <div class="cron-help__sec">
          <h4 class="cron-help__sec-title">
            3. 常见示例
          </h4>
          <el-table
            :data="CRON_EXAMPLES"
            size="small"
            border
          >
            <el-table-column
              prop="cron"
              label="表达式"
              width="160"
            />
            <el-table-column
              prop="meaning"
              label="含义"
            />
          </el-table>
        </div>

        <div class="cron-help__sec">
          <h4 class="cron-help__sec-title">
            4. 预览与时区
          </h4>
          <p class="cron-help__p">
            输入框下方会实时显示按所选时区换算的<strong>未来 5 次触发时间</strong>；
            表达式的「几点几分」以所选时区解释 — 改时区前先确认目标主机所在时区。
          </p>
        </div>
      </div>
      <template #footer>
        <el-button @click="cronHelpOpen = false">
          知道了
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * 定时调度「目标 + cron」共享表单字段 — 创建页 / 编辑页复用, 避免两套实现漂移.
 *
 * <p>职责: 目标范围单选 (ALL/SPECIFY/LABEL/EXPIRING_WITHIN/SERVICE_REFERENCED) + 目标选择抽屉
 * (账号/服务/主机按 op 三选) + cron 表达式预览 + 时区 + 表单校验 + cron 帮助.
 * 作业类型 (opName) 由父组件渲染 — 创建页可选下拉, 编辑页锁定展示.
 *
 * <p>表单对象用 {@code v-model} 双向绑定 (Vue 3.5 defineModel), 字段变更直接同步父组件;
 * 校验通过 {@code expose().validate()} 由父组件在提交前调用.
 *
 * <h2>差异控制 (props)</h2>
 * <ul>
 *   <li>{@code step} — 创建向导分步渲染: 1=名称 / 2=目标范围 / 3=cron+时区+启用; 0 (默认)=全部 (编辑页)</li>
 *   <li>{@code showTemplates} — cron 快捷模板 (创建页 true)</li>
 *   <li>{@code showEnabled} — 启用开关 (创建页 true, 编辑页不显示)</li>
 *   <li>{@code opName} — 决定抽屉类型 (账号/服务/主机) + LABEL 可见性 + 临期/服务引用模式</li>
 * </ul>
 */
import { computed, ref } from 'vue'
import { Plus, QuestionFilled } from '@element-plus/icons-vue'
import type { FormRules } from 'element-plus'
import CronPreview from '@/components/common/CronPreview.vue'
import AccountMultiSelectDrawer from '@/components/business/AccountMultiSelectDrawer.vue'
import HostMultiSelectDrawer from '@/components/business/HostMultiSelectDrawer.vue'
import ProcessMultiSelectDrawer from '@/components/business/ProcessMultiSelectDrawer.vue'
import { TIMEZONES } from '@/constants/timezones'
import { useAccountLabelOptions, useHostLabelOptions } from '@/composables/useOptions'
import {
  formatOperationName,
  getOperationMeta,
  OPERATION_GROUPS,
  TARGET_MODE_DEFINITIONS,
  type OperationMeta,
  type TargetMode
} from '@/utils/operationLabel'

export interface ScheduleFormModel {
  name: string
  /** 作业类型 — 创建页表单字段 (编辑页锁定, 不随表单提交) */
  opName?: string
  targetMode: 'ALL' | 'SPECIFY' | 'LABEL' | 'EXPIRING_WITHIN' | 'SERVICE_REFERENCED'
  selectedIds: string[]
  selectedLabelIds: string[]
  expireWithinDays: number
  cronExpression: string
  timezone: string
  enabled?: boolean
}

const props = withDefaults(
  defineProps<{
    /** 作业类型 — 决定抽屉类型 (账号/服务/主机) + LABEL 可见性 + 临期/服务引用模式 */
    opName: string
    /** 创建向导分步渲染: 0=全部(编辑页), 1=名称, 2=目标范围, 3=cron+时区+启用 */
    step?: 0 | 1 | 2 | 3
    /** 创建页显示 cron 快捷模板 */
    showTemplates?: boolean
    /** 创建页显示启用开关 */
    showEnabled?: boolean
  }>(),
  { step: 0, showTemplates: false, showEnabled: false }
)

/** 双向绑定表单对象 (父组件 v-model 传 reactive 对象) */
const model = defineModel<ScheduleFormModel>({ required: true })

const pickerOpen = ref(false)
const cronHelpOpen = ref(false)
const targetHelpOpen = ref(false)

/** 目标模式 → 展示名（radio 按钮） */
const TARGET_MODE_LABELS: Record<TargetMode, string> = {
  ALL: '全量',
  SPECIFY: '指定',
  LABEL: '按标签',
  EXPIRING_WITHIN: '临期账号',
  SERVICE_REFERENCED: '服务引用账号'
}

/** 目标范围帮助 — 模式定义表 */
const TARGET_MODE_ROWS: { mode: string; meaning: string }[] = [
  { mode: '全量', meaning: '触发时对这类作业的「全部」目标执行。具体范围随作业类型变化（见下表）' },
  { mode: '指定', meaning: '创建时手动勾选一批目标（账号 / 主机 / 服务），触发时只对选中的执行' },
  { mode: '按标签', meaning: '按标签筛选目标，触发时命中任一标签都会执行；若标签下没有任何目标，本次触发会跳过（任务状态 SKIPPED）' },
  { mode: '临期账号', meaning: '仅「SSH账号密码延期」可用。按最近一次过期时间查询结果，筛选 N 天内过期（含已过期）的账号自动延期' },
  { mode: '服务引用账号', meaning: '仅「SSH账号登录校验」可用。触发时实时重算当前被通用服务引用的账号（含已禁用主机下的账号），专跑 SSH 登录校验；非固定名单' }
]

/** 目标范围帮助 — 各类别 ALL 语义表 */
const ALL_SEMANTICS_ROWS: { category: string; meaning: string }[] = [
  { category: '账号类', meaning: '全部可检查的 SSH 账号（排除已禁用主机的账号）' },
  { category: '主机类', meaning: '需要采集的主机（未采集 / 采集失败，排除已禁用）' },
  { category: '服务类', meaning: '全部运行中（ACTIVE）的纳管服务' }
]

const currentOpName = computed(() => props.opName)
const selectedOpLabel = computed(() => formatOperationName(props.opName))

/** 当前作业元数据 — 目标模式 / 语义说明的数据源 */
const opMeta = computed<OperationMeta | undefined>(() => getOperationMeta(props.opName))

/** 当前作业可用的目标模式（与后端 validateTargetFilter 契约一致）；未登记元数据时保守给 ALL/SPECIFY */
const availableTargetModes = computed<TargetMode[]>(
  () => opMeta.value?.targetModes ?? ['ALL', 'SPECIFY']
)

/** 当前选中的目标模式语义说明（radio 组下方动态文案） */
const modeExplanation = computed(() => {
  const mode = model.value.targetMode
  if (mode === 'ALL') {
    return opMeta.value?.allSemantics ?? '全部目标'
  }
  return TARGET_MODE_DEFINITIONS[mode]
})

/** 目标范围帮助 — 作业 × 模式支持矩阵行（预计算布尔映射，模板直接访问） */
const modeMatrixRows = computed(() =>
  OPERATION_GROUPS.flatMap((group) =>
    group.ops.map((op) => ({
      category: group.label.replace('类', ''),
      value: op.value,
      label: op.label,
      modes: {
        ALL: op.targetModes.includes('ALL'),
        SPECIFY: op.targetModes.includes('SPECIFY'),
        LABEL: op.targetModes.includes('LABEL'),
        EXPIRING_WITHIN: op.targetModes.includes('EXPIRING_WITHIN'),
        SERVICE_REFERENCED: op.targetModes.includes('SERVICE_REFERENCED')
      } as Record<TargetMode, boolean>
    }))
  )
)

/** cron 快捷模板 — 指定时刻型（具体时刻，5 段常见用法） */
const CRON_TEMPLATES_AT = [
  { value: '0 0 0 * * ?', label: '每天 0 点' },
  { value: '0 0 2 * * ?', label: '每天 2 点' },
  { value: '0 0 */6 * * ?', label: '每 6 小时' },
  { value: '0 0 8 * * ?', label: '每天 8 点' },
  { value: '0 0 9 ? * MON', label: '每周一 9 点' }
] as const

/**
 * cron 快捷模板 — 间隔型（每 X 时间触发一次，cron 步进语法）
 *
 * <ul>
 *   <li>步进语法: cron 各字段写「起始/步长」(例 {@code 0/30}), 表示从起始开始每步长触发一次 (秒字段 {@code 0/30} → 0、30 秒)</li>
 *   <li>「日」字段也支持步进;「周」字段 Quartz 不支持步进, 必须指定具体星期几</li>
 *   <li>「每 1 周」选周一 0 点代表 (周日 {@code 1} = 周一 {@code 2}); 严格 7 天间隔也可写 {@code 0 0 0 1/7 * ?}</li>
 * </ul>
 */
const CRON_TEMPLATES_EVERY = [
  { value: '0/30 * * * * ?', label: '每 30 秒' },
  { value: '0 0/3 * * * ?', label: '每 3 分钟' },
  { value: '0 0/30 * * * ?', label: '每半小时' },
  { value: '0 0 0 */1 * ?', label: '每 1 天' },
  { value: '0 0 0 ? * 2', label: '每 1 周（周一 0 点）' }
] as const

/** cron 帮助 — 字段允许值表 */
const CRON_FIELDS: { field: string; range: string; note: string }[] = [
  { field: '秒', range: '0-59', note: '整数秒' },
  { field: '分', range: '0-59', note: '整数分' },
  { field: '时', range: '0-23', note: '24 小时制' },
  { field: '日', range: '1-31', note: '与「周」互斥: 一个用 ? 一个用 *' },
  { field: '月', range: '1-12 或 JAN-DEC', note: '英文缩写不区分大小写' },
  { field: '周', range: '1-7 或 SUN-SAT', note: '1=周日; 与「日」互斥' }
]

/** cron 帮助 — 常见示例表 */
const CRON_EXAMPLES: { cron: string; meaning: string }[] = [
  { cron: '0 0 2 * * ?', meaning: '每天 02:00' },
  { cron: '0 */30 * * * ?', meaning: '每 30 分钟' },
  { cron: '0 0 8,20 * * ?', meaning: '每天 08:00 和 20:00' },
  { cron: '0 0 9 ? * MON-FRI', meaning: '工作日每天 09:00' },
  { cron: '0 0 3 1 * ?', meaning: '每月 1 日 03:00' }
]

/**
 * 账号/主机标签全量下拉 (LABEL 模式按 op 类型取对应标签体系) — OPTIONS 通道投影
 * (SPEC_OPTION_CHANNEL §5.2: labelName←item.label / color←attrs.color)
 */
const { items: accountLabelItems } = useAccountLabelOptions()
const accountLabelOptions = computed(() =>
  accountLabelItems.value.map((l) => ({ id: l.id, labelName: l.label, color: l.attrs.color ?? undefined }))
)
const { items: hostLabelItems } = useHostLabelOptions()
const hostLabelOptions = computed(() =>
  hostLabelItems.value.map((l) => ({ id: l.id, labelName: l.label, color: l.attrs.color ?? undefined }))
)

/** 账号类 op 走账号多选; collectHostInfo 走主机多选; 进程类 op (探活/扩展采集/重启) 走服务多选 */
const isAccountOp = computed(() => {
  const op = props.opName
  return op === 'checkSsh' || op === 'getExpireTime' || op === 'resetExpiry'
})

/**
 * 进程纳管 op (processHealthCheck / processDetailCollect / processRestart) —
 * 目标 = 服务记录, 走服务多选 (漏登记会把 SPECIFY 抽屉错开成主机多选)
 */
const isProcessOp = computed(
  () =>
    props.opName === 'processHealthCheck'
    || props.opName === 'processDetailCollect'
    || props.opName === 'processRestart'
)

/** 校验规则 — 与后端 validateTargetFilter 契约对齐 (LABEL/EXPIRING 合法性) */
const rules: FormRules = {
  name: [
    { required: true, message: '名称必填', trigger: 'blur' },
    { max: 64, message: '名称不超过 64 字符', trigger: 'blur' }
  ],
  targetMode: [{ required: true, message: '请选择目标范围', trigger: 'change' }],
  selectedIds: [
    {
      validator(_rule, _value, cb) {
        // ALL / LABEL / EXPIRING_WITHIN / SERVICE_REFERENCED 不依赖选择目标
        if (model.value.targetMode !== 'SPECIFY') return cb()
        if (!model.value.selectedIds.length) {
          return cb(new Error('请至少选择一个目标'))
        }
        cb()
      },
      trigger: 'change'
    }
  ],
  selectedLabelIds: [
    {
      validator(_rule, _value, cb) {
        if (model.value.targetMode !== 'LABEL') return cb()
        if (!model.value.selectedLabelIds.length) {
          return cb(new Error('请至少选择一个标签'))
        }
        cb()
      },
      trigger: 'change'
    }
  ],
  expireWithinDays: [
    {
      validator(_rule, _value, cb) {
        if (model.value.targetMode !== 'EXPIRING_WITHIN') return cb()
        if (!model.value.expireWithinDays || model.value.expireWithinDays < 1 || model.value.expireWithinDays > 365) {
          return cb(new Error('窗口天数必须在 1-365 之间'))
        }
        cb()
      },
      trigger: 'change'
    }
  ],
  cronExpression: [
    { required: true, message: 'cron 表达式必填', trigger: 'blur' },
    // 简单格式校验 (6 段或 7 段空格分隔), 真实合法性由后端 CronExpression.isValidExpression 兜底
    {
      pattern: /^\S+\s+\S+\s+\S+\s+\S+\s+\S+\s+\S+(\s+\S+)?$/,
      message: 'cron 格式应为 6 或 7 段空格分隔',
      trigger: 'blur'
    }
  ],
  timezone: [{ required: true, message: '请选择时区', trigger: 'change' }]
}

// 标签下拉由 useOptions composable 自动拉取; 标签加载失败仅影响 LABEL 模式下拉, 不阻塞表单

defineExpose({ rules })
</script>

<style scoped>
.form-help {
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
  margin-top: 4px;
}

.form-help code {
  font-family: var(--sp-font-mono, 'SFMono-Regular', Menlo, monospace);
  font-size: var(--sp-font-size-xs);
  background: var(--sp-bg-soft);
  padding: 1px 4px;
  border-radius: 2px;
}

.form-help-preview {
  margin-top: 8px;
}

.muted {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-xs);
}

.cron-help-btn {
  margin-left: 4px;
}

/* 目标模式 radio 上的说明图标（悬停看定义） */
.mode-tip-icon {
  margin-left: 4px;
  vertical-align: -2px;
  cursor: help;
}

/* 目标范围帮助矩阵 — 当前作业高亮 */
.mode-matrix__current {
  font-weight: 600;
  color: var(--el-color-primary);
}

.cron-help__sec {
  margin-bottom: var(--sp-space-4);
}

.cron-help__sec:last-child {
  margin-bottom: 0;
}

.cron-help__sec-title {
  margin: 0 0 8px;
  font-size: 14px;
  font-weight: 600;
  color: var(--sp-text-primary);
}

.cron-help__p {
  margin: 0 0 8px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--sp-text-secondary);
}

.cron-help__code {
  margin: 0 0 10px;
  padding: 10px 12px;
  background: var(--sp-bg-soft);
  border-radius: var(--sp-radius-sm);
  font-family: var(--sp-font-mono, 'SFMono-Regular', Menlo, monospace);
  font-size: 12px;
  line-height: 1.6;
  color: var(--sp-text-primary);
  overflow-x: auto;
}

.cron-help__list {
  margin: 0;
  padding-left: 18px;
  font-size: 13px;
  line-height: 1.8;
  color: var(--sp-text-secondary);
}

.cron-help__list code {
  font-family: var(--sp-font-mono, 'SFMono-Regular', Menlo, monospace);
  font-size: 12px;
  background: var(--sp-bg-soft);
  padding: 1px 4px;
  border-radius: 2px;
}
</style>

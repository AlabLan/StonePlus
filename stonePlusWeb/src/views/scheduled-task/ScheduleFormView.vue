<template>
  <PageHeader
    title="新建定时调度"
    subtitle="分步引导 — 先定做什么，再选对谁做，最后配置何时触发"
  >
    <template #actions>
      <el-button @click="$router.back()">
        返回
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <el-card
      shadow="never"
      class="form-card"
    >
      <el-steps
        :active="activeStep"
        finish-status="success"
        align-center
        class="create-steps"
      >
        <el-step title="基础信息" />
        <el-step title="目标范围" />
        <el-step title="触发计划" />
      </el-steps>

      <el-form
        ref="formRef"
        :model="form"
        :rules="formRules"
        label-width="120px"
        class="create-form"
      >
        <!-- ============ Step 1: 基础信息 ============ -->
        <template v-if="activeStep === 0">
          <div class="step-intro">
            给这次定时作业起个名字，并选择要执行的作业类型。作业类型决定目标范围是账号、主机还是服务。
          </div>
          <el-form-item
            label="作业类型"
            prop="opName"
          >
            <el-select
              v-model="form.opName"
              placeholder="选择要定时执行的作业"
              style="width: 100%"
              @change="onOpChange"
            >
              <el-option-group
                v-for="group in opGroups"
                :key="group.key"
                :label="group.description ? `${group.label} · ${group.description}` : group.label"
              >
                <el-option
                  v-for="op in group.ops"
                  :key="op.value"
                  :label="op.label"
                  :value="op.value"
                >
                  <div class="op-option">
                    <span class="op-option__label">{{ op.label }}</span>
                    <span class="op-option__desc">{{ op.description }}</span>
                  </div>
                </el-option>
              </el-option-group>
            </el-select>
            <span
              v-if="selectedOpMeta"
              class="muted"
              style="margin-top: 4px; display: block"
            >
              {{ selectedOpMeta.description }}
            </span>
          </el-form-item>

          <ScheduleFormFields
            ref="fieldsRef"
            v-model="form"
            :op-name="form.opName ?? ''"
            :step="1"
          />
        </template>

        <!-- ============ Step 2: 目标范围 ============ -->
        <template v-else-if="activeStep === 1">
          <div class="step-intro">
            选择作业作用在哪些目标上：全部、指定一批、按标签筛选、临期账号（仅延期作业），或服务引用账号（仅 SSH 登录校验）。
          </div>
          <ScheduleFormFields
            ref="fieldsRef"
            v-model="form"
            :op-name="form.opName ?? ''"
            :step="2"
          />
        </template>

        <!-- ============ Step 3: 触发计划 ============ -->
        <template v-else>
          <div class="step-intro">
            配置 cron 表达式决定什么时候触发。可以点模板快速填充，输入框下方会实时预览未来 5 次触发时间。
          </div>
          <ScheduleFormFields
            ref="fieldsRef"
            v-model="form"
            :op-name="form.opName ?? ''"
            :step="3"
            show-templates
            show-enabled
          />
        </template>
      </el-form>

      <div class="form-actions">
        <el-button
          v-if="activeStep > 0"
          @click="prevStep"
        >
          上一步
        </el-button>
        <el-button
          v-if="activeStep < 2"
          type="primary"
          @click="nextStep"
        >
          下一步
        </el-button>
        <el-button
          v-else
          type="primary"
          :loading="submitting"
          @click="onSubmit"
        >
          创建
        </el-button>
      </div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { type FormInstance, type FormRules, ElMessage } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import ScheduleFormFields, { type ScheduleFormModel } from '@/components/business/ScheduleFormFields.vue'
import { createSchedule, listScheduleOperations, type TargetFilter } from '@/api/schedule'
import { DEFAULT_TIMEZONE } from '@/constants/timezones'
import { useErrorHandler } from '@/composables/useErrorHandler'
import {
  formatOperationName,
  getOperationMeta,
  OPERATION_GROUPS,
  type OperationGroup,
  type OperationMeta
} from '@/utils/operationLabel'

const router = useRouter()
const { handle } = useErrorHandler()
const submitting = ref(false)
const formRef = ref<FormInstance>()
/** 共享字段组件 — 提供校验规则 (opName 必填在创建页补) */
const fieldsRef = ref<InstanceType<typeof ScheduleFormFields>>()
const operations = ref<string[]>([])
/** 当前向导步骤 (0 起) */
const activeStep = ref(0)

type TargetMode = 'ALL' | 'SPECIFY' | 'LABEL' | 'EXPIRING_WITHIN' | 'SERVICE_REFERENCED'

const form = reactive<ScheduleFormModel>({
  name: '',
  opName: '',
  targetMode: 'ALL' as TargetMode,
  selectedIds: [],
  selectedLabelIds: [],
  expireWithinDays: 7,
  cronExpression: '0 0 2 * * ?',
  timezone: DEFAULT_TIMEZONE,
  enabled: true
})

/**
 * 作业类型分组（账号类 → 主机类 → 服务类）。
 * 以后端返回的可调度列表过滤元数据分组，顺序由元数据决定（后端 Set.of 无序）；
 * 未登记元数据的 op（未来新增）兜底进「其他」分组，不丢失。
 */
const opGroups = computed<OperationGroup[]>(() => {
  const known = OPERATION_GROUPS.map((group) => ({
    ...group,
    ops: group.ops.filter((op) => operations.value.includes(op.value))
  })).filter((group) => group.ops.length > 0)
  const unknown = operations.value.filter((name) => !getOperationMeta(name))
  if (unknown.length > 0) {
    known.push({
      key: 'other',
      label: '其他',
      description: '',
      ops: unknown.map((name) => ({
        value: name,
        label: formatOperationName(name),
        description: '',
        targetModes: ['ALL', 'SPECIFY'],
        allSemantics: ''
      }))
    })
  }
  return known
})

/** 当前选中作业的元数据（下拉下方描述） */
const selectedOpMeta = computed<OperationMeta | undefined>(() => getOperationMeta(form.opName))

/** 切换作业类型时重置目标 (目标语义随类型变化) */
function onOpChange() {
  form.targetMode = 'ALL'
  form.selectedIds = []
  form.selectedLabelIds = []
}

/** 共享字段校验 + 创建页独有的 opName 必填 */
const formRules = computed<FormRules>(() => ({
  opName: [{ required: true, message: '请选择作业类型', trigger: 'change' }],
  ...(fieldsRef.value?.rules ?? {})
}))

/** 每步需要校验的字段 (element-plus validateField) */
const STEP_FIELDS: Record<number, string[]> = {
  0: ['name', 'opName'],
  1: ['targetMode', 'selectedIds', 'selectedLabelIds', 'expireWithinDays'],
  2: ['cronExpression', 'timezone']
}

async function nextStep() {
  const fields = STEP_FIELDS[activeStep.value] ?? []
  if (fields.length > 0) {
    try {
      await formRef.value?.validateField(fields)
    } catch {
      return
    }
  }
  activeStep.value += 1
}

function prevStep() {
  if (activeStep.value > 0) activeStep.value -= 1
}

function buildTargetFilter(): TargetFilter {
  if (form.targetMode === 'ALL') {
    return { mode: 'ALL', ids: null }
  }
  if (form.targetMode === 'EXPIRING_WITHIN') {
    return { mode: 'EXPIRING_WITHIN', ids: null, expireWithinDays: form.expireWithinDays }
  }
  if (form.targetMode === 'SERVICE_REFERENCED') {
    // 动态目标模式，触发时实时重算；无需 ids / 额外字段
    return { mode: 'SERVICE_REFERENCED', ids: null }
  }
  if (form.targetMode === 'LABEL') {
    return { mode: 'LABEL', ids: null, labelIds: [...form.selectedLabelIds] }
  }
  return { mode: 'SPECIFY', ids: [...form.selectedIds] }
}

async function onSubmit() {
  if (!formRef.value) return
  try {
    await formRef.value.validate()
  } catch {
    return
  }
  submitting.value = true
  try {
    const created = await createSchedule({
      name: form.name.trim(),
      opName: form.opName ?? '',
      targetFilter: buildTargetFilter(),
      cronExpression: form.cronExpression.trim(),
      timezone: form.timezone,
      enabled: form.enabled
    })
    ElMessage.success(`已创建调度 ${created.name}`)
    router.push(`/scheduled-tasks/${created.id}`)
  } catch (e) {
    handle(e)
  } finally {
    submitting.value = false
  }
}

onMounted(async () => {
  try {
    operations.value = await listScheduleOperations()
  } catch (e) {
    handle(e)
  }
})
</script>

<style scoped>
.form-card {
  max-width: 720px;
}

.create-steps {
  margin-bottom: var(--sp-space-5);
}

.step-intro {
  margin-bottom: var(--sp-space-4);
  padding: 10px 14px;
  background: var(--sp-bg-soft);
  border-radius: var(--sp-radius-sm);
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-secondary);
  line-height: 1.6;
}

.form-actions {
  display: flex;
  justify-content: flex-end;
  gap: var(--sp-space-2);
  margin-top: var(--sp-space-4);
}

.muted {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-xs);
}

/* 作业类型下拉：两行选项（名称 + 描述小字） */
.op-option {
  display: flex;
  flex-direction: column;
  line-height: 1.4;
  padding: 2px 0;
}

.op-option__label {
  font-size: 13px;
  color: var(--sp-text-primary);
}

.op-option__desc {
  font-size: 12px;
  color: var(--sp-text-muted);
}
</style>

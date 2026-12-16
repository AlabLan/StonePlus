<template>
  <PageHeader
    title="纳管 systemd 服务"
    subtitle="分步引导 — 选择归属主机与账号、纳管远端已有 unit 或先录入后安装、绑定标签"
  />

  <div class="page-body">
    <el-card
      shadow="never"
      class="create-card"
    >
      <el-steps
        :active="activeStep"
        finish-status="success"
        align-center
        class="create-steps"
      >
        <el-step title="归属" />
        <el-step title="服务来源" />
        <el-step title="标签" />
      </el-steps>

      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        label-width="110px"
        class="create-form"
      >
        <!-- ============ Step 1: 归属 ============ -->
        <template v-if="activeStep === 0">
          <div class="step-intro">
            服务跑在哪台主机、用哪个 SSH 账号执行查询与变更——查询 systemd 服务状态无需特权账号，
            但启停重启需要 ROOT / Sudo 账号。归属信息必填。
          </div>
          <el-form-item
            label="部署主机"
            prop="hostId"
          >
            <el-select
              v-model="form.hostId"
              filterable
              placeholder="选择部署主机"
              style="width: 100%"
              @change="onHostChange"
            >
              <el-option
                v-for="h in hosts"
                :key="h.id"
                :value="h.id"
                :label="`${h.ip} (${h.hostname || '未采集'})`"
              />
            </el-select>
          </el-form-item>

          <el-form-item
            label="执行账号"
            prop="accountId"
          >
            <el-select
              v-model="form.accountId"
              filterable
              placeholder="选择 SSH 执行账号"
              style="width: 100%"
              :disabled="!form.hostId"
            >
              <el-option
                v-for="a in accounts"
                :key="a.id"
                :value="a.id as string"
                :label="`${a.username} (${a.accountType})`"
              >
                <span class="option-label">
                  {{ a.username }}
                  <el-tag
                    size="small"
                    :type="a.accountType === 'NORMAL' ? 'info' : 'primary'"
                  >
                    {{ a.accountType }}
                  </el-tag>
                </span>
              </el-option>
            </el-select>
            <div class="form-tip">
              探测（探活 / unit 发现）任意账号可用；启动 / 停止 / 重启需 ROOT / Sudo 账号，普通账号提交时会提示无权限。
            </div>
          </el-form-item>
        </template>

        <!-- ============ Step 2: 服务来源 (入口模式) ============ -->
        <template v-if="activeStep === 1">
          <div class="step-intro">
            服务从哪来？两种入口，选一个即可：
          </div>

          <el-form-item label="入口模式">
            <div class="entry-cards">
              <div
                class="entry-card"
                :class="{ 'is-active': form.entryMode === SYSTEMD_ENTRY_MODE.EXISTING }"
                role="radio"
                tabindex="0"
                @click="switchEntryMode(SYSTEMD_ENTRY_MODE.EXISTING)"
                @keyup.enter="switchEntryMode(SYSTEMD_ENTRY_MODE.EXISTING)"
              >
                <div class="entry-card__head">
                  <span class="entry-card__title">纳管远端已有服务</span>
                  <el-icon
                    v-if="form.entryMode === SYSTEMD_ENTRY_MODE.EXISTING"
                    class="entry-card__check"
                  >
                    <CircleCheckFilled />
                  </el-icon>
                </div>
                <div class="entry-card__desc">
                  从远端主机枚举出的 service unit 里选一个纳入管理，纳管后立即查询真实状态（运行中 / 已停止 / 失败）。
                </div>
              </div>
              <div
                class="entry-card"
                :class="{ 'is-active': form.entryMode === SYSTEMD_ENTRY_MODE.TO_INSTALL }"
                role="radio"
                tabindex="0"
                @click="switchEntryMode(SYSTEMD_ENTRY_MODE.TO_INSTALL)"
                @keyup.enter="switchEntryMode(SYSTEMD_ENTRY_MODE.TO_INSTALL)"
              >
                <div class="entry-card__head">
                  <span class="entry-card__title">先录入后安装</span>
                  <el-icon
                    v-if="form.entryMode === SYSTEMD_ENTRY_MODE.TO_INSTALL"
                    class="entry-card__check"
                  >
                    <CircleCheckFilled />
                  </el-icon>
                </div>
                <div class="entry-card__desc">
                  手填 unit 名先录入，服务尚未安装时状态为「未探测」，只能刷新状态；
                  等你在主机上装好后刷新即转真实状态。
                </div>
              </div>
            </div>
          </el-form-item>

          <!-- EXISTING: 远端 unit 候选 -->
          <template v-if="form.entryMode === SYSTEMD_ENTRY_MODE.EXISTING">
            <el-form-item
              label="发现服务"
              prop="unitName"
            >
              <div class="discover-bar">
                <el-button
                  type="primary"
                  :icon="Search"
                  :loading="discovering"
                  @click="doDiscover"
                >
                  发现远端服务
                </el-button>
                <span
                  v-if="discoveredAt"
                  class="discover-tip"
                >
                  已发现 {{ units.length }} 个 unit，点击右侧单选
                </span>
              </div>
              <template v-if="units.length">
                <el-input
                  v-model="unitKeyword"
                  placeholder="筛选 unit 名 / 描述"
                  clearable
                  class="unit-filter"
                />
                <div class="unit-table-wrap">
                  <el-table
                    :data="filteredUnits"
                    size="small"
                    max-height="320"
                    highlight-current-row
                    @current-change="(row: SystemdUnitEntry | null) => onPickUnit(row)"
                  >
                    <el-table-column
                      width="40"
                    >
                      <template #default="{ row }">
                        <el-radio
                          :model-value="form.unitName"
                          :value="row.unitName"
                          @click.prevent.stop
                        >
                          <span />
                        </el-radio>
                      </template>
                    </el-table-column>
                    <el-table-column
                      prop="unitName"
                      label="unit 名"
                      min-width="170"
                      show-overflow-tooltip
                    />
                    <el-table-column
                      label="运行状态"
                      width="120"
                    >
                      <template #default="{ row }">
                        <el-tag
                          size="small"
                          :type="activeStateTagType(row.activeState)"
                        >
                          {{ row.activeState ?? '未加载' }}
                        </el-tag>
                      </template>
                    </el-table-column>
                    <el-table-column
                      label="自启"
                      width="80"
                    >
                      <template #default="{ row }">
                        <span v-if="row.unitFileState">{{ row.unitFileState }}</span>
                        <span
                          v-else
                          class="muted"
                        >-</span>
                      </template>
                    </el-table-column>
                    <el-table-column
                      prop="description"
                      label="描述"
                      min-width="180"
                      show-overflow-tooltip
                    >
                      <template #default="{ row }">
                        <span v-if="row.description">{{ row.description }}</span>
                        <span
                          v-else
                          class="muted"
                        >-</span>
                      </template>
                    </el-table-column>
                    <template #empty>
                      <EmptyState description="未发现匹配的 unit" />
                    </template>
                  </el-table>
                </div>
              </template>
              <div
                v-else
                class="form-tip"
              >
                点击「发现远端服务」从 {{ hostIp(form.hostId) ?? '所选主机' }} 枚举 service unit；
                主机非 systemd 时会明确报错，而不是空列表。
              </div>
            </el-form-item>
          </template>

          <!-- TO_INSTALL: 手填 unit 名 -->
          <template v-else>
            <el-form-item
              label="unit 名"
              prop="unitName"
            >
              <el-input
                v-model="form.unitName"
                placeholder="如 nginx.service / myapp.service"
                maxlength="255"
              />
              <div class="form-tip">
                字符集仅允许字母数字和 @ : _ . -，不以 - / . 开头。创建后状态为「未探测」，
                装好服务后到详情页刷新即转真实状态。
              </div>
            </el-form-item>
          </template>
        </template>

        <!-- ============ Step 3: 标签 ============ -->
        <template v-if="activeStep === 2">
          <div class="step-intro">
            给服务打上标签（可选）——与「通用服务」共用同一套服务标签，方便按标签筛选 / 定时调度按标签选目标。
          </div>
          <el-form-item label="服务标签">
            <el-select
              v-model="form.labelIds"
              multiple
              filterable
              clearable
              placeholder="选择服务标签 (可多选)"
              style="width: 100%"
            >
              <el-option
                v-for="l in labels"
                :key="l.id"
                :label="l.labelName"
                :value="l.id"
              >
                <span class="option-label">
                  <span
                    class="option-dot"
                    :style="{ background: l.color }"
                  />{{ l.labelName }}
                </span>
              </el-option>
            </el-select>
            <div class="form-tip">
              标签 1:n 绑定，保存时全量替换
            </div>
          </el-form-item>
        </template>

        <el-form-item class="form-footer">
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
            v-if="activeStep === 2"
            type="primary"
            :loading="saving"
            @click="save"
          >
            纳管服务
          </el-button>
          <el-button
            v-if="activeStep === 0"
            @click="$router.back()"
          >
            取消
          </el-button>
        </el-form-item>
      </el-form>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { CircleCheckFilled, Search } from '@element-plus/icons-vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import { createSystemd, discoverSystemdUnits, type SystemdUnitEntry } from '@/api/systemd'
import { useHostOptions, useProcessLabelOptions } from '@/composables/useOptions'
import { pageAccounts, type AccountDetailVO } from '@/api/account'
import { SYSTEMD_ENTRY_MODE, type SystemdEntryMode } from '@/constants/enums'
import { useErrorHandler } from '@/composables/useErrorHandler'

const router = useRouter()
const { handle } = useErrorHandler()

const formRef = ref<FormInstance>()
const saving = ref(false)
const activeStep = ref(0)
/** 主机候选 — OPTIONS 通道投影 (SPEC_OPTION_CHANNEL §5.2: ip←label / hostname←subLabel) */
const { items: hostItems } = useHostOptions()
const hosts = computed(() =>
  hostItems.value.map((h) => ({ id: h.id, ip: h.label, hostname: h.subLabel ?? undefined }))
)
const accounts = ref<AccountDetailVO[]>([])
/** 服务标签候选 — OPTIONS 通道投影 (labelName←label / color←attrs.color) */
const { items: processLabelItems } = useProcessLabelOptions()
const labels = computed(() =>
  processLabelItems.value.map((l) => ({ id: l.id, labelName: l.label, color: l.attrs.color ?? undefined }))
)

// ============ 远端 unit 发现 (EXISTING 入口) ============
const discovering = ref(false)
const discoveredAt = ref(false)
const units = ref<SystemdUnitEntry[]>([])
const unitKeyword = ref('')
const filteredUnits = computed(() => {
  const kw = unitKeyword.value.trim().toLowerCase()
  if (!kw) return units.value
  return units.value.filter(
    (u) =>
      u.unitName.toLowerCase().includes(kw) ||
      (u.description ?? '').toLowerCase().includes(kw)
  )
})

const form = reactive<{
  entryMode: SystemdEntryMode
  hostId: string
  accountId: string
  unitName: string
  labelIds: string[]
}>({
  entryMode: SYSTEMD_ENTRY_MODE.EXISTING,
  hostId: '',
  accountId: '',
  unitName: '',
  labelIds: []
})

const UNIT_NAME_RE = /^[A-Za-z0-9@:_.-]+$/

const rules: FormRules = {
  hostId: [{ required: true, message: '请选择部署主机', trigger: 'change' }],
  accountId: [{ required: true, message: '请选择执行账号', trigger: 'change' }],
  unitName: [
    { required: true, message: '请填写或选择 unit 名', trigger: 'blur' },
    {
      validator: (_rule, value: string, callback) => {
        if (!value) {
          callback()
          return
        }
        const v = value.trim()
        if (v.length > 255) {
          callback(new Error('unit 名最长 255 字符'))
          return
        }
        if (!UNIT_NAME_RE.test(v)) {
          callback(new Error('仅允许字母数字和 @ : _ . - 字符'))
          return
        }
        if (v.startsWith('-') || v.startsWith('.') || v.endsWith('-') || v.endsWith('.')) {
          callback(new Error('unit 名不能以 - / . 开头或结尾'))
          return
        }
        callback()
      },
      trigger: 'blur'
    }
  ]
}

/** 每步需要校验的字段 — Step1(unit 名) 由入口模式决定校验字段 */
const STEP_FIELDS: string[][] = [
  ['hostId', 'accountId'],
  ['unitName'],
  []
]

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

async function onHostChange(hostId: string) {
  form.accountId = ''
  form.unitName = ''
  units.value = []
  discoveredAt.value = false
  accounts.value = []
  if (!hostId) return
  try {
    const r = await pageAccounts({ current: 1, size: 1000 }, { hostId })
    accounts.value = r.records
  } catch (e) {
    handle(e)
  }
}

function switchEntryMode(mode: SystemdEntryMode) {
  form.entryMode = mode
  // 切换入口时清空 unitName, 强制重新选择/填写 (EXISTING 的 unit 名来自远端候选, 不能沿用旧值)
  form.unitName = ''
}

function hostIp(id?: string): string | undefined {
  return hosts.value.find((h) => h.id === id)?.ip
}

/** 运行状态 → tag 颜色: active=success / failed=danger / inactive=info / 未加载=warning */
function activeStateTagType(s: string | null): 'success' | 'danger' | 'info' | 'warning' {
  if (s === 'active') return 'success'
  if (s === 'failed') return 'danger'
  if (s === 'inactive') return 'info'
  return 'warning'
}

async function doDiscover() {
  if (!form.hostId || !form.accountId) {
    ElMessage.warning('请先在第一步选择主机与执行账号')
    activeStep.value = 0
    return
  }
  discovering.value = true
  try {
    const list = await discoverSystemdUnits({ hostId: form.hostId, accountId: form.accountId })
    units.value = list
    discoveredAt.value = true
    form.unitName = ''
    unitKeyword.value = ''
    if (list.length === 0) {
      ElMessage.info('远端未发现 service unit（可能是空系统，或 systemd 未初始化）')
    }
  } catch (e) {
    handle(e) // 非 systemd 主机等 → 明确报错, 而非空列表误导
  } finally {
    discovering.value = false
  }
}

function onPickUnit(row: SystemdUnitEntry | null) {
  if (!row) return
  form.unitName = row.unitName
  formRef.value?.validateField('unitName').catch(() => undefined)
}

async function save() {
  try {
    await formRef.value?.validate()
  } catch {
    return
  }
  saving.value = true
  try {
    const created = await createSystemd({
      hostId: form.hostId,
      accountId: form.accountId,
      unitName: form.unitName.trim(),
      entryMode: form.entryMode,
      labelIds: form.labelIds.length ? form.labelIds : undefined
    })
    ElMessage.success(
      created.entryMode === SYSTEMD_ENTRY_MODE.EXISTING
        ? '已纳管（首次探活已完成）'
        : '已纳管（未探测，装好服务后请探活）'
    )
    router.push(`/systemd/detail/${created.id as string}`)
  } catch (e) {
    handle(e)
  } finally {
    saving.value = false
  }
}

// 主机/标签候选均由 useOptions composable 自动拉取, 无 onMounted 引导
</script>

<style scoped>
.create-card {
  max-width: 860px;
}

.create-steps {
  margin: 8px 0 24px;
  padding: 16px 24px;
  background: var(--sp-surface-raised);
  border-radius: var(--sp-radius-md);
  border: 1px solid var(--sp-border);
}

.create-form {
  max-width: 720px;
  margin: 0 auto;
  padding: 0 8px;
}

.step-intro {
  margin-bottom: 20px;
  padding: 10px 14px;
  color: var(--sp-text-secondary);
  font-size: var(--sp-font-size-sm);
  line-height: 1.6;
  background: var(--sp-surface-subtle);
  border-left: 3px solid var(--sp-accent);
  border-radius: 4px;
}

/* 入口模式引导卡片 */
.entry-cards {
  display: flex;
  gap: 12px;
  width: 100%;
}

.entry-card {
  flex: 1;
  padding: 14px 16px;
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-md);
  cursor: pointer;
  transition: border-color 0.15s ease, background-color 0.15s ease, box-shadow 0.15s ease;
}

.entry-card:hover {
  border-color: var(--sp-brand-primary);
}

.entry-card.is-active {
  border-color: var(--sp-brand-primary);
  background: color-mix(in srgb, var(--sp-brand-primary) 6%, white);
  box-shadow: 0 0 0 1px var(--sp-brand-primary) inset;
}

.entry-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 6px;
}

.entry-card__title {
  font-weight: 600;
  color: var(--sp-text-primary);
}

.entry-card__check {
  color: var(--sp-brand-primary);
  font-size: 18px;
}

.entry-card__desc {
  color: var(--sp-text-secondary);
  font-size: var(--sp-font-size-sm);
  line-height: 1.6;
}

.discover-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 8px;
}

.discover-tip {
  color: var(--sp-text-secondary);
  font-size: var(--sp-font-size-sm);
}

.unit-filter {
  margin-bottom: 8px;
}

.unit-table-wrap {
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-md);
  overflow: hidden;
}

.option-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.option-dot {
  display: inline-block;
  width: 10px;
  height: 10px;
  border-radius: 50%;
}

.form-tip {
  margin-top: 4px;
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
  line-height: 1.5;
}

.form-footer {
  margin-top: 8px;
}

.muted {
  color: var(--sp-text-muted);
}
</style>

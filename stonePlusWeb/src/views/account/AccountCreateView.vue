<template>
  <PageHeader
    title="新建 SSH账号"
    subtitle="分步引导 — 先选录入方式，再填账号信息，最后打标签"
  />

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
        <el-step title="归属方式" />
        <el-step title="账号信息" />
        <el-step title="标签" />
      </el-steps>

      <!-- ============ Step 1: 归属方式 (引导卡片二选一) ============ -->
      <div
        v-if="activeStep === 0"
        class="step-body"
      >
        <div class="step-intro">
          账号是登录到哪台机器用的？两种录入方式，选一个即可。
        </div>
        <div class="entry-cards">
          <div
            class="entry-card"
            :class="{ 'is-active': mode === 'normal' }"
            role="radio"
            tabindex="0"
            @click="mode = 'normal'"
            @keyup.enter="mode = 'normal'"
          >
            <div class="entry-card__head">
              <span class="entry-card__title">关联已有主机</span>
              <el-icon
                v-if="mode === 'normal'"
                class="entry-card__check"
              >
                <CircleCheckFilled />
              </el-icon>
            </div>
            <div class="entry-card__desc">
              主机已在平台纳管，从列表里选一台，再录入账号密码。适合主机已采集、账号批量接入的场景。
            </div>
          </div>
          <div
            class="entry-card"
            :class="{ 'is-active': mode === 'quick' }"
            role="radio"
            tabindex="0"
            @click="mode = 'quick'"
            @keyup.enter="mode = 'quick'"
          >
            <div class="entry-card__head">
              <span class="entry-card__title">通过 IP 快速录入</span>
              <el-icon
                v-if="mode === 'quick'"
                class="entry-card__check"
              >
                <CircleCheckFilled />
              </el-icon>
            </div>
            <div class="entry-card__desc">
              填 IP 直接录账号，主机不在平台里会自动创建。适合临时接入、主机尚未采集的场景。
            </div>
          </div>
        </div>
      </div>

      <!-- ============ Step 2: 账号信息 ============ -->
      <div
        v-if="activeStep === 1"
        class="step-body"
      >
        <div class="step-intro">
          <template v-if="mode === 'normal'">
            选择这台账号所属的主机，并填写登录信息。账号类型决定平台能用它执行什么操作，可点右侧「帮助」查看。
          </template>
          <template v-else>
            填写 IP 与登录信息。SSH 端口留空时按默认 22；主机不存在会自动创建。
          </template>
        </div>

        <el-form
          v-if="mode === 'normal'"
          ref="normalFormRef"
          :model="normalForm"
          :rules="normalRules"
          label-width="120px"
        >
          <el-form-item
            label="所属主机"
            prop="hostId"
          >
            <el-select
              v-model="normalForm.hostId"
              filterable
              placeholder="选择已存在的主机"
              style="width: 100%"
            >
              <!-- 通道投影: ip←label / hostname←subLabel / status←status -->
              <el-option
                v-for="h in hosts"
                :key="h.id"
                :value="h.id"
                :label="`${h.label}${h.subLabel ? ' (' + h.subLabel + ')' : ''} [${h.status ?? ''}]`"
              />
            </el-select>
          </el-form-item>
          <el-form-item
            label="用户名"
            prop="username"
          >
            <el-input
              v-model="normalForm.username"
              placeholder="如 root / admin"
            />
          </el-form-item>
          <el-form-item
            label="密码"
            prop="password"
          >
            <el-input
              v-model="normalForm.password"
              type="password"
              show-password
            />
          </el-form-item>
          <el-form-item
            label="账号类型"
            prop="accountType"
          >
            <template #label>
              账号类型
              <el-button
                link
                type="primary"
                size="small"
                class="type-help-btn"
                @click="typeHelpOpen = true"
              >
                帮助
              </el-button>
            </template>
            <el-select
              v-model="normalForm.accountType"
              style="width: 100%"
            >
              <el-option
                v-for="(meta, key) in ACCOUNT_TYPE_META"
                :key="key"
                :label="meta.label"
                :value="key"
              />
            </el-select>
          </el-form-item>
        </el-form>

        <el-form
          v-else
          ref="quickFormRef"
          :model="quickForm"
          :rules="quickRules"
          label-width="120px"
        >
          <el-form-item
            label="主机 IP"
            prop="ip"
          >
            <el-input
              v-model="quickForm.ip"
              placeholder="如 10.0.1.10"
            />
          </el-form-item>
          <el-form-item label="SSH 端口">
            <el-input-number
              v-model="quickForm.sshPort"
              :min="1"
              :max="65535"
              placeholder="默认 22"
            />
            <span
              class="muted"
              style="margin-left: 8px"
            >
              留空 = 22
            </span>
          </el-form-item>
          <el-form-item
            label="用户名"
            prop="username"
          >
            <el-input v-model="quickForm.username" />
          </el-form-item>
          <el-form-item
            label="密码"
            prop="password"
          >
            <el-input
              v-model="quickForm.password"
              type="password"
              show-password
            />
          </el-form-item>
          <el-form-item
            label="账号类型"
            prop="accountType"
          >
            <template #label>
              账号类型
              <el-button
                link
                type="primary"
                size="small"
                class="type-help-btn"
                @click="typeHelpOpen = true"
              >
                帮助
              </el-button>
            </template>
            <el-select
              v-model="quickForm.accountType"
              style="width: 100%"
            >
              <el-option
                v-for="(meta, key) in ACCOUNT_TYPE_META"
                :key="key"
                :label="meta.label"
                :value="key"
              />
            </el-select>
          </el-form-item>
        </el-form>
      </div>

      <!-- ============ Step 3: 标签 ============ -->
      <div
        v-if="activeStep === 2"
        class="step-body"
      >
        <div class="step-intro">
          可选。打上标签后可按标签批量筛选、批量执行作业。不填也能直接创建。
        </div>
        <el-form
          label-width="120px"
        >
          <el-form-item label="标签">
            <el-select
              v-model="currentLabelIds"
              multiple
              clearable
              placeholder="可选，用于账号分组筛选"
              style="width: 100%"
            >
              <el-option
                v-for="l in labelOptions"
                :key="l.id"
                :label="l.labelName"
                :value="l.id"
              />
            </el-select>
          </el-form-item>
        </el-form>
      </div>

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
          创建账号
        </el-button>
      </div>
    </el-card>

    <!-- 账号类型帮助对话框 -->
    <el-dialog
      v-model="typeHelpOpen"
      title="账号类型说明"
      width="720px"
      append-to-body
    >
      <el-table
        :data="ACCOUNT_TYPE_HELP"
        size="small"
        border
      >
        <el-table-column
          prop="type"
          label="类型"
          width="110"
        />
        <el-table-column
          prop="what"
          label="是什么"
        />
        <el-table-column
          prop="canDo"
          label="平台用它做什么"
          width="220"
        />
      </el-table>
      <p class="type-help__note">
        <strong>提示</strong>：密码延期、重置过期时间等需要特权的操作，只有 Root 或带 Sudo 权限的账号能完成；普通账号只能做信息采集类的只读操作。
      </p>
      <template #footer>
        <el-button @click="typeHelpOpen = false">
          知道了
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { CircleCheckFilled } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { useAccountLabelOptions, useHostOptions } from '@/composables/useOptions'
import {
  createAccount,
  quickCreateAccount,
  type HostAccountCreateRequest,
  type QuickAccountCreateRequest
} from '@/api/account'
import { ACCOUNT_TYPE_META, type AccountType } from '@/constants/enums'
import { useErrorHandler } from '@/composables/useErrorHandler'

const router = useRouter()
const { handle } = useErrorHandler()
const submitting = ref(false)
/** 当前向导步骤 (0 起) */
const activeStep = ref(0)
const mode = ref<'normal' | 'quick'>('normal')
const typeHelpOpen = ref(false)

/** 主机下拉候选 — OPTIONS 通道 (SPEC_OPTION_CHANNEL §5.2); 投影 ip←label / hostname←subLabel / status←status */
const { items: hosts } = useHostOptions()

/**
 * 账号标签下拉 (两个模式共用) — OPTIONS 通道投影 (labelName←item.label)
 */
const { items: accountLabelItems } = useAccountLabelOptions()
const labelOptions = computed(() =>
  accountLabelItems.value.map((l) => ({ id: l.id, labelName: l.label, color: l.attrs.color ?? undefined }))
)

/** Step3 标签 — 双向同步到当前模式的 labelIds */
const currentLabelIds = computed({
  get: () => (mode.value === 'normal' ? normalForm.labelIds : quickForm.labelIds),
  set: (v: string[]) => {
    if (mode.value === 'normal') normalForm.labelIds = v
    else quickForm.labelIds = v
  }
})

// 普通创建
const normalFormRef = ref<FormInstance>()
const normalForm = reactive({
  hostId: '',
  username: '',
  password: '',
  accountType: 'NORMAL' as AccountType,
  labelIds: [] as string[]
})
const normalRules: FormRules = {
  hostId: [{ required: true, message: '请选择主机', trigger: 'change' }],
  username: [{ required: true, message: '用户名必填', trigger: 'blur' }],
  password: [{ required: true, message: '密码必填', trigger: 'blur' }],
  accountType: [{ required: true, message: '账号类型必填', trigger: 'change' }]
}

// 通过 IP 快速录入
const quickFormRef = ref<FormInstance>()
const quickForm = reactive({
  ip: '',
  sshPort: undefined as number | undefined,
  username: '',
  password: '',
  accountType: 'NORMAL' as AccountType,
  labelIds: [] as string[]
})
const quickRules: FormRules = {
  ip: [
    { required: true, message: 'IP 必填', trigger: 'blur' },
    { pattern: /^[\w.\-:]+$/, message: 'IP 格式不合法', trigger: 'blur' }
  ],
  username: [{ required: true, message: '用户名必填', trigger: 'blur' }],
  password: [{ required: true, message: '密码必填', trigger: 'blur' }],
  accountType: [{ required: true, message: '账号类型必填', trigger: 'change' }]
}

/** 每步需要校验的字段 (element-plus validateField; Step2 字段随模式切换) */
const step2Fields = computed(() =>
  mode.value === 'normal'
    ? ['hostId', 'username', 'password', 'accountType']
    : ['ip', 'username', 'password', 'accountType']
)

function currentStepFields(step: number): string[] {
  if (step === 1) return step2Fields.value
  return []
}

async function nextStep() {
  const fields = currentStepFields(activeStep.value)
  const formRef = activeStep.value === 1
    ? (mode.value === 'normal' ? normalFormRef : quickFormRef)
    : null
  if (fields.length > 0 && formRef) {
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

async function onSubmit() {
  if (mode.value === 'normal') {
    await onSubmitNormal()
  } else {
    await onSubmitQuick()
  }
}

async function onSubmitNormal() {
  // 注意: Step3 时 Step2 的 el-form 已 v-if 卸载, normalFormRef 为 undefined —
  // 不能走 formRef.validate(); 字段合法性在 Step2「下一步」已校验, 这里只做防御性必填检查
  const missing = !normalForm.hostId ? '所属主机'
    : !normalForm.username ? '用户名'
      : !normalForm.password ? '密码'
        : !normalForm.accountType ? '账号类型'
          : ''
  if (missing) {
    ElMessage.warning(`请先填写${missing}`)
    activeStep.value = 1
    return
  }
  submitting.value = true
  try {
    const req: HostAccountCreateRequest = {
      username: normalForm.username,
      password: normalForm.password,
      accountType: normalForm.accountType
    }
    const a = await createAccount(
      normalForm.hostId,
      req,
      normalForm.labelIds.length ? normalForm.labelIds : undefined
    )
    ElMessage.success(`已创建账号 ${a.username}，系统正在自动校验`)
    router.push(`/account/detail/${a.id}`)
  } catch (e) {
    handle(e)
  } finally {
    submitting.value = false
  }
}

async function onSubmitQuick() {
  // 同 onSubmitNormal: Step3 时 quickFormRef 已卸载, 做防御性必填检查
  const missing = !quickForm.ip ? '主机 IP'
    : !quickForm.username ? '用户名'
      : !quickForm.password ? '密码'
        : !quickForm.accountType ? '账号类型'
          : ''
  if (missing) {
    ElMessage.warning(`请先填写${missing}`)
    activeStep.value = 1
    return
  }
  submitting.value = true
  try {
    const req: QuickAccountCreateRequest = {
      ip: quickForm.ip,
      sshPort: quickForm.sshPort,
      username: quickForm.username,
      password: quickForm.password,
      accountType: quickForm.accountType,
      labelIds: quickForm.labelIds.length ? quickForm.labelIds : undefined
    }
    const a = await quickCreateAccount(req)
    ElMessage.success(`已为 ${a.ip} 创建账号 ${a.username}，系统正在自动校验`)
    router.push(`/account/detail/${a.id}`)
  } catch (e) {
    handle(e)
  } finally {
    submitting.value = false
  }
}

/** 账号类型帮助 — 与后端 AccountType 枚举对齐 */
const ACCOUNT_TYPE_HELP: { type: string; what: string; canDo: string }[] = [
  { type: 'Root', what: '完全权限的管理员账号，如 root', canDo: '一切操作：采集、登录校验、查过期时间、密码延期' },
  { type: 'Sudo 无密', what: '已配置 NOPASSWD 的 sudo 账号，执行特权命令无需输密码', canDo: '同 Root 的全部操作' },
  { type: 'Sudo 需密', what: '需要输入密码才能 sudo 的账号（sudo 使用同一登录密码）', canDo: '同 Root 的全部操作（平台会自动带上密码）' },
  { type: '普通', what: '无特权账号，只能执行本人权限内的命令', canDo: '只读类操作：主机采集、登录校验、查过期时间' }
]

// 主机/标签候选均由 useOptions composable 自动拉取, 无 onMounted 引导
</script>

<style scoped>
.form-card {
  max-width: 680px;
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

.type-help-btn {
  margin-left: 4px;
}

.type-help__note {
  margin: var(--sp-space-3) 0 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--sp-text-secondary);
}

.muted {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-xs);
}

.form-actions {
  display: flex;
  justify-content: flex-end;
  gap: var(--sp-space-2);
  margin-top: var(--sp-space-4);
}
</style>

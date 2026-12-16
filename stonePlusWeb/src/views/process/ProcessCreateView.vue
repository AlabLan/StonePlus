<template>
  <PageHeader
    title="纳管服务"
    subtitle="分步引导 — 选择部署位置、启动方式、匹配特征，把服务纳入平台管理"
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
        <el-step title="部署位置" />
        <el-step title="启动方式" />
        <el-step title="特征匹配" />
      </el-steps>

      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        label-width="110px"
        class="create-form"
      >
        <!-- ============ Step 1: 部署位置 ============ -->
        <template v-if="activeStep === 0">
          <div class="step-intro">
            服务部署在哪台主机、用哪个账号、叫什么名字——这是纳管的身份信息，必填。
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
            label="启动账号"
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
                :value="a.id"
                :label="`${a.username} (${a.accountType})`"
              />
            </el-select>
          </el-form-item>

          <el-form-item
            label="服务名"
            prop="name"
          >
            <el-input
              v-model="form.name"
              placeholder="如 myapp / redis / tomcat"
              maxlength="128"
            />
          </el-form-item>
        </template>

        <!-- ============ Step 2: 启动方式 ============ -->
        <template v-if="activeStep === 1">
          <div class="step-intro">
            选择服务如何进入平台管理。两种模式，选一个即可：
          </div>

          <el-form-item label="入口模式">
            <div class="entry-cards">
              <div
                class="entry-card"
                :class="{ 'is-active': form.entryMode === PROCESS_ENTRY_MODE.RUNNING }"
                role="radio"
                tabindex="0"
                @click="form.entryMode = PROCESS_ENTRY_MODE.RUNNING"
                @keyup.enter="form.entryMode = PROCESS_ENTRY_MODE.RUNNING"
              >
                <div class="entry-card__head">
                  <span class="entry-card__title">服务已在运行</span>
                  <el-icon
                    v-if="form.entryMode === PROCESS_ENTRY_MODE.RUNNING"
                    class="entry-card__check"
                  >
                    <CircleCheckFilled />
                  </el-icon>
                </div>
                <div class="entry-card__desc">
                  服务已经跑在目标主机上，平台通过匹配特征找到它并接管，支持探活、重启，进程意外退出后自动重新识别。启动命令可以后补。
                </div>
              </div>
              <div
                class="entry-card"
                :class="{ 'is-active': form.entryMode === PROCESS_ENTRY_MODE.PENDING }"
                role="radio"
                tabindex="0"
                @click="form.entryMode = PROCESS_ENTRY_MODE.PENDING"
                @keyup.enter="form.entryMode = PROCESS_ENTRY_MODE.PENDING"
              >
                <div class="entry-card__head">
                  <span class="entry-card__title">由平台启动</span>
                  <el-icon
                    v-if="form.entryMode === PROCESS_ENTRY_MODE.PENDING"
                    class="entry-card__check"
                  >
                    <CircleCheckFilled />
                  </el-icon>
                </div>
                <div class="entry-card__desc">
                  平台用你提供的启动命令把服务拉起来再接管。启动命令必填，保存后可先测试特征再启动。
                </div>
              </div>
            </div>
          </el-form-item>

          <el-form-item
            label="部署路径"
            prop="deployPath"
          >
            <el-input
              v-model="form.deployPath"
              placeholder="如 /opt/myapp (不允许空格或 shell 元字符)"
            >
              <template #append>
                <el-button
                  :loading="checkingPath"
                  @click="onCheckDeployPath"
                >
                  路径是否存在
                </el-button>
              </template>
            </el-input>
            <div class="form-tip">
              检测远程主机上是否存在该目录（以所选账号身份）；结果仅供参考，不影响保存。
            </div>
          </el-form-item>

          <el-form-item
            label="启动命令"
            prop="execStart"
          >
            <CommandInputField
              v-model="form.execStart"
              kind="start"
              :deploy-path="form.deployPath"
              :placeholder="form.entryMode === PROCESS_ENTRY_MODE.PENDING
                ? '必填 — 如 java -jar /opt/myapp/myapp.jar'
                : '选填 — 如 java -jar /opt/myapp/myapp.jar'"
            />
            <div class="form-tip">
              <template v-if="form.entryMode === PROCESS_ENTRY_MODE.PENDING">
                必填。直接写命令本体（无需 cd / nohup / &amp;），怎么填点击「帮助」细看。
              </template>
              <template v-else>
                <el-tag
                  size="small"
                  type="info"
                  class="opt-tag"
                >
                  选填
                </el-tag>
                跳过不影响纳管：本次只接管已有进程，随时可在详情页点编辑修改启动命令后再启动。
              </template>
            </div>
          </el-form-item>

          <el-form-item label="停止命令">
            <CommandInputField
              v-model="form.execStop"
              kind="stop"
              placeholder="留空 = 平台自动停止（通知退出 → 超时强制结束）; 也可填自己的停止脚本，${MAIN_PID} 代表进程号"
            />
            <div class="form-tip">
              <el-tag
                size="small"
                type="info"
                class="opt-tag"
              >
                选填
              </el-tag>
              留空 = 平台自动停止（通知退出 → 超时强制结束）。需要先跑应用自己的关闭脚本时才填，细节点击「帮助」查看。
            </div>
          </el-form-item>
        </template>

        <!-- ============ Step 3: 特征匹配 ============ -->
        <template v-if="activeStep === 2">
          <div class="step-intro">
            平台靠"匹配特征"在主机上识别这个服务：特征按顺序过滤进程命令行，全部命中才算匹配。特征越具体，识别越准。
          </div>
          <el-form-item
            label="匹配特征"
            prop="matchPatterns"
          >
            <ProcessPatternEditor
              v-model="form.matchPatterns"
              :process-id="null"
              :recommend-patterns="recommendPatterns"
            />
          </el-form-item>
          <div class="step-tip">
            特征可以先不填，保存草稿后在详情页「特征匹配」中继续实时测试和调整。绑定进程用的是已保存的特征——修改特征后需先保存，候选唯一才能确认绑定。
          </div>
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
            保存草稿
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
import { CircleCheckFilled } from '@element-plus/icons-vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import ProcessPatternEditor from '@/components/business/ProcessPatternEditor.vue'
import CommandInputField from '@/components/business/CommandInputField.vue'
import { createProcess, checkDeployPath, type DeployPathCheckResult } from '@/api/process'
import { useHostOptions } from '@/composables/useOptions'
import { pageAccounts, type AccountDetailVO } from '@/api/account'
import { PROCESS_ENTRY_MODE, type ProcessEntryMode } from '@/constants/enums'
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

const form = reactive<{
  entryMode: ProcessEntryMode
  hostId: string
  accountId: string
  name: string
  deployPath: string
  execStart: string
  execStop: string
  matchPatterns: string[]
}>({
  entryMode: PROCESS_ENTRY_MODE.RUNNING,
  hostId: '',
  accountId: '',
  name: '',
  deployPath: '',
  execStart: '',
  execStop: '',
  matchPatterns: []
})

const rules: FormRules = {
  hostId: [{ required: true, message: '请选择部署主机', trigger: 'change' }],
  accountId: [{ required: true, message: '请选择启动账号', trigger: 'change' }],
  name: [{ required: true, message: '请填写服务名', trigger: 'blur' }],
  deployPath: [{ required: true, message: '请填写部署路径', trigger: 'blur' }],
  execStart: [
    {
      validator: (_rule, value: string, callback) => {
        if (form.entryMode === PROCESS_ENTRY_MODE.PENDING && (!value || value.trim() === '')) {
          callback(new Error('由平台启动模式必须填写启动命令'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ]
}

/** 每步需要校验的字段 */
const STEP_FIELDS: string[][] = [
  ['hostId', 'accountId', 'name'],
  ['deployPath', 'execStart'],
  []
]

// ============== 部署目录检测 (表单辅助, 结果仅提示不影响保存) ==============

const checkingPath = ref(false)

function showCheckResult(r: DeployPathCheckResult): void {
  const typeMap: Record<DeployPathCheckResult['status'], 'success' | 'warning' | 'error'> = {
    EXISTS: 'success',
    NOT_FOUND: 'warning',
    NO_ACCESS: 'warning',
    INVALID: 'warning',
    UNREACHABLE: 'warning'
  }
  ElMessage({ type: typeMap[r.status] ?? 'warning', message: r.message, duration: 6000, showClose: true })
}

async function onCheckDeployPath(): Promise<void> {
  if (!form.hostId || !form.accountId || !form.deployPath.trim()) {
    ElMessage.warning('请先选择主机和账号，并填写部署路径')
    return
  }
  checkingPath.value = true
  try {
    showCheckResult(await checkDeployPath(form.hostId, form.accountId, form.deployPath.trim()))
  } catch (e) {
    handle(e)
  } finally {
    checkingPath.value = false
  }
}

/** 推荐特征: 启动用户名 + 部署路径 (固定文案, 点击仅填入输入框) */
const recommendPatterns = computed(() => {
  const list: { label: string; value: string }[] = []
  const username = accounts.value.find((a) => a.id === form.accountId)?.username
  if (username?.trim()) list.push({ label: '启动用户名', value: username })
  if (form.deployPath?.trim()) list.push({ label: '部署路径', value: form.deployPath })
  return list
})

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
  accounts.value = []
  if (!hostId) return
  try {
    const r = await pageAccounts({ current: 1, size: 1000 }, { hostId })
    accounts.value = r.records
  } catch (e) {
    handle(e)
  }
}

async function save() {
  try {
    await formRef.value?.validate()
  } catch {
    return
  }
  const nonEmptyPatterns = form.matchPatterns.filter((p) => p.trim().length > 0)
  // v2.3: 特征允许为空 — 先建无特征草稿, 到详情页「特征匹配」再实时测试 / 保存 / 绑定;
  // 启动和绑定进程时才要求至少 1 个包含特征 (那里另有校验兜底)
  saving.value = true
  try {
    const created = await createProcess({
      hostId: form.hostId,
      accountId: form.accountId,
      name: form.name.trim(),
      entryMode: form.entryMode,
      deployPath: form.deployPath.trim(),
      execStart: form.execStart.trim() || undefined,
      execStop: form.execStop.trim() || undefined,
      matchPatterns: nonEmptyPatterns
    })
    ElMessage.success('已保存草稿')
    router.push(`/process/detail/${created.id as string}`)
  } catch (e) {
    handle(e)
  } finally {
    saving.value = false
  }
}

// 主机候选由 useOptions composable 自动拉取, 无 onMounted 引导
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

.step-tip {
  margin: -6px 0 16px 110px;
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
  line-height: 1.6;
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

.opt-tag {
  margin-right: 6px;
  transform: translateY(-1px);
}

.form-tip {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 8px;
  margin-top: 4px;
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
  line-height: 1.5;
}

.form-footer {
  margin-top: 8px;
}
</style>

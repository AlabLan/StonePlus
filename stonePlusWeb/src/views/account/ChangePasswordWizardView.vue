<template>
  <PageHeader
    title="SSH账号密码修改"
    subtitle="修改的是主机上真实生效的登录密码（不只是平台记录），平台存储的密码会自动同步。三步向导 — 选账号 → 填密码 → 确认执行，执行前请务必导出留档"
  />

  <div class="page-body">
    <el-card
      shadow="never"
      class="form-card"
    >
      <el-steps
        :active="step"
        finish-status="success"
        align-center
        class="create-steps"
      >
        <el-step title="选择账号" />
        <el-step title="填写密码" />
        <el-step title="确认执行" />
      </el-steps>

      <!-- ==================== Step 1: 选择账号 ==================== -->
      <div
        v-if="step === 0"
        class="step-body"
      >
        <div class="step-intro">
          从左侧勾选要改密的账号（可跨页勾选），右侧是本次将要执行的目标。
        </div>

        <!-- 快捷 chip: 「一次点清」这批账号 (而不是"帮我改一下筛选条件"), 数量在点之前就可见 -->
        <div class="quick-chips">
          <el-button
            v-for="chip in quickChips"
            :key="chip.value"
            size="small"
            :type="filter.credentialStatus === chip.value ? 'primary' : 'default'"
            :loading="selectingAll && filter.credentialStatus === chip.value"
            @click="onQuickChip(chip.value)"
          >
            {{ chip.label }}
            <span v-if="chipCounts[chip.value] !== undefined">（{{ chipCounts[chip.value] }}）</span>
          </el-button>
        </div>

        <div class="filter-bar">
          <el-input
            v-model="filter.keyword"
            placeholder="IP 或用户名"
            clearable
            style="width: 200px"
            @keyup.enter="reloadCandidates"
            @clear="reloadCandidates"
          />
          <el-select
            v-model="filter.credentialStatus"
            placeholder="凭据状态"
            style="width: 170px"
            @change="reloadCandidates"
          >
            <el-option
              v-for="opt in credentialOptions"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            />
          </el-select>
          <el-select
            v-model="filter.accountType"
            placeholder="账号类型"
            clearable
            style="width: 150px"
            @change="reloadCandidates"
          >
            <el-option
              v-for="(meta, value) in ACCOUNT_TYPE_META"
              :key="value"
              :label="meta.label"
              :value="value"
            />
          </el-select>
          <el-button
            type="primary"
            @click="reloadCandidates"
          >
            查询
          </el-button>
        </div>

        <div class="picker">
          <!-- 左: 候选 -->
          <div class="picker__pane">
            <div class="picker__head">
              <span>候选账号</span>
              <span class="muted">{{ page.total }} 条</span>
            </div>
            <el-table
              v-loading="candidatesLoading"
              :data="candidates"
              size="small"
              height="360"
            >
              <el-table-column
                width="44"
                align="center"
              >
                <template #header>
                  <el-checkbox
                    :model-value="pageAllSelected"
                    :indeterminate="pagePartialSelected"
                    aria-label="全选本页候选账号"
                    @change="togglePageAll"
                  />
                </template>
                <template #default="{ row }">
                  <el-checkbox
                    :model-value="isSelected(row.id)"
                    @change="toggle(row as unknown as AccountDetailVO)"
                  />
                </template>
              </el-table-column>
              <el-table-column
                prop="ip"
                label="IP"
                min-width="130"
              />
              <el-table-column
                prop="username"
                label="用户名"
                min-width="110"
              />
              <el-table-column
                label="状态"
                min-width="150"
              >
                <template #default="{ row }">
                  <StatusTag
                    v-if="row.lastCheckResult"
                    :value="row.lastCheckResult"
                    :meta-map="CHECK_RESULT_META"
                  />
                  <span
                    v-else
                    class="muted"
                  >未校验</span>
                  <StatusTag
                    v-if="row.lastCheckCategory"
                    :value="row.lastCheckCategory"
                    :meta-map="FAILURE_CATEGORY_META"
                    style="margin-left: 4px"
                  />
                </template>
              </el-table-column>
              <el-table-column
                label="类型"
                min-width="100"
              >
                <template #default="{ row }">
                  <StatusTag
                    :value="row.accountType"
                    :meta-map="ACCOUNT_TYPE_META"
                  />
                </template>
              </el-table-column>
              <el-table-column
                label="最近校验"
                min-width="130"
              >
                <template #default="{ row }">
                  <TimeDisplay
                    v-if="row.lastCheckTime"
                    :iso="row.lastCheckTime"
                  />
                  <span
                    v-else
                    class="muted"
                  >—</span>
                </template>
              </el-table-column>
            </el-table>
            <el-pagination
              v-model:current-page="page.current"
              v-model:page-size="page.size"
              :total="page.total"
              :page-sizes="[10, 20, 50, 100]"
              layout="total, sizes, prev, pager, next"
              small
              class="picker__pager"
              @current-change="loadCandidates"
              @size-change="reloadCandidates"
            />
          </div>

          <!-- 右: 已选 -->
          <div class="picker__pane">
            <div class="picker__head">
              <span>已选 {{ selectedList.length }} 个</span>
              <el-button
                v-if="selectedList.length"
                link
                type="primary"
                size="small"
                @click="clearSelected"
              >
                清空
              </el-button>
            </div>

            <!-- 预检警示: 这批里有哪些注定失败, 让用户在执行前就知道, 而不是跑完任务看一堆红 -->
            <el-alert
              v-if="noPrivilegedIds.length"
              type="warning"
              :closable="false"
              show-icon
              class="picker__warn"
              :title="`${noPrivilegedIds.length} 个账号所属主机没有可用特权账号，执行时会直接失败`"
            />

            <!-- 规模软提示: 大批量会把 SSH 并发通道占满, 其他作业排在其后 -->
            <el-alert
              v-if="selectedList.length > BULK_HINT_THRESHOLD"
              type="info"
              :closable="false"
              show-icon
              class="picker__warn"
              :title="`已选 ${selectedList.length} 个账号，大批量会长时间占满 SSH 并发通道，其他作业将排队，建议分批`"
            />

            <div
              v-if="!selectedList.length"
              class="picker__empty"
            >
              还没有选择账号 — 在左侧勾选即可
            </div>
            <div
              v-else
              class="picker__selected"
            >
              <div
                v-for="row in selectedList"
                :key="row.id"
                class="selected-item"
                :class="{ 'is-blocked': noPrivilegedIds.includes(row.id) }"
              >
                <span class="selected-item__text">{{ row.ip }} · {{ row.username }}</span>
                <StatusTag
                  v-if="row.lastCheckResult"
                  :value="row.lastCheckResult"
                  :meta-map="CHECK_RESULT_META"
                />
                <span
                  v-else
                  class="muted"
                >未校验</span>
                <el-icon
                  class="selected-item__remove"
                  title="移除"
                  @click="removeSelected(row.id)"
                >
                  <Close />
                </el-icon>
              </div>
            </div>
          </div>
        </div>
      </div>

      <!-- ==================== Step 2: 填写密码 ==================== -->
      <div
        v-else-if="step === 1"
        class="step-body"
      >
        <div class="step-intro">
          先用下方按钮把密码批量填进各行；个别账号需要不同密码时，点击它的输入框单独设置（自定义的行不会被批量按钮覆盖，可随时还原）。
        </div>

        <el-radio-group
          v-model="passwordMode"
          class="mode-radio"
        >
          <el-radio value="unified">
            统一使用密码
          </el-radio>
          <el-radio value="perRow">
            逐个生成不同密码
          </el-radio>
        </el-radio-group>

        <div
          v-if="passwordMode === 'unified'"
          class="unified-row"
        >
          <el-input
            v-model="unifiedPassword"
            placeholder="统一密码（明文可见）— 点击右侧「批量应用」按钮把它填进各行"
            style="max-width: 420px"
          >
            <template #append>
              <el-button
                :icon="Refresh"
                title="重新生成统一密码"
                @click="generateUnified"
              >
                生成
              </el-button>
            </template>
          </el-input>
          <span
            v-if="unifiedError"
            class="error-text"
          >{{ unifiedError }}</span>
          <span
            v-else
            class="muted"
          >{{ policyText ?? PASSWORD_POLICY_DESCRIPTION }}</span>
        </div>

        <div class="table-actions">
          <el-button
            v-if="passwordMode === 'unified'"
            :icon="Refresh"
            :loading="generating"
            @click="applyUnifiedToUnlockedRows"
          >
            批量应用到未自定义行
          </el-button>
          <el-button
            v-else
            :icon="Refresh"
            :loading="generating"
            @click="generateUnlockedRows"
          >
            为未自定义行逐个生成
          </el-button>
          <span class="muted">{{ filledCount }} / {{ selectedList.length }} 已确定</span>
        </div>

        <el-table
          :data="step2Rows"
          size="small"
          max-height="420"
        >
          <el-table-column
            prop="ip"
            label="IP"
            width="120"
          />
          <el-table-column
            prop="username"
            label="用户名"
            min-width="110"
          />
          <el-table-column
            label="新密码"
            min-width="230"
          >
            <template #default="{ row }">
              <div class="pw-cell">
                <el-input
                  :model-value="rowInputValue(row.accountId)"
                  :readonly="rowInputReadonly(row.accountId)"
                  :placeholder="rowPlaceholder(row.accountId)"
                  size="small"
                  :class="{ 'row-input--custom': isCustomRow(row.accountId) }"
                  @click="unlockRow(row.accountId)"
                  @update:model-value="(v: string) => onRowInput(row.accountId, v)"
                  @blur="onRowBlur(row.accountId)"
                >
                  <template #prefix>
                    <el-icon
                      class="pw-cell__copy"
                      title="复制该行新密码"
                      @click.stop="copyToClipboard(passwordOf(row.accountId))"
                    >
                      <CopyDocument />
                    </el-icon>
                  </template>
                  <template #suffix>
                    <el-icon
                      v-if="isCustomRow(row.accountId)"
                      class="pw-cell__revert"
                      title="取消单独设置，恢复为批量填充的密码"
                      @click="revertRow(row.accountId)"
                    >
                      <CircleClose />
                    </el-icon>
                  </template>
                  <template #append>
                    <el-button
                      :icon="Refresh"
                      title="为此行单独生成一个密码（进入自定义，批量按钮不再覆盖）"
                      @click="generateForRow(row.accountId)"
                    />
                  </template>
                </el-input>
                <!-- 校验不通过的具体原因贴在输入框正下方 (状态列只放短 tag, 塞不下长文案) -->
                <div
                  v-if="rowError(row.accountId)"
                  class="pw-cell__error"
                >
                  {{ rowError(row.accountId) }}
                </div>
              </div>
            </template>
          </el-table-column>
          <el-table-column
            label="状态"
            width="100"
          >
            <template #default="{ row }">
              <el-tag
                :type="rowTag(row.accountId).type"
                size="small"
              >
                {{ rowTag(row.accountId).text }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            label="操作"
            width="70"
            align="center"
          >
            <template #default="{ row }">
              <el-button
                link
                type="danger"
                size="small"
                @click="removeSelected(row.accountId)"
              >
                移除
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <!-- ==================== Step 3: 确认执行 ==================== -->
      <div
        v-else
        class="step-body"
      >
        <el-descriptions
          :column="3"
          size="small"
          border
          class="confirm-summary"
        >
          <el-descriptions-item label="目标账号数">
            {{ selectedList.length }}
          </el-descriptions-item>
          <el-descriptions-item label="密码构成">
            {{ passwordMode === 'unified' ? '统一' : '逐个' }}填充 {{ lockedRowCount }} 行 · 自定义 {{ customRowCount }} 行
          </el-descriptions-item>
          <el-descriptions-item label="预计最长耗时">
            {{ estimatedDuration }}
          </el-descriptions-item>
        </el-descriptions>

        <!-- 无特权账号不再用静态警告条 (用户不看就点执行) —— 改为点"执行改密"时弹确认框拦截, 见 onExecute -->

        <el-alert
          type="warning"
          :closable="false"
          show-icon
          class="confirm-alert"
          title="改的是主机上的登录密码，不是只改平台记录"
          description="执行后，这些账号在主机上 SSH 登录用的密码会立即变成新密码，旧密码随即失效、不可撤销；平台数据库里记录的密码会自动同步为新值（平台自身的登录密码不受影响），方便之后在平台查询与登录校验。请先导出 Excel 留存新密码。"
        />

        <div class="table-actions">
          <el-button
            :icon="Download"
            :loading="exporting"
            @click="onExport"
          >
            导出预览 Excel
          </el-button>
          <span class="muted">逐个不同模式下，这是留档全部明文的唯一机会</span>
        </div>

        <!-- 明文预览: 超过 20 行默认折叠, 免得把人埋在表格里 -->
        <el-table
          :data="visiblePreviewRows"
          size="small"
          max-height="360"
        >
          <el-table-column
            prop="ip"
            label="IP"
            width="120"
          />
          <el-table-column
            prop="username"
            label="用户名"
            min-width="110"
          />
          <el-table-column
            label="新密码"
            min-width="220"
          >
            <template #default="{ row }">
              <span
                v-if="row.error"
                class="error-text"
              >{{ row.error }}</span>
              <span
                v-else
                class="mono preview-pw"
              >
                <el-icon
                  class="preview-pw__copy"
                  title="复制该行新密码"
                  @click="copyToClipboard(row.newPassword)"
                >
                  <CopyDocument />
                </el-icon>
                {{ row.newPassword }}
              </span>
            </template>
          </el-table-column>
          <el-table-column
            label="批注"
            min-width="120"
          >
            <template #default="{ row }">
              <span
                v-if="noPrivilegedIds.includes(row.accountId)"
                class="muted"
              >主机无特权账号</span>
            </template>
          </el-table-column>
        </el-table>
        <el-button
          v-if="previewRows.length > PREVIEW_LIMIT"
          link
          type="primary"
          @click="showAllPreview = !showAllPreview"
        >
          {{ showAllPreview ? '仅看前 20 行' : `展开全部 ${previewRows.length} 行` }}
        </el-button>

        <el-checkbox
          v-model="acknowledged"
          class="ack"
        >
          我已知晓改密立即生效，且已留存新密码
        </el-checkbox>
      </div>

      <!-- ==================== 导航 ==================== -->
      <div class="wizard-actions">
        <el-button
          v-if="step > 0"
          @click="step--"
        >
          上一步
        </el-button>
        <el-button
          v-if="step < 2"
          type="primary"
          :disabled="!canGoNext"
          @click="step++"
        >
          下一步
        </el-button>
        <template v-else>
          <el-button
            type="danger"
            :disabled="!acknowledged"
            :loading="submitting"
            @click="onExecute"
          >
            执行改密
          </el-button>
          <span
            v-if="!acknowledged"
            class="muted"
          >请先勾选上方确认项</span>
        </template>
      </div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { CircleClose, Close, CopyDocument, Download, Refresh } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import {
  changePasswordBatch,
  exportChangePasswordPreview,
  generatePasswords,
  getAccount,
  pageAccounts,
  resolveChangePasswordTargets,
  type AccountDetailVO,
  type ChangePasswordTarget,
  type CredentialStatus
} from '@/api/account'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { copyToClipboard } from '@/composables/useClipboard'
import { downloadBlob } from '@/utils/download'
import {
  PASSWORD_POLICY_DESCRIPTION,
  normalizePassword,
  passwordPolicyError
} from '@/utils/passwordPolicy'
import {
  ACCOUNT_TYPE_META,
  CHECK_RESULT_META,
  FAILURE_CATEGORY_META
} from '@/constants/enums'
import type { AccountType } from '@/constants/enums'

/**
 * 批量改密三步向导 (SPEC_CHANGE_PASSWORD §3.1 E1 / §4.1-§4.4).
 *
 * <p>为什么是向导而不是"一屏全填": 改密不可撤销, 且第三步要用户**看着明文**确认
 * 并导出留档 —— 把"选谁 / 填什么 / 确认什么"分开, 每一步都有明确的守卫,
 * 比把所有字段堆在一屏更能防住"手滑点了提交".
 *
 * <p>三道门:
 * <ol>
 *   <li>Step1 → 2: 至少选了一个账号</li>
 *   <li>Step2 → 3: 每一行的密码都通过策略校验 (前端镜像 {@code utils/passwordPolicy})</li>
 *   <li>Step3 执行: 勾选"我已知晓"</li>
 * </ol>
 *
 * <p>后端仍是判据: 密码策略、账号存在性、主机 DISABLED 拦截都在服务端复算一遍.
 */

defineOptions({ name: 'ChangePasswordWizardView' })

/** 超过这个数量给"会占满 SSH 并发"的软提示 (不硬拒, 由用户自己决定) */
const BULK_HINT_THRESHOLD = 100
/** Step3 预览默认展示行数 */
const PREVIEW_LIMIT = 20
/** E4 深链预填的账号数上限 (逐个拉详情, 给个硬顶免得 1 个 URL 打 500 次请求) */
const PREFILL_LIMIT = 100
/** chip 全选时拉候选详情的页长 (后端 PageQuery 把 size 硬顶到 500, 传更大只会被静默截断) */
const BULK_FETCH_SIZE = 500
/** chip 全选的翻页硬顶 (500 × 20 = 1 万; 到这个量级该分批执行, 而不是一屏勾选) */
const BULK_FETCH_MAX_PAGES = 20
/** 单次向后端索要的密码数 (后端 PasswordGeneratorService.MAX_COUNT=500, 留余量后分批) */
const GENERATE_BATCH = 400

const route = useRoute()
const router = useRouter()
const { handle } = useErrorHandler()

const step = ref(0)

// ============== Step1 候选与已选 ==============

/** 前端筛选项比后端 CredentialStatus 多一个 FAILED (任意失败) —— 它映射到 lastCheckResult=FAILED */
type CredentialFilter = CredentialStatus | 'FAILED'

const filter = reactive<{
  keyword: string
  credentialStatus: CredentialFilter
  accountType: AccountType | ''
}>({
  keyword: '',
  credentialStatus: 'ALL',
  accountType: ''
})

const credentialOptions: { value: CredentialFilter; label: string }[] = [
  { value: 'ALL', label: '全部凭据状态' },
  { value: 'FAILED', label: '校验失败（任意原因）' },
  { value: 'PASSWORD_WRONG', label: '密码错误' },
  { value: 'PASSWORD_EXPIRED', label: '密码过期' },
  { value: 'UNCHECKED', label: '未校验' },
  { value: 'OK', label: '校验正常' }
]

/**
 * 快捷 chip 的两个场景 —— 取值必须是后端 {@code CredentialStatus} 里真实存在的值:
 * 点下去要拿它调 resolve 换回全量 accountId, 前端那个伪值 {@code FAILED} 传不过去.
 */
const quickChips: { value: CredentialStatus; label: string }[] = [
  { value: 'PASSWORD_WRONG', label: '全部密码错误账号' },
  { value: 'PASSWORD_EXPIRED', label: '全部密码过期账号' }
]

const page = reactive({ current: 1, size: 20, total: 0 })
const candidates = ref<AccountDetailVO[]>([])
const candidatesLoading = ref(false)

/** 已选集合: 跨页保留, 需要 ip/username/状态做展示, 所以存实体而不是只存 id */
const selected = ref<Map<string, AccountDetailVO>>(new Map())
const selectedList = computed(() => Array.from(selected.value.values()))

/** 无特权账号 (后端预检返回; 这批注定 NO_PRIVILEGED_ACCOUNT 快速失败) */
const noPrivilegedIds = ref<string[]>([])
const derivedTimeoutSec = ref<number | null>(null)
/** chip 全选进行中 —— 只用于给被点的那颗按钮加 loading, 防连点 */
const selectingAll = ref(false)
/** chip 上的 (N); 未取到时保持 undefined, 界面就不显示括号 (而不是显示一个假的 0) */
const chipCounts = ref<Partial<Record<CredentialStatus, number>>>({})
/**
 * 密码策略说明 —— 优先用后端 resolve / generate 的返回值 (单一真相源),
 * 未拿到时退回本地镜像常量 {@code PASSWORD_POLICY_DESCRIPTION}.
 */
const policyText = ref<string | null>(null)

// ============== Step2 密码 ==============

const passwordMode = ref<'unified' | 'perRow'>('unified')
const unifiedPassword = ref('')
const generating = ref(false)

const step2Rows = computed(() =>
  selectedList.value.map((a) => ({ accountId: a.id, ip: a.ip, username: a.username }))
)

const unifiedError = computed(() => (unifiedPassword.value ? passwordPolicyError(unifiedPassword.value) : null))

// ============== 行密码: 锁定态 / 自定义态 (复制语义, 所见即所提交) ==============
//
// 交互模型 (2026-09-17 用户定稿):
//   批量按钮把值【复制落进】每行的输入框 (锁定态), 不存在"留空=沿用统一"的引用层 ——
//   输入框里显示什么, 提交的就是什么. 行级写值 (手输 / 行内 ↻) 进入【自定义态】,
//   此后批量按钮永不覆盖, 直到 ✕ 还原回锁定态 (恢复最近一次批量填充值).
//
//   三态 tag: 待生成(灰) / 已填充(蓝, 锁定态有值) / 已自定义(绿).
//   模式切换不清洗任何行值 —— 模式只决定"下一次批量按钮按什么算法填".

/** 锁定态值: 最近一次批量按钮填充的值 (Map 为 Vue reactive 集合, 直接增删即可) */
const rowLocked = ref<Map<string, string>>(new Map())
/** 自定义值: 手输或行内 ↻ 产出; 批量按钮永不覆盖 */
const rowCustom = ref<Map<string, string>>(new Map())
/** 已解锁待输入的行 (首次键入即"毕业"为自定义; 失焦时仍为空则自动还原) */
const rowEditing = ref<Set<string>>(new Set())

/** 行最终提交值 = 自定义值 ?? 锁定值 (取值规则的唯一真相源) */
function passwordOf(accountId: string): string {
  return rowCustom.value.get(accountId) ?? rowLocked.value.get(accountId) ?? ''
}

function isCustomRow(accountId: string): boolean {
  return rowCustom.value.has(accountId)
}

/** 输入框当前应显示的值 (编辑态显示空串等键入, 其余显示各自状态的值) */
function rowInputValue(accountId: string): string {
  if (rowCustom.value.has(accountId)) return rowCustom.value.get(accountId) ?? ''
  if (rowEditing.value.has(accountId)) return ''
  return rowLocked.value.get(accountId) ?? ''
}

/** 锁定态只读, 点击解锁; 自定义态始终可编辑 */
function rowInputReadonly(accountId: string): boolean {
  return !rowCustom.value.has(accountId) && !rowEditing.value.has(accountId)
}

function rowPlaceholder(accountId: string): string {
  if (rowEditing.value.has(accountId)) return '输入新密码，留空恢复原值'
  if (rowCustom.value.has(accountId)) return '明文可见'
  if (rowLocked.value.get(accountId)) return ''
  return '待生成 — 点击上方批量按钮，或点击本框手动输入'
}

/** 点击锁定态输入框 → 解锁进入编辑 (不改值; 值在首次键入时才转入自定义) */
function unlockRow(accountId: string): void {
  if (!rowCustom.value.has(accountId)) rowEditing.value.add(accountId)
}

/**
 * 键入处理: 编辑态的首次键入即转入自定义态 (批量按钮从此不碰这行), 之后键入直接改自定义值.
 */
function onRowInput(accountId: string, value: string): void {
  if (!rowCustom.value.has(accountId) && !rowEditing.value.has(accountId)) return
  rowCustom.value.set(accountId, value)
  rowEditing.value.delete(accountId)
}

/**
 * 失焦收尾: 编辑态没键入 → 放弃编辑回锁定态; 自定义值被删空 → 同样还原.
 * 键入了内容的自定义行不动 (保持可编辑, 由 ✕ 显式还原).
 */
function onRowBlur(accountId: string): void {
  if (rowEditing.value.has(accountId)) {
    rowEditing.value.delete(accountId)
    return
  }
  if (rowCustom.value.has(accountId) && !(rowCustom.value.get(accountId) ?? '').length) {
    rowCustom.value.delete(accountId)
  }
}

/** ✕ 还原: 退出自定义态, 回到锁定态并恢复最近一次批量填充值 */
function revertRow(accountId: string): void {
  rowCustom.value.delete(accountId)
  rowEditing.value.delete(accountId)
}

/** 行级清理 (移除账号 / 清空已选时): 三个结构一起清, 免得残留幽灵值 */
function clearRowState(accountId: string): void {
  rowLocked.value.delete(accountId)
  rowCustom.value.delete(accountId)
  rowEditing.value.delete(accountId)
}

/** 行状态 tag 三态: 校验未通过(红, 具体原因在输入框下方) > 已自定义(绿) > 已填充(蓝) > 待生成(灰) */
function rowTag(accountId: string): { type: 'danger' | 'success' | 'primary' | 'info'; text: string } {
  if (rowError(accountId)) return { type: 'danger', text: '校验未通过' }
  if (isCustomRow(accountId)) return { type: 'success', text: '已自定义' }
  if (rowLocked.value.get(accountId)) return { type: 'primary', text: '已填充' }
  return { type: 'info', text: '待生成' }
}

/** 两类行的计数 (Step3 "密码构成" 用; 待生成行到不了 Step3 — 校验门拦住) */
const lockedRowCount = computed(() => step2Rows.value.filter((r) => !rowCustom.value.has(r.accountId)).length)
const customRowCount = computed(() => step2Rows.value.filter((r) => rowCustom.value.has(r.accountId)).length)

function rowError(accountId: string): string | null {
  const pwd = passwordOf(accountId)
  if (!pwd) return '待填写'
  return passwordPolicyError(pwd)
}

const filledCount = computed(() => step2Rows.value.filter((r) => !rowError(r.accountId)).length)

// ============== Step3 确认 ==============

const acknowledged = ref(false)
const submitting = ref(false)
const exporting = ref(false)
const showAllPreview = ref(false)

const previewRows = computed(() =>
  step2Rows.value.map((r) => ({
    ...r,
    newPassword: passwordOf(r.accountId),
    error: rowError(r.accountId)
  }))
)

const visiblePreviewRows = computed(() =>
  showAllPreview.value ? previewRows.value : previewRows.value.slice(0, PREVIEW_LIMIT)
)

/** 后端派生的任务死线 → "约 N 分 M 秒" (并发参数只有后端知道, 前端不自算) */
const estimatedDuration = computed(() => {
  const sec = derivedTimeoutSec.value
  if (!sec) return '—'
  const min = Math.floor(sec / 60)
  const rest = sec % 60
  if (min === 0) return `约 ${rest} 秒（上限）`
  return rest === 0 ? `约 ${min} 分钟（上限）` : `约 ${min} 分 ${rest} 秒（上限）`
})

// ============== 导航守卫 ==============

const canGoNext = computed(() => {
  if (step.value === 0) return selectedList.value.length > 0
  if (step.value === 1) return step2Rows.value.length > 0 && filledCount.value === step2Rows.value.length
  return false
})

// ============== 候选加载 ==============

/**
 * 凭据状态 → 后端 page 参数 (全局唯一一份映射).
 * <p>{@code FAILED} 是前端的"任意失败"伪值 (后端 CredentialStatus 只到具体分类),
 * 这里映射成 {@code lastCheckResult=FAILED}, 不传 category.
 * <p>抽成函数是为了让 chip 的全量拉取与筛选栏共用同一份映射: 两份必然漂移,
 * 而症状是"chip 说选中了 30 个、表里只有 28 个"这种对不上的账.
 */
function credentialParamsOf(status: CredentialFilter): Parameters<typeof pageAccounts>[1] {
  const params: Parameters<typeof pageAccounts>[1] = {}
  switch (status) {
    case 'FAILED':
      params.lastCheckResult = 'FAILED'
      break
    case 'PASSWORD_WRONG':
      params.lastCheckResult = 'FAILED'
      params.lastCheckCategory = 'AUTH_FAIL'
      break
    case 'PASSWORD_EXPIRED':
      params.lastCheckResult = 'FAILED'
      params.lastCheckCategory = 'PASSWORD_EXPIRED'
      break
    case 'UNCHECKED':
      params.lastCheckResult = 'UNCHECKED'
      break
    case 'OK':
      params.lastCheckResult = 'SUCCESS'
      break
    default:
      break
  }
  return params
}

/** 候选表当前筛选条件 → page 参数 */
function candidateParams() {
  return {
    ...(filter.keyword ? { keyword: filter.keyword } : {}),
    ...(filter.accountType ? { accountType: filter.accountType } : {}),
    ...credentialParamsOf(filter.credentialStatus)
  }
}

async function loadCandidates() {
  candidatesLoading.value = true
  try {
    const r = await pageAccounts({ current: page.current, size: page.size }, candidateParams())
    candidates.value = r.records ?? []
    page.total = r.total ?? 0
  } catch (e) {
    handle(e)
  } finally {
    candidatesLoading.value = false
  }
}

function reloadCandidates() {
  page.current = 1
  loadCandidates()
}

/**
 * 按凭据状态翻页拉全量候选详情 (chip "一次点清" 用).
 * <p>走 {@code pageAccounts} 翻页而不是逐个 {@code getAccount}: 后者 N 个账号就是 N 次请求,
 * 而这里每次能拿 {@link BULK_FETCH_SIZE} 条.
 */
async function fetchAllDetails(status: CredentialStatus): Promise<AccountDetailVO[]> {
  const out: AccountDetailVO[] = []
  for (let current = 1; current <= BULK_FETCH_MAX_PAGES; current++) {
    const r = await pageAccounts({ current, size: BULK_FETCH_SIZE }, credentialParamsOf(status))
    const records = r.records ?? []
    out.push(...records)
    if (records.length < BULK_FETCH_SIZE) break
  }
  return out
}

/**
 * 快捷 chip = <b>一次点清</b> (SPEC §4.2), 不是"帮我改一下筛选条件".
 * <p>两步: ① 调 resolve 拿全集 accountId (后端权威判定, 纯 DB) ② 按同一筛选条件翻页补齐
 * ip / username / 状态等展示字段后整体并入已选 —— 右栏和后面两步都要用这些字段.
 */
async function onQuickChip(value: CredentialStatus) {
  filter.credentialStatus = value
  selectingAll.value = true
  try {
    const r = await resolveChangePasswordTargets({ credentialStatus: value })
    policyText.value = r.passwordPolicy ?? policyText.value
    const ids = r.accountIds ?? []
    if (!ids.length) {
      ElMessage.info('没有符合条件的账号')
      return
    }
    const details = await fetchAllDetails(value)
    const next = new Map(selected.value)
    details.forEach((a) => next.set(a.id, a))
    selected.value = next
    reloadCandidates()
    if (details.length < ids.length) {
      ElMessage.warning(
        `已选中 ${details.length} 个（共 ${ids.length} 个，超出单次勾选上限，请分批执行）`
      )
    } else {
      ElMessage.success(`已选中 ${details.length} 个账号`)
    }
  } catch (e) {
    handle(e)
  } finally {
    selectingAll.value = false
  }
}

// ============== 勾选 ==============

function isSelected(id: string) {
  return selected.value.has(id)
}

/** 当前页全选框状态: 全选中 = true (半选态由 pagePartialSelected 表达) */
const pageAllSelected = computed(
  () => candidates.value.length > 0 && candidates.value.every((row) => selected.value.has(row.id))
)
const pagePartialSelected = computed(
  () => !pageAllSelected.value && candidates.value.some((row) => selected.value.has(row.id))
)

/**
 * 表头全选框 = 只翻<b>当前页</b>: 勾选跨页保留的机制不变, "按状态选全部"仍由快捷 chip 承担
 * (chip 走后端 resolve 拿权威全集, 而表头框只看得见本页 —— 两者语义必须分开, 不能互相替代).
 * <p>取消时同步清掉本页各行已填的密码, 与单行移除的清理口径一致 ——
 * 否则"本页取消再勾回"会带着旧密码, 而用户以为框是空的.
 */
function togglePageAll(checked: boolean | string | number) {
  const next = new Map(selected.value)
  for (const row of candidates.value) {
    if (checked) {
      next.set(row.id, row)
    } else {
      next.delete(row.id)
      clearRowState(row.id)
    }
  }
  selected.value = next
}

function toggle(row: AccountDetailVO) {
  const next = new Map(selected.value)
  if (next.has(row.id)) {
    next.delete(row.id)
    // 移除时同步清掉该行的密码, 免得"移除再勾回来"带着旧值
    clearRowState(row.id)
  } else {
    next.set(row.id, row)
  }
  selected.value = next
}

function removeSelected(id: string) {
  const next = new Map(selected.value)
  next.delete(id)
  selected.value = next
  clearRowState(id)
}

function clearSelected() {
  selected.value = new Map()
  rowLocked.value = new Map()
  rowCustom.value = new Map()
  rowEditing.value = new Set()
  noPrivilegedIds.value = []
  derivedTimeoutSec.value = null
}

/**
 * 已选变化 → 重新预检 (无特权账号 + 派生耗时).
 * <p>纯 DB 查询秒回, 所以不必防抖; 但只在有选中项时调, 免得空选也发请求.
 */
watch(
  () => selectedList.value.map((a) => a.id).join(','),
  async (joined) => {
    if (!joined) {
      noPrivilegedIds.value = []
      derivedTimeoutSec.value = null
      return
    }
    try {
      const r = await resolveChangePasswordTargets({ accountIds: joined.split(',') })
      noPrivilegedIds.value = r.noPrivilegedAccountIds ?? []
      derivedTimeoutSec.value = r.timeoutSec ?? null
      policyText.value = r.passwordPolicy ?? policyText.value
    } catch {
      // 预检是"提前告知", 拿不到结论不影响主流程 (真正提交时服务端照样会判定)
      noPrivilegedIds.value = []
      derivedTimeoutSec.value = null
    }
  }
)

// ============== 生成密码 ==============

async function generateUnified() {
  try {
    const r = await generatePasswords(1)
    unifiedPassword.value = r.passwords[0] ?? ''
  } catch (e) {
    handle(e)
  }
}

/**
 * 行内 ↻: 为这一行单独生成一个 → 该行进入【自定义态】(此后批量按钮不覆盖, ✕ 可还原).
 */
async function generateForRow(accountId: string) {
  try {
    const r = await generatePasswords(1)
    rowCustom.value.set(accountId, r.passwords[0] ?? '')
    rowEditing.value.delete(accountId)
  } catch (e) {
    handle(e)
  }
}

/**
 * 统一模式批量按钮: 把统一框的值【复制】到所有未自定义行的输入框.
 * 统一框没值时先生成一个 (同步回填统一框 —— 让"刚才铺下去的是什么"有处可查), 再铺.
 * 每次点击都覆盖锁定态行的旧值 (用户明确要求"刷新"); 自定义行永不触碰.
 */
async function applyUnifiedToUnlockedRows() {
  let value = unifiedPassword.value
  if (!value) {
    generating.value = true
    try {
      const r = await generatePasswords(1)
      value = r.passwords[0] ?? ''
      unifiedPassword.value = value
    } catch (e) {
      handle(e)
      return
    } finally {
      generating.value = false
    }
  }
  let n = 0
  step2Rows.value.forEach((r) => {
    if (!rowCustom.value.has(r.accountId)) {
      rowLocked.value.set(r.accountId, value)
      n++
    }
  })
  if (n) {
    ElMessage.success(`已应用统一密码到 ${n} 个未自定义行`)
  } else {
    ElMessage.info('没有未自定义的行可填充 (全部行已单独设置)')
  }
}

/**
 * 逐个模式批量按钮: 给所有未自定义行各自生成不同密码, 复制落进输入框.
 * 分批请求 (后端单次硬顶 500, 见 {@link GENERATE_BATCH}); 每次点击覆盖锁定态旧值.
 */
async function generateUnlockedRows() {
  const targets = step2Rows.value.filter((r) => !rowCustom.value.has(r.accountId))
  if (!targets.length) {
    ElMessage.info('没有未自定义的行可生成 (全部行已单独设置)')
    return
  }
  generating.value = true
  try {
    const generated: string[] = []
    for (let i = 0; i < targets.length; i += GENERATE_BATCH) {
      const n = Math.min(GENERATE_BATCH, targets.length - i)
      const r = await generatePasswords(n)
      generated.push(...(r.passwords ?? []))
    }
    targets.forEach((row, i) => {
      rowLocked.value.set(row.accountId, generated[i] ?? '')
    })
    if (generated.filter(Boolean).length < targets.length) {
      ElMessage.warning('部分行的密码生成失败，可用行内刷新按钮单独重试')
    }
  } catch (e) {
    handle(e)
  } finally {
    generating.value = false
  }
}

// ============== 提交 / 导出 ==============

/** 组装提交载荷: 密码先规整 (与后端 normalize 同款), 保证"平台存的"与"主机上生效的"是同一个值 */
function buildTargets(): ChangePasswordTarget[] {
  return step2Rows.value.map((r) => ({
    accountId: r.accountId,
    newPassword: normalizePassword(passwordOf(r.accountId))
  }))
}

async function onExport() {
  exporting.value = true
  try {
    const blob = await exportChangePasswordPreview(buildTargets())
    // 文件名本地拼: 便捷方法只回 blob body, 拿不到 Content-Disposition (后端用同款格式, 名字对得上)
    downloadBlob(blob, defaultExportName())
  } catch (e) {
    handle(e)
  } finally {
    exporting.value = false
  }
}

function defaultExportName() {
  const d = new Date()
  const p = (n: number) => String(n).padStart(2, '0')
  return `改密预览_${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}${p(d.getHours())}${p(d.getMinutes())}.xlsx`
}

async function onExecute() {
  if (!acknowledged.value) return
  // 无特权账号用"执行时弹窗确认"而不是静态警告条: 静态条用户可以完全不看就点执行,
  // 弹窗是模态的, 必须做出选择 —— "这些账号注定失败"值得一次显式的知情确认.
  if (noPrivilegedIds.value.length) {
    try {
      await ElMessageBox.confirm(
        `其中 ${noPrivilegedIds.value.length} 个账号所属主机没有可用特权账号，` +
          '改密会直接失败（不影响其余账号）。确定继续执行吗？',
        '存在注定失败的账号',
        { type: 'warning', confirmButtonText: '仍然执行', cancelButtonText: '返回检查' }
      )
    } catch {
      return // 用户选择返回检查, 不是错误
    }
  }
  submitting.value = true
  try {
    const task = await changePasswordBatch(buildTargets())
    ElMessage.success(`已提交改密任务：${task.id}`)
    // from=change-password 让任务详情页显示"返回批量改密"
    router.push({ path: `/task/${task.id}`, query: { from: 'change-password' } })
  } catch (e) {
    handle(e)
  } finally {
    submitting.value = false
  }
}

// ============== 深链预填 ==============

/**
 * 支持两种预设 (SPEC §4.1):
 * <ul>
 *   <li>{@code ?accountIds=a,b,c} — E4「对失败账号发起修改密码」从任务详情跳来</li>
 *   <li>{@code ?status=FAILED} — 主清单 FAILED 筛选后的引导链接</li>
 * </ul>
 */
async function applyQueryPreset() {
  const status = route.query.status
  if (typeof status === 'string' && status.toUpperCase() === 'FAILED') {
    filter.credentialStatus = 'FAILED'
  }
  const raw = route.query.accountIds
  const ids = (Array.isArray(raw) ? raw : raw ? [raw] : [])
    .flatMap((s) => String(s).split(','))
    .map((s) => s.trim())
    .filter(Boolean)
  if (!ids.length) return

  const capped = ids.slice(0, PREFILL_LIMIT)
  if (ids.length > PREFILL_LIMIT) {
    ElMessage.warning(`深链预填上限 ${PREFILL_LIMIT} 个账号，已截取前 ${PREFILL_LIMIT} 个`)
  }
  const accounts = await Promise.all(
    capped.map((id) => getAccount(id).catch(() => null))
  )
  const next = new Map(selected.value)
  accounts.forEach((a) => {
    if (a) next.set(a.id, a)
  })
  selected.value = next
}

/**
 * chip 上的 (N) —— 让用户在点之前就知道"会选中多少", 而不是点完才发现是 3000 个.
 * <p>纯 DB 查询; 取不到就不显示数字 (显示 0 会让人误以为"一个都没有").
 */
async function loadChipCounts() {
  const entries = await Promise.all(
    quickChips.map(async (c) => {
      try {
        const r = await resolveChangePasswordTargets({ credentialStatus: c.value })
        return [c.value, r.totalCount] as const
      } catch {
        return [c.value, undefined] as const
      }
    })
  )
  chipCounts.value = Object.fromEntries(
    entries.filter((e): e is [CredentialStatus, number] => typeof e[1] === 'number')
  )
}

onMounted(async () => {
  // 顺序要紧: 先应用深链 (?status=FAILED / ?accountIds=) 再加载候选 —— 反过来的话 preset
  // 只改了筛选条件却不触发查询, 首屏就是"筛选器显示已选【校验失败】, 列表却是全量"的自相矛盾
  await applyQueryPreset()
  await loadCandidates()
  await loadChipCounts()
})
</script>

<style scoped>
.step-body {
  margin-top: 24px;
}

.step-intro {
  color: var(--sp-text-secondary, var(--el-text-color-secondary));
  font-size: 13px;
  margin-bottom: 12px;
}

/* 自定义态行输入框: 绿色描边 (批量填充的锁定态保持默认灰边) — 两种状态一眼区分 */
.row-input--custom :deep(.el-input__wrapper) {
  box-shadow: 0 0 0 1px var(--el-color-success) inset;
}

/* 密码单元格: 输入框 + 下方校验错误详情 */
.pw-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.pw-cell__error {
  color: var(--el-color-danger);
  font-size: 12px;
  line-height: 1.35;
}

/* 输入框内 ✕ (取消单独设置) */
.pw-cell__revert {
  cursor: pointer;
  color: var(--el-color-info);
}

.pw-cell__revert:hover {
  color: var(--el-color-warning);
}

/* 输入框前/预览行内的复制按钮 */
.pw-cell__copy {
  cursor: pointer;
  color: var(--el-color-info);
}

.pw-cell__copy:hover {
  color: var(--el-color-primary);
}

.preview-pw__copy {
  cursor: pointer;
  color: var(--el-color-info);
  margin-right: 4px;
  vertical-align: -2px;
}

.preview-pw__copy:hover {
  color: var(--el-color-primary);
}

.quick-chips {
  display: flex;
  gap: 8px;
  margin-bottom: 12px;
  flex-wrap: wrap;
}

.picker {
  display: flex;
  gap: 16px;
  align-items: stretch;
}

.picker__pane {
  flex: 1;
  min-width: 0;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  padding: 10px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.picker__head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 13px;
  font-weight: 600;
}

.picker__warn {
  margin-bottom: 0;
}

.picker__selected {
  overflow: auto;
  max-height: 340px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.picker__empty {
  color: var(--sp-text-secondary, var(--el-text-color-secondary));
  font-size: 13px;
  padding: 24px 0;
  text-align: center;
}

.picker__pager {
  justify-content: flex-end;
}

.selected-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 8px;
  border-radius: 4px;
  background: var(--el-fill-color-light);
  font-size: 13px;
}

.selected-item.is-blocked {
  border-left: 3px solid var(--el-color-warning);
}

.selected-item__text {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.selected-item__remove {
  cursor: pointer;
  color: var(--el-color-danger);
}

.mode-radio {
  margin-bottom: 12px;
}

.unified-row {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.table-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 12px 0;
}

.confirm-summary {
  margin-bottom: 12px;
}

.confirm-alert {
  margin-bottom: 12px;
}

.ack {
  margin-top: 16px;
}

.wizard-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  justify-content: flex-end;
  margin-top: 24px;
  padding-top: 16px;
  border-top: 1px solid var(--el-border-color-lighter);
}

.muted {
  color: var(--sp-text-secondary, var(--el-text-color-secondary));
  font-size: 12px;
}

.error-text {
  color: var(--el-color-danger);
  font-size: 12px;
}

.mono {
  font-family: var(--sp-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
}
</style>

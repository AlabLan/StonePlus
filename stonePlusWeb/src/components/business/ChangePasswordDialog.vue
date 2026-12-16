<template>
  <el-dialog
    :model-value="modelValue"
    title="修改主机密码"
    width="560px"
    :close-on-click-modal="false"
    @update:model-value="(v) => emit('update:modelValue', v)"
  >
    <div v-loading="submitting">
      <el-descriptions
        :column="1"
        size="small"
        border
        class="cp-dialog__target"
      >
        <el-descriptions-item label="目标账号">
          {{ account?.username ?? '-' }}
        </el-descriptions-item>
        <el-descriptions-item label="主机">
          {{ account?.ip ?? '-' }}
        </el-descriptions-item>
      </el-descriptions>

      <el-form
        label-width="88px"
        class="cp-dialog__form"
      >
        <el-form-item label="新密码">
          <el-input
            v-model="newPassword"
            type="text"
            placeholder="明文可见, 请自行留存"
            autocomplete="new-password"
          >
            <template #append>
              <el-button
                :icon="Refresh"
                :loading="generating"
                @click="onGenerate"
              >
                自动生成
              </el-button>
            </template>
          </el-input>
          <!-- 校验失败即时提示; 通过后展示策略说明, 用户不必猜规则 -->
          <div
            v-if="policyError"
            class="cp-dialog__error"
          >
            {{ policyError }}
          </div>
          <!-- 优先用后端返回的策略说明 (单一真相源), 请求未回来时退回本地镜像 -->
          <div
            v-else
            class="cp-dialog__hint"
          >
            {{ policyText ?? PASSWORD_POLICY_DESCRIPTION }}
          </div>
        </el-form-item>
      </el-form>

      <el-alert
        type="warning"
        :closable="false"
        show-icon
        title="此操作将真实修改远程主机的登录密码"
        description="执行成功后，主机上 SSH 登录用的密码立即变更为新密码，旧密码随之失效；平台里记录的密码同步更新。此操作不可撤销，建议先留存新密码。"
      />

      <!-- 场景引导: 高频误用是"只想同步平台记录的密码"却走到这里 (会真改主机密码) ——
           在动作前把两条路说清, 比事后解释"为什么主机登不上了"便宜得多.
           用 info alert 而非 muted 小字: 引导必须被看见, 小字提示实测会被忽略 -->
      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="只是想同步平台里记录的密码？"
        description="请关闭本窗口，改用「编辑账号」填写新密码即可 —— 本窗口修改的是主机上的真实登录密码，此操作不可撤销。"
      />
    </div>

    <template #footer>
      <el-button @click="emit('update:modelValue', false)">
        取消
      </el-button>
      <el-button
        type="primary"
        :disabled="!!policyError || !newPassword"
        :loading="submitting"
        @click="onSubmit"
      >
        确认修改
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import type { TaskVO } from '@/api/task'
import { changePasswordSingle, generatePasswords } from '@/api/account'
import { useErrorHandler } from '@/composables/useErrorHandler'
import {
  PASSWORD_POLICY_DESCRIPTION,
  normalizePassword,
  passwordPolicyError
} from '@/utils/passwordPolicy'

/**
 * 单台改密弹窗 (SPEC_CHANGE_PASSWORD §4.5; 账号清单 E2 / 账号详情 E3 共用).
 *
 * <p>三件事刻意做成"看得见":
 * <ul>
 *   <li><b>明文可见</b> (而不是 password 输入框) —— 改密后用户要立刻抄下来; 遮着只会逼人
 *       点两次"小眼睛", 反而更容易抄错</li>
 *   <li><b>自动生成</b> 一键填充且可重掷, 生成值由后端产出 (保证必过密码策略)</li>
 *   <li><b>二次确认</b> 与"查看密码"同一套口径: 改密是不可撤销的高风险动作, 单台也不该免确认</li>
 * </ul>
 *
 * <p>提交后跳任务详情 (与其它异步 op 一致); 不在此处轮询 —— 任务中心才是唯一的执行视图.
 */
const props = defineProps<{
  modelValue: boolean
  /** 目标账号 (从列表行 / 详情页取, 只需 id/ip/username 三个字段) */
  account: { id: string; ip?: string; username?: string } | null
}>()

const emit = defineEmits<{
  'update:modelValue': [boolean]
  /** 提交成功 (携带已创建的 task) */
  submitted: [TaskVO]
}>()

defineOptions({ name: 'ChangePasswordDialog' })

const { handle } = useErrorHandler()

const newPassword = ref('')
const submitting = ref(false)
/** 生成请求进行中 —— 驱动"自动生成"按钮的 loading, 否则连点会并发多个生成请求 */
const generating = ref(false)
/** 后端返回的策略说明; 未拿到时模板退回本地镜像常量 */
const policyText = ref<string | null>(null)

/** 规整后的值才是真正会被提交/校验的 (与后端 normalize 同款) */
const normalized = computed(() => normalizePassword(newPassword.value))
const policyError = computed(() => passwordPolicyError(newPassword.value))

// 每次打开/换账号都清空, 避免"上一个人的密码"留在框里被误提交
watch(
  () => [props.modelValue, props.account?.id],
  () => {
    if (props.modelValue) {
      newPassword.value = ''
    }
  }
)

async function onGenerate() {
  generating.value = true
  try {
    const r = await generatePasswords(1)
    newPassword.value = r.passwords[0] ?? ''
    policyText.value = r.passwordPolicy ?? policyText.value
  } catch (e) {
    handle(e)
  } finally {
    generating.value = false
  }
}

async function onSubmit() {
  if (!props.account || policyError.value) return
  const target = props.account
  try {
    await ElMessageBox.confirm(
      `将修改账号 ${target.username ?? ''} @ ${target.ip ?? ''} 在主机上的登录密码（不只是平台记录），` +
        '旧密码立即失效；平台记录会自动同步为新值，平台自身的登录密码不受影响。请确认已留存新密码。',
      '确认修改密码',
      { type: 'warning', confirmButtonText: '确认修改', cancelButtonText: '取消' }
    )
  } catch {
    return // 用户取消, 不是错误
  }

  submitting.value = true
  try {
    const task = await changePasswordSingle(target.id, normalized.value)
    ElMessage.success(`已提交改密任务：${task.id}`)
    emit('update:modelValue', false)
    emit('submitted', task)
  } catch (e) {
    handle(e)
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.cp-dialog__target {
  margin-bottom: 12px;
}

.cp-dialog__form {
  margin-bottom: 4px;
}

.cp-dialog__error {
  color: var(--el-color-danger);
  font-size: 12px;
  line-height: 1.6;
  margin-top: 4px;
}

.cp-dialog__hint {
  color: var(--sp-text-secondary, var(--el-text-color-secondary));
  font-size: 12px;
  line-height: 1.6;
  margin-top: 4px;
}

</style>

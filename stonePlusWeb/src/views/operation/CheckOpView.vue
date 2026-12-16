<template>
  <PageHeader
    title="SSH账号登录校验"
    subtitle="选择账号范围，验证账号能否正常登录主机"
  />

  <div class="page-body">
    <el-radio-group
      v-model="scope"
      size="large"
      class="scope-tabs"
    >
      <el-radio-button value="single">
        单个账号
      </el-radio-button>
      <el-radio-button value="batch">
        批量账号
      </el-radio-button>
      <el-radio-button value="all">
        全量账号
      </el-radio-button>
    </el-radio-group>

    <el-card
      shadow="never"
      class="op-card"
    >
      <!-- 单个 -->
      <template v-if="scope === 'single'">
        <el-form
          label-width="120px"
          style="max-width: 600px"
        >
          <el-form-item label="目标账号">
            <el-select
              v-model="singleAccountId"
              filterable
              placeholder="选择账号"
              style="width: 100%"
            >
              <el-option
                v-for="a in accounts"
                :key="a.id"
                :value="a.id"
                :label="`${a.username} @ ${a.ip}${a.hostname ? ' (' + a.hostname + ')' : ''}`"
              />
            </el-select>
          </el-form-item>
        </el-form>
      </template>

      <!-- 批量 -->
      <template v-else-if="scope === 'batch'">
        <el-form label-width="120px">
          <el-form-item label="选择账号">
            <el-transfer
              v-model="batchAccountIds"
              :data="transferAccounts"
              filterable
              :titles="['未选', '已选']"
              :button-texts="['移除', '添加']"
              :format="{ noChecked: '${total}', hasChecked: '${checked}/${total}' }"
              style="height: 400px"
            />
          </el-form-item>
          <el-form-item label="主机状态过滤">
            <el-select
              v-model="batchHostStatus"
              clearable
              placeholder="不限"
              style="width: 200px"
            >
              <el-option
                v-for="(meta, key) in HOST_STATUS_META"
                :key="key"
                :label="meta.label"
                :value="key"
              />
            </el-select>
          </el-form-item>
        </el-form>
      </template>

      <!-- 全量 -->
      <template v-else>
        <el-form label-width="120px">
          <el-form-item label="主机状态过滤">
            <el-select
              v-model="allHostStatus"
              clearable
              placeholder="不限（所有账号）"
              style="width: 200px"
            >
              <el-option
                v-for="(meta, key) in HOST_STATUS_META"
                :key="key"
                :label="meta.label"
                :value="key"
              />
            </el-select>
          </el-form-item>
          <el-alert
            type="info"
            :closable="false"
            show-icon
            style="max-width: 600px"
          >
            全量 SSH账号登录校验会对所有符合状态条件的账号发起连接，请在业务低峰期使用。
          </el-alert>
        </el-form>
      </template>
    </el-card>

    <div class="submit-bar">
      <el-button
        type="primary"
        size="large"
        :loading="submitting"
        @click="onSubmit"
      >
        提交 SSH账号登录校验任务
      </el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import { pageAccounts, checkSshSingle, checkSshBatch, checkSshAll } from '@/api/account'
import { HOST_STATUS_META, type HostStatus } from '@/constants/enums'
import type { AccountDetailVO } from '@/api'

const router = useRouter()
const submitting = ref(false)
const accounts = ref<AccountDetailVO[]>([])
const scope = ref<'single' | 'batch' | 'all'>('single')

const singleAccountId = ref('')
const transferAccounts = computed(() =>
  accounts.value.map((a) => ({
    key: a.id,
    label: `${a.username} @ ${a.ip}${a.hostname ? ' (' + a.hostname + ')' : ''}`
  }))
)
const batchAccountIds = ref<string[]>([])
const batchHostStatus = ref<HostStatus | ''>('')
const allHostStatus = ref<HostStatus | ''>('')

async function loadAccounts() {
  const r = await pageAccounts({ current: 1, size: 500 })
  accounts.value = r.records
}

async function onSubmit() {
  submitting.value = true
  try {
    let taskId: string
    if (scope.value === 'single') {
      if (!singleAccountId.value) {
        ElMessage.warning('请选择账号')
        return
      }
      const r = await checkSshSingle(singleAccountId.value)
      taskId = r.id
    } else if (scope.value === 'batch') {
      if (!batchAccountIds.value.length) {
        ElMessage.warning('请至少选择一个账号')
        return
      }
      const r = await checkSshBatch({
        accountIds: batchAccountIds.value,
        hostStatusFilter: batchHostStatus.value || undefined
      })
      taskId = r.id
    } else {
      const r = await checkSshAll({
        hostStatusFilter: allHostStatus.value || undefined
      })
      taskId = r.id
    }
    ElMessage.success(`已提交 SSH账号登录校验任务：${taskId}`)
    router.push({ path: `/task/${taskId}`, query: { from: 'op-check' } })
  } catch (e) {
    // 后端 message 已含原因 (例如 "无可处理账号"), 直接展示;
    // 非 Error 类型兜底, 避免 axios reject 字符串/对象时崩溃
    ElMessage.error(e instanceof Error ? e.message : '提交失败')
  } finally {
    submitting.value = false
  }
}

onMounted(loadAccounts)
</script>

<style scoped>
.scope-tabs,
.op-card {
  margin-bottom: var(--sp-space-4);
}

.submit-bar {
  display: flex;
  justify-content: center;
  padding: var(--sp-space-6);
}
</style>

<template>
  <PageHeader
    title="SSH账号密码延期"
    subtitle="选择账号范围，重置远端系统中的密码过期时间"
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
                :label="`${a.username} @ ${a.ip}`"
              />
            </el-select>
          </el-form-item>
        </el-form>
      </template>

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

      <template v-else>
        <el-form label-width="120px">
          <el-form-item label="主机状态过滤">
            <el-select
              v-model="allHostStatus"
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
    </el-card>

    <div class="submit-bar">
      <el-button
        type="primary"
        size="large"
        :loading="submitting"
        @click="onSubmit"
      >
        提交 SSH账号密码延期任务
      </el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import { pageAccounts, resetExpirySingle, resetExpiryBatch, resetExpiryAll } from '@/api/account'
import { HOST_STATUS_META, type HostStatus } from '@/constants/enums'
import type { AccountDetailVO } from '@/api'

const router = useRouter()
const submitting = ref(false)
const accounts = ref<AccountDetailVO[]>([])
const scope = ref<'single' | 'batch' | 'all'>('single')

const singleAccountId = ref('')
const transferAccounts = computed(() =>
  accounts.value.map((a) => ({ key: a.id, label: `${a.username} @ ${a.ip}` }))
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
      const r = await resetExpirySingle(singleAccountId.value)
      taskId = r.id
    } else if (scope.value === 'batch') {
      if (!batchAccountIds.value.length) {
        ElMessage.warning('请至少选择一个账号')
        return
      }
      const r = await resetExpiryBatch({
        accountIds: batchAccountIds.value,
        hostStatusFilter: batchHostStatus.value || undefined
      })
      taskId = r.id
    } else {
      const r = await resetExpiryAll({
        hostStatusFilter: allHostStatus.value || undefined
      })
      taskId = r.id
    }
    ElMessage.success(`已提交 SSH账号密码延期任务：${taskId}`)
    router.push({ path: `/task/${taskId}`, query: { from: 'op-reset-expiry' } })
  } catch (e) {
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

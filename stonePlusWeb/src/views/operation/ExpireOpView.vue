<template>
  <PageHeader
    title="SSH账号过期时间查询"
    subtitle="选择账号范围，查询远端系统中的密码有效期"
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
        提交 SSH账号过期时间查询任务
      </el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import { pageAccounts, getExpireTimeSingle, getExpireTimeBatch, getExpireTimeAll } from '@/api/account'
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
      const r = await getExpireTimeSingle(singleAccountId.value)
      taskId = r.id
    } else if (scope.value === 'batch') {
      if (!batchAccountIds.value.length) {
        ElMessage.warning('请至少选择一个账号')
        return
      }
      const r = await getExpireTimeBatch({
        accountIds: batchAccountIds.value,
        hostStatusFilter: batchHostStatus.value || undefined
      })
      taskId = r.id
    } else {
      const r = await getExpireTimeAll({
        hostStatusFilter: allHostStatus.value || undefined
      })
      taskId = r.id
    }
    ElMessage.success(`已提交 SSH账号过期时间查询任务：${taskId}`)
    router.push({ path: `/task/${taskId}`, query: { from: 'op-expire' } })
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

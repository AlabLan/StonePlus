<template>
  <PageHeader
    title="主机信息采集"
    subtitle="选择目标范围，通过 SSH 获取主机硬件和系统信息"
  />

  <div class="page-body">
    <el-radio-group
      v-model="scope"
      size="large"
      class="scope-tabs"
    >
      <el-radio-button value="single">
        单台
      </el-radio-button>
      <el-radio-button value="batch">
        批量
      </el-radio-button>
      <el-radio-button value="all">
        全量
      </el-radio-button>
    </el-radio-group>

    <el-card
      shadow="never"
      class="op-card"
    >
      <!-- ============== 单台 ============== -->
      <template v-if="scope === 'single'">
        <el-form
          label-width="120px"
          style="max-width: 600px"
        >
          <el-form-item label="目标主机">
            <el-select
              v-model="singleHostId"
              placeholder="选择主机（含未采集/采集失败）"
              filterable
              style="width: 100%"
            >
              <el-option
                v-for="h in hosts"
                :key="h.id"
                :value="h.id"
                :label="hostLabel(h)"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="执行账号（可选）">
            <el-select
              v-model="singleAccountId"
              placeholder="自动选最佳账号"
              clearable
              style="width: 100%"
            >
              <el-option
                v-for="a in singleAccounts"
                :key="a.id"
                :value="a.id"
                :label="`${a.username} (${a.accountType})`"
              />
            </el-select>
            <div class="hint">
              不指定时，系统将自动选择可用账号
            </div>
          </el-form-item>
        </el-form>
      </template>

      <!-- ============== 批量 ============== -->
      <template v-else-if="scope === 'batch'">
        <el-form label-width="120px">
          <el-form-item label="选择主机">
            <el-transfer
              v-model="batchHostIds"
              :data="transferHosts"
              filterable
              :titles="['未选', '已选']"
              :button-texts="['移除', '添加']"
              :format="{ noChecked: '${total}', hasChecked: '${checked}/${total}' }"
              style="height: 400px"
            />
          </el-form-item>
          <el-form-item label="状态过滤">
            <el-select
              v-model="batchStatus"
              placeholder="不限"
              clearable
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

      <!-- ============== 全量 ============== -->
      <template v-else>
        <el-form label-width="120px">
          <el-form-item label="状态过滤">
            <el-select
              v-model="allStatus"
              placeholder="不限（所有启用主机）"
              clearable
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
            全量采集会对所有符合状态条件的主机发起 SSH 连接，请在业务低峰期使用。
          </el-alert>
        </el-form>
      </template>
    </el-card>

    <div class="submit-bar">
      <el-button
        :loading="submitting"
        type="primary"
        size="large"
        @click="onSubmit"
      >
        提交采集任务
      </el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import { collectHostInfoSingle, collectHostInfoBatch, collectHostInfoAll } from '@/api/host'
import { pageAccounts } from '@/api/account'
import { useHostOptions } from '@/composables/useOptions'
import type { HostOption } from '@/api/options'
import { HOST_STATUS_META, type HostStatus } from '@/constants/enums'
import type { AccountDetailVO } from '@/api'

const router = useRouter()
const submitting = ref(false)

// 可采集主机 = UNVERIFIED/VERIFIED/FAILED (排除 DISABLED) — OPTIONS 通道 scope=COLLECTABLE;
// FAILED 机器也应可选: 采集失败不代表不可达, 需要重采修复
const { items: hosts } = useHostOptions('COLLECTABLE')
const scope = ref<'single' | 'batch' | 'all'>('single')

const singleHostId = ref<string>('')
const singleAccountId = ref<string>('')
const singleAccounts = ref<AccountDetailVO[]>([])

const transferHosts = computed(() =>
  hosts.value.map((h) => ({
    key: h.id,
    label: hostLabel(h),
    disabled: false
  }))
)
const batchHostIds = ref<string[]>([])
const batchStatus = ref<HostStatus | ''>('')

const allStatus = ref<HostStatus | ''>('')

/** 主机下拉标签: ip (hostname) + 非 VERIFIED 时附加状态 (UNVERIFIED/FAILED); 投影 ip←label / hostname←subLabel */
function hostLabel(h: HostOption): string {
  const base = `${h.label}${h.subLabel ? ` (${h.subLabel})` : ''}`
  if (!h.status || h.status === 'VERIFIED') return base
  const meta = (HOST_STATUS_META as Record<string, { label: string }>)[h.status]
  return `${base} [${meta?.label ?? h.status}]`
}

async function loadSingleAccounts() {
  if (!singleHostId.value) {
    singleAccounts.value = []
    return
  }
  const r = await pageAccounts({ current: 1, size: 50 }, { hostId: singleHostId.value })
  singleAccounts.value = r.records
}

async function onSubmit() {
  submitting.value = true
  try {
    let taskId: string
    if (scope.value === 'single') {
      if (!singleHostId.value) {
        ElMessage.warning('请选择主机')
        return
      }
      const r = await collectHostInfoSingle(singleHostId.value, singleAccountId.value || undefined)
      taskId = r.id
    } else if (scope.value === 'batch') {
      if (!batchHostIds.value.length) {
        ElMessage.warning('请至少选择一台主机')
        return
      }
      const r = await collectHostInfoBatch({
        hostIds: batchHostIds.value,
        hostStatusFilter: batchStatus.value || undefined
      })
      taskId = r.id
    } else {
      const r = await collectHostInfoAll({
        hostStatusFilter: allStatus.value || undefined
      })
      taskId = r.id
    }
    ElMessage.success(`已提交主机信息采集任务：${taskId}`)
    router.push({ path: `/task/${taskId}`, query: { from: 'op-collect' } })
  } catch (e) {
    // 后端 message 已含原因 (例如 "无可处理主机"), 直接展示;
    // 非 Error 类型兜底, 避免 axios reject 字符串/对象时崩溃
    ElMessage.error(e instanceof Error ? e.message : '提交失败')
  } finally {
    submitting.value = false
  }
}

// 单台主机变更时, 清账号列表 + 重拉账号
watch(singleHostId, () => {
  singleAccountId.value = ''
  loadSingleAccounts()
})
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

.hint {
  margin-top: var(--sp-space-1);
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-xs);
}
</style>

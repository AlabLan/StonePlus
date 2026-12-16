<template>
  <span class="account-check-status">
    <template v-if="hasCheck">
      <StatusTag
        :value="account?.lastCheckResult"
        :meta-map="CHECK_RESULT_META"
      />
      <StatusTag
        v-if="account?.lastCheckCategory"
        :value="account.lastCheckCategory"
        :meta-map="FAILURE_CATEGORY_META"
      />
    </template>
    <span
      v-else
      class="muted"
    >未校验</span>
  </span>
</template>

<script setup lang="ts">
/**
 * 账号 SSH 登录校验状态 — 全站唯一口径（账号清单页 / 账号详情页 / 临期账号页 / 服务引用账号页共用）。
 *
 * <p>呈现 = 结果 StatusTag(CHECK_RESULT_META) + 失败分类 StatusTag(FAILURE_CATEGORY_META)；
 * 两段式与任务详情页/账号详情页历史表保持一致，失败分类一律中文映射，不再显示 AUTH_FAIL 等原始枚举串。
 *
 * <p>「未校验」判定与账号清单页一致：以 lastCheckTime 是否存在为准（non_null 序列化下字段可能缺失）。
 * 不把未知伪装成正常。
 */
import { computed } from 'vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { CHECK_RESULT_META, FAILURE_CATEGORY_META } from '@/constants/enums'
import type { AccountDetailVO } from '@/api/account'

const props = defineProps<{
  account: AccountDetailVO | null | undefined
}>()

const hasCheck = computed(() => !!props.account?.lastCheckTime)
</script>

<style scoped>
.account-check-status {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.muted {
  color: var(--sp-text-muted);
}
</style>

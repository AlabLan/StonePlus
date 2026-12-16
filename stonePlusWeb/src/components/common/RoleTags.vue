<template>
  <span class="role-tags">
    <el-tag
      v-if="codes.length === 0"
      type="info"
      size="small"
      effect="plain"
      class="role-tags__tag"
    >
      未绑定角色
    </el-tag>
    <template v-else>
      <el-tag
        v-for="code in visible"
        :key="code"
        :type="roleTagType(code)"
        size="small"
        class="role-tags__tag"
      >
        {{ roleDisplayName(code) }}
      </el-tag>
      <el-popover
        v-if="hidden.length"
        trigger="hover"
        placement="top-start"
        :width="280"
      >
        <template #reference>
          <el-tag
            type="info"
            size="small"
            effect="plain"
            class="role-tags__tag role-tags__more"
          >
            等{{ codes.length }}个
          </el-tag>
        </template>
        <div class="role-tags__popover">
          <el-tag
            v-for="code in codes"
            :key="code"
            :type="roleTagType(code)"
            size="small"
            class="role-tags__tag"
          >
            {{ roleDisplayName(code) }}
          </el-tag>
        </div>
      </el-popover>
    </template>
  </span>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { roleDisplayName, roleTagType } from '@/constants/roles'

/**
 * 角色 tags — roles[] 通用展示 (顶栏 / 用户列表 / 会话列表 / 个人中心 / 待审批页).
 * <p>空数组显示「未绑定角色」; 超过 {@link max} 个折叠为「首个 + 等N个」(hover 弹层看全部).
 * 展示名走 {@code constants/roles.ts} 预设投影, 自定义角色 fallback 原始 code.
 */
const props = withDefaults(
  defineProps<{
    /** 角色码集 (null/undefined 视为空; readonly 兼容 store getter). */
    codes: readonly string[] | null | undefined
    /** 直接展示的最大个数 (其余折叠进「等N个」弹层); undefined = 全展示. */
    max?: number
  }>(),
  { max: undefined }
)

const codes = computed(() => props.codes ?? [])
const limit = computed(() => props.max ?? Number.POSITIVE_INFINITY)
const visible = computed(() => codes.value.slice(0, limit.value))
const hidden = computed(() => codes.value.slice(limit.value))
</script>

<style scoped>
.role-tags {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
}

.role-tags__more {
  cursor: default;
}

.role-tags__popover {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
}
</style>

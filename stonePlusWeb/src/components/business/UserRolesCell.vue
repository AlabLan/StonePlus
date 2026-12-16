<template>
  <el-popover
    trigger="hover"
    placement="right-start"
    :width="360"
    popper-class="user-roles-cell__popover"
    @before-enter="ensureLoaded"
    @show="ensureLoaded"
  >
    <template #reference>
      <span class="user-roles-cell">
        <RoleTags :codes="user.roles" />
      </span>
    </template>
    <div class="user-roles-cell__panel">
      <div class="user-roles-cell__title">
        {{ user.username }} · 继承后实际权限
        <span
          v-if="viaChain.length"
          class="muted"
        >(链: {{ viaChain.join(' → ') }})</span>
      </div>
      <div
        v-if="loading"
        class="user-roles-cell__state"
      >
        加载中…
      </div>
      <el-alert
        v-else-if="error"
        type="warning"
        :closable="false"
        :title="error"
      />
      <template v-else-if="groups.length">
        <div
          v-for="g in groups"
          :key="g.name"
          class="user-roles-cell__group"
        >
          <div class="user-roles-cell__group-name">
            {{ g.name }}
          </div>
          <el-tag
            v-for="p in g.points"
            :key="p.permCode"
            size="small"
            type="success"
            effect="plain"
            class="user-roles-cell__point"
          >
            {{ p.name }}
          </el-tag>
        </div>
      </template>
      <div
        v-else
        class="user-roles-cell__state"
      >
        无任何生效权限点 (零权限账户)
      </div>
    </div>
  </el-popover>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import RoleTags from '@/components/common/RoleTags.vue'
import * as permApi from '@/api/permission'
import type { EffectivePointVO, EffectiveResponse } from '@/api/permission'
import type { UserVO } from '@/api/admin'

/**
 * 用户列表「角色」列单元格 — 角色 tags + hover 弹层显示继承后完整权限摘要.
 * <p>摘要调 {@code GET /admin/permission/effective?userId=} (PUBLISHED 生效口径);
 * <b>每用户只拉一次</b> (模块级缓存 Map, 会话内复用, 重复 hover 零请求).
 */

/** per-user 一次性缓存 (数据与 error 都缓存 — 失败不假阳性重试风暴). */
interface CacheEntry {
  data?: EffectiveResponse
  error?: string
}
const summaryCache = new Map<string, Promise<CacheEntry>>()

function fetchOnce(userId: string): Promise<CacheEntry> {
  const hit = summaryCache.get(userId)
  if (hit) return hit
  const p = permApi
    .getEffective(userId, 'PUBLISHED')
    .then((data) => ({ data }) as CacheEntry)
    .catch((e: unknown) => ({ error: (e as { message?: string })?.message ?? '权限摘要加载失败' }) as CacheEntry)
  summaryCache.set(userId, p)
  return p
}

const props = defineProps<{ user: UserVO }>()

const loading = ref(false)
const loaded = ref(false)
const error = ref<string | null>(null)
const effective = ref<EffectiveResponse | null>(null)

async function ensureLoaded() {
  if (loaded.value || loading.value) return
  loading.value = true
  const entry = await fetchOnce(props.user.id)
  loading.value = false
  loaded.value = true
  if (entry.error) {
    error.value = entry.error
  } else {
    effective.value = entry.data ?? null
  }
}

const viaChain = computed(() => effective.value?.viaChain ?? [])

interface Group {
  name: string
  points: EffectivePointVO[]
}

const groups = computed<Group[]>(() => {
  const pts = (effective.value?.points ?? []).filter((p) => p.allowed)
  const byGroup = new Map<string, EffectivePointVO[]>()
  for (const p of pts) {
    const key = p.group || '其他'
    if (!byGroup.has(key)) byGroup.set(key, [])
    byGroup.get(key)!.push(p)
  }
  return [...byGroup.entries()].map(([name, points]) => ({ name, points }))
})
</script>

<style scoped>
.user-roles-cell {
  display: inline-flex;
}

.user-roles-cell__panel {
  max-height: 320px;
  overflow: auto;
}

.user-roles-cell__title {
  margin-bottom: var(--sp-space-2);
  font-weight: 600;
  color: var(--sp-text-primary);
}

.user-roles-cell__state {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}

.user-roles-cell__group {
  margin-bottom: var(--sp-space-2);
}

.user-roles-cell__group-name {
  margin-bottom: 4px;
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-secondary);
}

.user-roles-cell__point {
  margin: 0 4px 4px 0;
}

.muted {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-xs);
  font-weight: 400;
}
</style>

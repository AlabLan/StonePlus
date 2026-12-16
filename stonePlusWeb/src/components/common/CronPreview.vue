<template>
  <div class="cron-preview">
    <div
      v-if="!expression"
      class="cron-preview__empty"
    >
      请输入 cron 表达式
    </div>
    <div
      v-else-if="error"
      class="cron-preview__error"
    >
      解析失败: {{ error }}
    </div>
    <el-table
      v-else
      :data="rows"
      size="small"
      class="cron-preview__table"
      :show-header="true"
      :border="false"
      stripe
      style="width: 100%"
    >
      <el-table-column
        label="#"
        width="48"
        align="center"
      >
        <template #default="{ $index }">
          <span class="cron-preview__idx">{{ $index + 1 }}</span>
        </template>
      </el-table-column>
      <el-table-column
        :label="`业务时区 (${safeCronTimezone})`"
        min-width="200"
      >
        <template #default="{ row }">
          <span class="cron-preview__time cron-preview__time--cron">{{ row.cronTime }}</span>
        </template>
      </el-table-column>
      <el-table-column
        :label="`当前显示 (${safeDisplayTimezone})`"
        min-width="200"
      >
        <template #default="{ row }">
          <span
            class="cron-preview__time"
            :class="{ 'cron-preview__time--display': showDualTimezone }"
          >{{ row.displayTime }}</span>
        </template>
      </el-table-column>
    </el-table>
  </div>
</template>

<script setup lang="ts">
/**
 * cron 实时预览 — 展示给定 Quartz cron 表达式未来 N 次触发时间.
 *
 * <p>双列对照 (始终展示, 同时区也不合并): 同一个 UTC 时刻, 同时显示
 * <ul>
 *   <li>列 1 (业务时区): cron 字段解释时区下的当地时间 = 业务实际触发时间</li>
 *   <li>列 2 (当前显示): 顶栏当前显示时区下的当地时间 = 用户看到的视角</li>
 * </ul>
 * 同时区时两列内容相同, 但表头明确标两个时区, 让运维一眼看清"业务时区"与"显示时区"的解耦关系.
 *
 * <p>为什么需要双列: cron 解释时区由调度创建者决定 (默认 Asia/Shanghai),
 * 与顶栏"用户当前所在地时区" (useSettingsStore.timezone) 解耦.
 * 切换顶栏时区只影响"显示", 不影响"触发". 同一时刻的两种时区表示, 帮运维看清差异.
 */
import { computed } from 'vue'
import { nextFireTimes, formatFireTime } from '@/utils/quartzCron'
import { useSettingsStore } from '@/stores/settings'
import { DEFAULT_TIMEZONE } from '@/constants/timezones'

const props = withDefaults(
  defineProps<{
    /** Quartz cron 表达式 (6 或 7 段) */
    expression: string
    /** 预览条数, 默认 5 */
    count?: number
    /**
     * 业务时区 (cron 字段解释时区, 必填).
     * <p>与后端 {@code ScheduleSyncService.register} 里的 {@code row.getTimezone()} 一致;
     * 决定 "列 1" 展示的业务实际触发时间.
     */
    cronTimezone: string
    /**
     * 展示用时区 (顶栏当前时区), 默认从 useSettingsStore.timezone 取.
     * <p>决定 "列 2" 展示的用户当前视角时间.
     */
    displayTimezone?: string
  }>(),
  { count: 5, displayTimezone: undefined }
)

const settings = useSettingsStore()

const safeCronTimezone = computed(() => props.cronTimezone || DEFAULT_TIMEZONE)
const safeDisplayTimezone = computed(
  () => props.displayTimezone ?? settings.timezone ?? DEFAULT_TIMEZONE
)
// 用于样式: 两个时区不同时弱化右列; 相同时不强弱化, 视觉上同权重
const showDualTimezone = computed(
  () => safeCronTimezone.value !== safeDisplayTimezone.value
)

const result = computed(() =>
  nextFireTimes(props.expression, props.count, {
    timezone: safeCronTimezone.value
  })
)

interface PreviewRow {
  cronTime: string
  displayTime: string
}

const rows = computed<PreviewRow[]>(() => {
  if (!result.value.ok) return []
  return result.value.times.map((d) => ({
    cronTime: formatFireTime(d, safeCronTimezone.value),
    displayTime: formatFireTime(d, safeDisplayTimezone.value)
  }))
})

const error = computed(() => (result.value.ok ? '' : result.value.error))
</script>

<style scoped>
.cron-preview {
  border: 1px solid var(--sp-border-color);
  border-radius: var(--sp-radius-md);
  background: var(--sp-bg-card);
  padding: 4px 0;
  font-size: var(--sp-font-size-sm);
}

/* 表头强化: 时区标识看得清 */
.cron-preview__table :deep(.el-table__header-wrapper) th {
  background: var(--sp-bg-soft);
  color: var(--sp-text-secondary);
  font-weight: 600;
  font-size: var(--sp-font-size-xs);
}

.cron-preview__empty,
.cron-preview__error {
  color: var(--sp-text-muted);
  padding: 12px 16px;
  font-size: var(--sp-font-size-xs);
  text-align: center;
}

.cron-preview__error {
  color: var(--sp-danger, #f56c6c);
}

.cron-preview__idx {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  border-radius: 10px;
  background: var(--sp-bg-soft);
  border: 1px solid var(--sp-border-color);
  font-size: 10px;
  color: var(--sp-text-muted);
  font-family: var(--sp-font-mono, 'SFMono-Regular', Menlo, monospace);
}

.cron-preview__time {
  font-family: var(--sp-font-mono, 'SFMono-Regular', Menlo, monospace);
  font-size: var(--sp-font-size-xs);
  white-space: nowrap;
  letter-spacing: 0.02em;
}

/* 左列 (业务时区): 主, 加粗 */
.cron-preview__time--cron {
  color: var(--sp-text-primary);
  font-weight: 500;
}

/* 右列 (顶栏显示): 不同时区时弱化, 让左列突出 */
.cron-preview__time--display {
  color: var(--sp-text-muted);
}
</style>

<template>
  <el-tooltip
    content="调整页面时间的显示时区"
    placement="bottom"
  >
    <el-select
      :model-value="settings.timezone"
      aria-label="显示时区"
      class="timezone-picker"
      @update:model-value="settings.setTimezone"
    >
      <template #prefix>
        <el-icon><Clock /></el-icon>
      </template>
      <el-option
        v-for="tz in TIMEZONES"
        :key="tz.value"
        :label="tz.label"
        :value="tz.value"
      />
    </el-select>
  </el-tooltip>
</template>

<script setup lang="ts">
import { Clock } from '@element-plus/icons-vue'
import { useSettingsStore } from '@/stores/settings'
import { TIMEZONES } from '@/constants/timezones'

const settings = useSettingsStore()
</script>

<style scoped>
.timezone-picker {
  width: 184px;
}

@media (max-width: 768px) {
  .timezone-picker {
    width: 148px;
  }
}
</style>

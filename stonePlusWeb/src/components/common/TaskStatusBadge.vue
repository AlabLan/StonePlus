<template>
  <el-tag
    :type="meta?.tagType ?? 'info'"
    effect="plain"
    size="small"
  >
    <el-icon
      v-if="isRunning"
      class="rotating"
      :size="16"
    >
      <Loading />
    </el-icon>
    <el-icon v-else-if="isSuccess">
      <CircleCheck />
    </el-icon>
    <el-icon v-else-if="isFailed">
      <CircleClose />
    </el-icon>
    <el-icon v-else-if="status === 'CANCELLED'">
      <CircleClose />
    </el-icon>
    {{ meta?.label ?? status }}
  </el-tag>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { Loading, CircleCheck, CircleClose } from '@element-plus/icons-vue'
import { TASK_STATUS_META, type TaskStatus } from '@/constants/enums'

const props = defineProps<{ status: TaskStatus | string }>()

const meta = computed(() => TASK_STATUS_META[props.status as TaskStatus])
const isRunning = computed(() => props.status === 'PENDING' || props.status === 'RUNNING')
const isSuccess = computed(() => props.status === 'SUCCESS' || props.status === 'PARTIAL')
const isFailed = computed(() => props.status === 'FAILED')
</script>

<style scoped>
.rotating {
  animation: rotate 1.4s linear infinite;
  margin-right: 2px;
}
@keyframes rotate {
  to {
    transform: rotate(360deg);
  }
}
.el-icon {
  margin-right: 2px;
}
</style>

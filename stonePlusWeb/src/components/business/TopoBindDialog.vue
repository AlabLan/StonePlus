<template>
  <el-dialog
    :model-value="modelValue"
    title="调整服务集"
    width="480px"
    :close-on-click-modal="false"
    @update:model-value="(v: boolean) => emit('update:modelValue', v)"
    @open="onOpen"
  >
    <div class="cur">
      当前归属：<el-tag
        size="small"
        type="info"
      >
        {{ currentServiceName || '—' }}
      </el-tag>
    </div>
    <div class="form-label req">
      目标服务集 *
    </div>
    <el-select
      v-model="serviceId"
      filterable
      placeholder="请选择服务集"
      style="width: 100%"
    >
      <el-option
        v-for="s in serviceItems"
        :key="s.id"
        :label="s.label"
        :value="s.id"
      >
        <span>{{ s.label }}</span>
        <span class="opt-sub">{{ categoryLabel(s) }}</span>
      </el-option>
    </el-select>
    <el-alert
      type="info"
      :closable="false"
      class="form-note"
      show-icon
    >
      <template #title>
        调整只更换所属服务集，所在集群保持不变。批量加入请用「批量加入」页（从服务集详情页或清单批量栏进入）。
      </template>
    </el-alert>
    <template #footer>
      <el-button @click="close">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="submitting"
        @click="submit"
      >
        确认调整
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { updateTopoInstance } from '@/api/topo'
import { queryOptions, type OptionItem } from '@/api/options'
import { TOPO_SERVICE_CATEGORY_META, type TopoServiceCategory } from '@/constants/enums'
import { useErrorHandler } from '@/composables/useErrorHandler'

/**
 * 调整服务集对话框 (单实例换归属, 所在集群不动).
 * <p>
 * 「加入服务集 / 加入集群」的批量选实例已上移到 /topo/bind-batch 大页面 (两动作拆分),
 * 本组件只服务清单「更多 → 调整服务集」这一个入口.
 */
const props = defineProps<{
  modelValue: boolean
  /** 拓扑实例 id (topo_instance.id) */
  instanceId: string
  /** 当前服务集名 (展示用) */
  currentServiceName?: string
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  /** 调整成功后触发 (父页面刷新数据) */
  (e: 'bound'): void
}>()

const { handle } = useErrorHandler()
const submitting = ref(false)
const serviceId = ref('')
const serviceItems = ref<OptionItem<{ category?: string | null }>[]>([])

const categoryLabel = (s: OptionItem<{ category?: string | null }>) => {
  const cat = s.attrs?.category as TopoServiceCategory | undefined
  return cat ? TOPO_SERVICE_CATEGORY_META[cat]?.label ?? cat : ''
}

const onOpen = () => {
  serviceId.value = ''
  void loadOptions()
}

const loadOptions = async () => {
  try {
    serviceItems.value = await queryOptions<{ category?: string | null }>('topo-service')
  } catch (e) {
    handle(e)
  }
}

const submit = async () => {
  if (!serviceId.value) {
    ElMessage.warning('请选择目标服务集')
    return
  }
  submitting.value = true
  try {
    await updateTopoInstance(props.instanceId, { serviceId: serviceId.value })
    ElMessage.success('已调整所属服务集')
    close()
    emit('bound')
  } catch (e) {
    handle(e)
  } finally {
    submitting.value = false
  }
}

const close = () => emit('update:modelValue', false)
</script>

<style scoped>
.cur {
  margin-bottom: 4px;
  font-size: 13px;
}
.form-label {
  margin: 14px 0 5px;
  font-size: 12.5px;
  color: var(--el-text-color-secondary);
}
.form-label.req {
  color: var(--el-text-color-regular);
}
.form-note {
  margin-top: 12px;
}
.opt-sub {
  float: right;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  margin-left: 12px;
}
</style>

<template>
  <el-dialog
    :model-value="modelValue"
    title="调整所在集群"
    width="480px"
    :close-on-click-modal="false"
    @update:model-value="(v: boolean) => emit('update:modelValue', v)"
    @open="onOpen"
  >
    <div
      v-if="instance"
      class="cur"
    >
      <b>{{ instance.processName }}</b>
      <span class="mono">{{ instance.ip }}</span>
    </div>
    <el-select
      v-model="clusterIds"
      multiple
      filterable
      style="width: 100%"
      placeholder="选择该实例所在的集群"
    >
      <el-option
        v-for="c in clusterItems"
        :key="c.id"
        :label="c.label"
        :value="c.id"
      />
    </el-select>
    <div class="form-note">
      提交时按当前勾选计算增减，不会产生重复记录；一个实例可在多个集群共存（共享中间件）。
    </div>
    <template #footer>
      <el-button @click="close">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="submitting"
        @click="submit"
      >
        保存
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { addTopoMemberships, removeTopoMembership, type TopoInstanceVO } from '@/api/topo'
import { useOptions } from '@/composables/useOptions'
import { useErrorHandler } from '@/composables/useErrorHandler'

/**
 * 调整所在集群对话框 (membership 增删, 单实例): 多选集群 → 按勾选差量 add / remove。
 * 所在集群是「位置登记」, 与「调整服务集」(TopoBindDialog, 归属登记) 是两类动作;
 * 详情页实例表 / 共享实例表统一走本组件。
 */
const props = defineProps<{
  modelValue: boolean
  /** 拓扑实例 (取 id + 展示 + 当前 clusterIds 作为基线) */
  instance: TopoInstanceVO | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  /** 差量提交成功后触发 (父级刷新数据) */
  (e: 'changed'): void
}>()

const { handle } = useErrorHandler()
const { items: clusterItems } = useOptions('topo-cluster')
const submitting = ref(false)
const clusterIds = ref<string[]>([])

const onOpen = () => {
  clusterIds.value = props.instance ? [...(props.instance.clusterIds ?? [])] : []
}

const submit = async () => {
  const it = props.instance
  if (!it) return
  const before = new Set(it.clusterIds ?? [])
  const after = new Set(clusterIds.value)
  const added = clusterIds.value.filter((id) => !before.has(id))
  const removed = (it.clusterIds ?? []).filter((id) => !after.has(id))
  if (!added.length && !removed.length) {
    close()
    return
  }
  submitting.value = true
  try {
    if (added.length) await addTopoMemberships(it.id!, { clusterIds: added })
    const results = await Promise.allSettled(removed.map((cid) => removeTopoMembership(it.id!, cid)))
    const failed = results.filter((r) => r.status === 'rejected').length
    if (failed) ElMessage.warning(`部分移出失败 (${failed})`)
    else {
      const parts = [
        added.length ? `加入 ${added.length} 个集群` : '',
        removed.length ? `移出 ${removed.length} 个集群` : ''
      ].filter(Boolean).join(' · ')
      ElMessage.success(`所在集群已更新${parts ? '：' + parts : ''}`)
    }
    close()
    emit('changed')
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
  margin-bottom: 10px;
  display: flex;
  gap: 8px;
  align-items: baseline;
}
.mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.form-note {
  margin-top: 12px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  background: var(--el-color-primary-light-9);
  border-radius: 6px;
  padding: 8px 12px;
}
</style>

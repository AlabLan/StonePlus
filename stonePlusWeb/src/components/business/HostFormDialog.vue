<template>
  <el-dialog
    :model-value="modelValue"
    :title="isEdit ? '编辑主机' : '新建主机'"
    width="540px"
    :close-on-click-modal="false"
    @update:model-value="onClose"
    @open="onOpen"
  >
    <el-form
      ref="formRef"
      :model="form"
      :rules="rules"
      label-width="100px"
    >
      <el-form-item
        label="IP"
        prop="ip"
      >
        <el-input
          v-model="form.ip"
          :disabled="isEdit"
          placeholder="如 10.0.1.10"
        />
      </el-form-item>
      <el-form-item
        label="SSH 端口"
        prop="sshPort"
      >
        <el-input-number
          v-model="form.sshPort"
          :min="1"
          :max="65535"
          placeholder="默认 22"
        />
      </el-form-item>
      <el-form-item
        label="操作系统"
        prop="osType"
      >
        <el-select
          v-model="form.osType"
          placeholder="采集前可手动指定"
          clearable
          style="width: 100%"
        >
          <el-option
            label="Linux"
            value="Linux"
          />
          <el-option
            label="Windows"
            value="Windows"
          />
          <el-option
            label="AIX"
            value="AIX"
          />
          <el-option
            label="Other"
            value="Other"
          />
        </el-select>
      </el-form-item>
      <el-form-item
        label="描述"
        prop="description"
      >
        <el-input
          v-model="form.description"
          type="textarea"
          :rows="3"
          placeholder="业务描述 (可选)"
        />
      </el-form-item>
      <el-form-item
        label="标签"
        prop="labelIds"
      >
        <el-select
          v-model="form.labelIds"
          multiple
          placeholder="选择标签"
          style="width: 100%"
        >
          <el-option
            v-for="l in labels"
            :key="l.id"
            :label="l.labelName"
            :value="l.id"
          />
        </el-select>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="onClose">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="saving"
        @click="onSave"
      >
        保存
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { createHost, updateHost, type HostCreateRequest, type HostUpdateRequest } from '@/api/host'
import type { HostVO } from '@/api'

const props = defineProps<{
  modelValue: boolean
  host: HostVO | null
  /** 标签选项 — 只消费 id/labelName (形兼容 HostLabelVO 与 OPTIONS 通道投影映射) */
  labels: { id: string; labelName: string; color?: string | null }[]
}>()

const emit = defineEmits<{
  'update:modelValue': [v: boolean]
  saved: []
}>()

const formRef = ref<FormInstance>()
const saving = ref(false)
const isEdit = computed(() => props.host !== null)

const form = reactive<{
  ip: string
  sshPort?: number
  osType?: string
  description?: string
  labelIds: string[]
}>({
  ip: '',
  labelIds: []
})

const rules: FormRules = {
  ip: [
    { required: true, message: 'IP 必填', trigger: 'blur' },
    { pattern: /^[\w.\-:]+$/, message: 'IP 格式不合法', trigger: 'blur' }
  ]
}

function reset() {
  form.ip = ''
  form.sshPort = undefined
  form.osType = undefined
  form.description = ''
  form.labelIds = []
}

function onOpen() {
  reset()
  if (props.host) {
    form.ip = props.host.ip
    form.sshPort = props.host.sshPort
    form.osType = props.host.osType
    form.description = props.host.description ?? ''
    // 标签回显 (V6 起 HostDetailVO 返回 labelIds; 空数组 = 清空意图可表达)
    form.labelIds = props.host.labelIds ?? []
  }
}

async function onSave() {
  if (!formRef.value) return
  await formRef.value.validate()
  saving.value = true
  try {
    // 全量替换语义: 新建空数组 = 不打标签; 编辑空数组 = 清空已有标签
    const labelIds = form.labelIds
    if (isEdit.value && props.host) {
      const req: HostUpdateRequest = {
        sshPort: form.sshPort,
        description: form.description
      }
      await updateHost(props.host.id, req, labelIds)
      ElMessage.success('已更新')
    } else {
      const req: HostCreateRequest = {
        ip: form.ip,
        sshPort: form.sshPort,
        osType: form.osType,
        description: form.description
      }
      await createHost(req, labelIds)
      ElMessage.success('已创建')
    }
    emit('saved')
    onClose()
  } finally {
    saving.value = false
  }
}

function onClose() {
  emit('update:modelValue', false)
}
</script>

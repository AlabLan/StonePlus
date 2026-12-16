<template>
  <el-tag
    v-if="meta"
    :type="meta.tagType"
    effect="light"
    size="small"
  >
    {{ meta.label }}
  </el-tag>
  <el-tag
    v-else
    type="info"
    effect="plain"
    size="small"
  >
    {{ value ?? '-' }}
  </el-tag>
</template>

<script setup lang="ts" generic="K extends string">
import { computed } from 'vue'

type TagType = 'primary' | 'success' | 'warning' | 'info' | 'danger'

interface Meta {
  label: string
  tagType: TagType
}

const props = defineProps<{
  value: string | null | undefined
  metaMap: Record<string, Meta>
}>()

const meta = computed(() => (props.value ? props.metaMap[props.value] : undefined))
</script>

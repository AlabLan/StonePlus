<template>
  <div
    class="user-avatar"
    :style="style"
    :title="displayName"
    aria-hidden="true"
  >
    {{ initial }}
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

const props = withDefaults(
  defineProps<{
    /** 用户名 — 用于首字母 + 颜色哈希 */
    username: string
    /** 头像直径 (px) */
    size?: number
    /** tooltip 显示名 (缺省 = username) */
    displayName?: string
  }>(),
  { size: 32, displayName: undefined }
)

/**
 * 颜色哈希 — username → HSL 色彩空间.
 * <p>
 * 用确定性哈希保证同 username 同色, 不同 username 大概率异色.
 * hsl(60%, 45%) 平衡亮背景与暗背景下的可读性.
 */
function hashColor(name: string): string {
  let h = 0
  for (let i = 0; i < name.length; i++) {
    h = name.charCodeAt(i) + ((h << 5) - h)
  }
  const hue = Math.abs(h) % 360
  return `hsl(${hue}, 55%, 45%)`
}

const initial = computed(() => {
  const name = props.username.trim()
  if (!name) return '?'
  return name[0]!.toUpperCase()
})

const style = computed(() => ({
  width: `${props.size}px`,
  height: `${props.size}px`,
  backgroundColor: hashColor(props.username || '?'),
  fontSize: `${Math.max(12, Math.floor(props.size * 0.45))}px`
}))
</script>

<style scoped>
.user-avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  color: #fff;
  font-weight: 600;
  flex-shrink: 0;
  user-select: none;
  letter-spacing: -0.02em;
}
</style>
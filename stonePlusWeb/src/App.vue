<template>
  <RouterView />
</template>

<script setup lang="ts">
// 会话恢复 (localStorage → /auth/me 补齐 permissions) 已上移到 main.ts: 首次导航的
// beforeEach 早于 App onMounted 触发, 守卫经 authStore.whenReady() 等恢复落地; 见 stores/auth.ts.
</script>

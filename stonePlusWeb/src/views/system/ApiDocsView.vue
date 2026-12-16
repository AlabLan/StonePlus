<template>
  <PageHeader
    title="API 文档"
    subtitle="在线接口文档 — 登录后可在线调试，与生产环境行为一致"
  />

  <div class="page-body">
    <div
      v-loading="loading"
      class="api-docs"
    >
      <el-alert
        v-if="error"
        type="error"
        :title="error"
        show-icon
        :closable="false"
        class="api-docs__error"
      />
      <div
        v-show="!error"
        id="swagger-ui"
        ref="container"
      />
    </div>
  </div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { SwaggerUIBundle } from 'swagger-ui-dist'
import 'swagger-ui-dist/swagger-ui.css'
import PageHeader from '@/components/common/PageHeader.vue'
import { get } from '@/utils/request'
import { useAuthStore } from '@/stores/auth'

/**
 * 应用内嵌 swagger-ui — 取代直接访问 /swagger-ui.html / /v3/api-docs.
 * <p>选择理由:
 * <ul>
 *   <li>AuthFilter 不再放行 /v3/api-docs / /swagger-ui.html — 防 API 契约泄露给未登录访问者</li>
 *   <li>应用内嵌入可复用登录态 Authorization 头 — 浏览器新窗口不会带 token, 无独立入口</li>
 *   <li>SwaggerUIBundle 以 spec 模式渲染, 拉取走项目 http 实例 (自动带 Authorization) — 一次拉取, 渲染纯前端</li>
 *   <li>requestInterceptor 注入 Authorization — "Try it out" 内调用也带 token, 跟在生产接口 1:1 验真</li>
 * </ul>
 */

interface OpenApiSpec {
  openapi: string
  info: { title: string; version: string; [k: string]: unknown }
  paths: Record<string, unknown>
  components?: Record<string, unknown>
  [k: string]: unknown
}

const container = ref<HTMLElement | null>(null)
const loading = ref(true)
const error = ref('')
let ui: ReturnType<typeof SwaggerUIBundle> | null = null

onMounted(async () => {
  try {
    // 1. 拉 spec — 用便捷 get<T>() (拦截器解包后返回 T), 不是原生 http.get (返回 AxiosResponse 会包一层 data)
    const spec = await get<OpenApiSpec>('/v3/api-docs')
    // 2. 渲染 swagger-ui (spec 模式, 不再发请求)
    ui = SwaggerUIBundle({
      spec: spec,
      dom_id: '#swagger-ui',
      deepLinking: true,
      displayRequestDuration: true,
      filter: true,
      tryItOutEnabled: true,
      // 3. "Try it out" 内部调用也注入 Authorization 头
      requestInterceptor: (req: { headers: Record<string, string> }) => {
        const token = useAuthStore().token
        if (token) req.headers.Authorization = `Bearer ${token}`
        return req
      }
    })
  } catch (e) {
    const msg = e instanceof Error ? e.message : '未知错误'
    error.value = `加载 API 文档失败：${msg}`
  } finally {
    loading.value = false
  }
})

onBeforeUnmount(() => {
  ui?.destroy()
  ui = null
})
</script>

<style scoped>
.api-docs {
  background: var(--sp-surface, var(--el-bg-color));
  border-radius: var(--sp-radius-md, 4px);
  min-height: 480px;
  padding: var(--sp-space-3, 12px);
}

.api-docs__error {
  margin-bottom: var(--sp-space-3, 12px);
}
</style>

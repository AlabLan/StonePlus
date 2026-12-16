<template>
  <PageHeader
    title="系统信息"
    subtitle="查看当前运行时信息、显示设置和服务运行状态"
  />

  <div class="page-body">
    <el-row :gutter="16">
      <el-col
        :xs="24"
        :lg="12"
      >
        <el-card
          shadow="never"
          class="info-card"
        >
          <template #header>
            <div class="card-header">
              <div class="card-header__title">
                <el-icon><InfoFilled /></el-icon>
                <span>运行时信息</span>
              </div>
              <el-button
                text
                size="small"
                :loading="infoLoading"
                @click="loadInfo"
              >
                <el-icon><Refresh /></el-icon>
                刷新
              </el-button>
            </div>
          </template>
          <el-descriptions
            :column="1"
            border
          >
            <el-descriptions-item label="页面加载时间">
              {{ loadedAt }}
            </el-descriptions-item>
            <el-descriptions-item label="显示时区">
              {{ settings.timezone }}
            </el-descriptions-item>
            <el-descriptions-item
              v-if="info?.java?.version"
              label="Java 版本"
            >
              {{ info.java.version }}
              <span
                v-if="info.java.vendor?.name"
                class="muted"
              >
                ({{ info.java.vendor.name }})
              </span>
            </el-descriptions-item>
            <el-descriptions-item
              v-if="info?.os?.name"
              label="操作系统"
            >
              {{ info.os.name }} / {{ info.os.architecture ?? '-' }}
              <span
                v-if="info.os.version"
                class="muted"
              >
                {{ info.os.version }}
              </span>
            </el-descriptions-item>
          </el-descriptions>
        </el-card>
      </el-col>

      <el-col
        :xs="24"
        :lg="12"
      >
        <el-card
          shadow="never"
          class="info-card"
        >
          <template #header>
            <div class="card-header">
              <div class="card-header__title">
                <el-icon><Connection /></el-icon>
                <span>服务状态</span>
              </div>
              <el-button
                text
                size="small"
                :loading="healthLoading"
                @click="loadHealth"
              >
                <el-icon><Refresh /></el-icon>
                刷新
              </el-button>
            </div>
          </template>
          <div
            v-if="health"
            class="health"
          >
            <el-tag
              :type="health.status === 'UP' ? 'success' : 'danger'"
              size="large"
              effect="dark"
            >
              {{ health.status === 'UP' ? '运行正常' : health.status }}
            </el-tag>
            <el-descriptions
              v-if="health.components"
              :column="1"
              border
              class="health-components"
            >
              <el-descriptions-item
                v-for="(component, key) in health.components"
                :key="key"
                :label="key"
              >
                <el-tag
                  :type="component.status === 'UP' ? 'success' : 'danger'"
                  size="small"
                >
                  {{ component.status }}
                </el-tag>
              </el-descriptions-item>
            </el-descriptions>
          </div>
          <el-alert
            v-else-if="healthError"
            :title="healthError"
            type="error"
            show-icon
            :closable="false"
          />
          <div
            v-else
            class="muted"
          >
            正在获取服务状态
          </div>
        </el-card>
      </el-col>

      <el-col :span="24">
        <el-collapse class="developer-tools">
          <el-collapse-item
            name="developer-tools"
            title="开发工具"
          >
            <p class="developer-tools__description">
              以下工具面向接口联调与故障排查，日常运维无需使用（接口文档页仅高级用户和管理员可见）.
            </p>
            <el-space wrap>
              <el-button
                plain
                @click="goApiDocs"
              >
                <el-icon><Document /></el-icon>
                接口文档
              </el-button>
            </el-space>
          </el-collapse-item>
        </el-collapse>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import axios from 'axios'
import { Connection, Document, InfoFilled, Refresh } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { useAuthStore } from '@/stores/auth'
import { useSettingsStore } from '@/stores/settings'
import { formatUtc } from '@/utils/datetime'
import { useErrorHandler } from '@/composables/useErrorHandler'

interface Health {
  status: string
  components?: Record<string, { status: string; details?: Record<string, unknown> }>
}

/**
 * /actuator/info 响应: 仅取前端展示需要的字段 (java / os 两段)。
 * 后端不引入 build-info / git-commit-id 插件, 不取 build / git 段。
 */
interface InfoResponse {
  java?: {
    version?: string
    vendor?: { name?: string; version?: string }
    runtime?: { name?: string; version?: string }
    jvm?: { name?: string; version?: string }
  }
  os?: {
    name?: string
    architecture?: string
    version?: string
  }
}

const settings = useSettingsStore()
// useRouter() 必须在 setup 顶层调用 — 事件回调里调用返回 undefined (inject 不在 setup 上下文失效)
const router = useRouter()
const loadedAt = computed(() => formatUtc(new Date().toISOString(), settings.timezone))
const health = ref<Health | null>(null)
const healthLoading = ref(false)
const healthError = ref('')
const info = ref<InfoResponse | null>(null)
const infoLoading = ref(false)
const { handle } = useErrorHandler()

async function loadHealth() {
  healthLoading.value = true
  healthError.value = ''
  try {
    const response = await axios.get<Health>('/actuator/health')
    health.value = response.data
  } catch (error) {
    health.value = null
    // 错误塞到 inline alert, 不弹 toast (silent 返回消息)
    const message = handle(error, { silent: true, fallback: '未知错误' }) ?? '未知错误'
    healthError.value = `服务状态获取失败：${message}`
  } finally {
    healthLoading.value = false
  }
}

/**
 * 调 /actuator/info 拉 java / os 段。
 * 走裸 axios 是为了避开 utils/request.ts 的 http 实例 401 全局跳 /login —
 * /system/about 是登录后停留页面, 不应在用户停留时被全局跳转打断.
 * 手动从 authStore 取 token 拼 Authorization 头, 因为裸 axios 不带项目拦截器.
 * 401 静默吞 — 该页面仅登录用户可达 (路由守卫拦), token 过期场景由路由守卫兜底跳 /login,
 * 此处不强制中断用户停留体验.
 */
async function loadInfo() {
  infoLoading.value = true
  try {
    const token = useAuthStore().token
    const headers: Record<string, string> = {}
    if (token) headers.Authorization = `Bearer ${token}`
    const response = await axios.get<InfoResponse>('/actuator/info', { headers })
    info.value = response.data
  } catch {
    // 静默 — 页面上 java/os 段不显示 (v-if 不满足), 留空
    info.value = null
  } finally {
    infoLoading.value = false
  }
}

/**
 * 跳应用内 /system/api-docs (swagger-ui 嵌入页, ADMIN only).
 * 不用 window.open — 浏览器新窗口不会带 Authorization 头, 直接打 /v3/api-docs 会被 AuthFilter 401 拦.
 */
function goApiDocs() {
  router.push('/system/api-docs')
}

onMounted(() => {
  loadHealth()
  loadInfo()
})
</script>

<style scoped>
.info-card {
  height: calc(100% - var(--sp-space-4));
  margin-bottom: var(--sp-space-4);
}

.card-header,
.card-header__title {
  display: flex;
  align-items: center;
  gap: var(--sp-space-2);
  font-weight: 650;
}

.card-header {
  justify-content: space-between;
}

.health {
  padding: var(--sp-space-1);
}

.health-components {
  margin-top: var(--sp-space-3);
}

.developer-tools {
  padding: 0 var(--sp-space-4);
  background: var(--sp-surface-subtle);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-md);
}

.developer-tools__description {
  margin: 0 0 var(--sp-space-3);
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}
</style>
